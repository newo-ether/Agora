import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles;
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment;
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.lexer.KtTokens;
import org.jetbrains.kotlin.psi.*;

// Compare explicit source declarations, not generated JVM members or words in comments.
public final class CheckSurface {
    private static final Path ROUTINES = Path.of("development/Architecture/routines.tsv");
    private static final int MAX_LINES = 200;
    private static final int MAX_INPUTS = 12;

    // A file and its enclosing declarations distinguish overloads from unrelated owners.
    private static void inspect(Path path, KtFile file, Map<String, Integer> counts) {
        var ordinals = new HashMap<String, Integer>();
        for (var routine : PsiTreeUtil.findChildrenOfType(file, KtFunction.class)) {
            if (routine instanceof KtFunctionLiteral) continue;
            String name;
            if (routine instanceof KtNamedFunction f) {
                if (f.isLocal() || f.getName() == null) continue;
                name = f.getName();
            } else if (routine instanceof KtPrimaryConstructor) name = "<primary>";
            else if (routine instanceof KtSecondaryConstructor) name = "<constructor>";
            else continue;
            for (var owner = PsiTreeUtil.getParentOfType(routine, KtClassOrObject.class);
                    owner != null; owner = PsiTreeUtil.getParentOfType(owner, KtClassOrObject.class)) {
                name = owner.getName() + "." + name;
            }
            String key = path.toString().replace('\\', '/') + " " + name + "#" + ordinals.merge(name, 1, Integer::sum);
            int inputs = routine.getValueParameters().size();
            if (inputs > MAX_INPUTS) counts.put("parameters " + key, inputs);
            int length = (int) routine.getText().lines().count();
            if (length > MAX_LINES) counts.put("length " + key, length);
        }
    }

    private static boolean checkRoutines(KtPsiFactory parser, String[] args) throws Exception {
        var counts = new TreeMap<String, Integer>();
        int files = 0;
        for (String module : List.of("app", "core/model", "core/contracts", "core/presentation",
                "data/database", "provider/cloud")) {
            try (var paths = Files.walk(Path.of(module, "src"))) {
                for (Path path : paths.filter(p -> p.toString().endsWith(".kt")).sorted().toList()) {
                    String set = Path.of(module, "src").relativize(path).getName(0).toString();
                    if (set.startsWith("test") || set.startsWith("androidTest")) continue;
                    var file = parser.createFile(path.getFileName().toString(), Files.readString(path)
                        .replace("\r\n", "\n").replace('\r', '\n'));
                    if (PsiTreeUtil.findChildOfType(file, PsiErrorElement.class) != null)
                        throw new IllegalStateException("Cannot parse " + path);
                    inspect(path, file, counts);
                    files++;
                }
            }
        }
        if (files == 0) throw new IllegalStateException("No production sources found.");
        System.out.println("Checked routines in " + files + " production files.");
        if (args.length == 2 && args[0].equals("--propose-routines")) {
            Files.write(Path.of(args[1]), counts.entrySet().stream()
                .map(e -> e.getValue() + "\t" + e.getKey()).toList(), java.nio.file.StandardOpenOption.CREATE_NEW);
            return true;
        }
        if (args.length != 0) throw new IllegalArgumentException("Expected no arguments or --propose-routines <file>");
        var limits = new HashMap<String, Integer>();
        for (String line : Files.readAllLines(ROUTINES)) {
            var fields = line.split("\t", 2);
            if (limits.put(fields[1], Integer.parseInt(fields[0])) != null)
                throw new IllegalArgumentException("Duplicate routine " + fields[1]);
        }
        boolean valid = true;
        for (var entry : counts.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue() > limits.getOrDefault(key, 0)) {
                System.err.println(key + " = " + entry.getValue()
                    + ". Split responsibilities or narrow inputs. Review limits: " + MAX_LINES + " lines, "
                    + MAX_INPUTS + " parameters.");
                valid = false;
            }
        }
        limits.forEach((key, max) -> {
            int value = counts.getOrDefault(key, 0);
            if (value < max) System.out.println("Can tighten " + key + " to " + value);
        });
        return valid;
    }

    public static void main(String[] args) throws Exception {
        var disposable = Disposer.newDisposable();
        try {
            var environment = KotlinCoreEnvironment.createForProduction(
                disposable, new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var parser = new KtPsiFactory(environment.getProject(), false);
            boolean failed = !checkRoutines(parser, args);
            for (String line : Files.readAllLines(Path.of("development/Architecture/limits.tsv"))) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var columns = line.split("\t");
                var path = Path.of(columns[0]);
                var file = parser.createFile(path.getFileName().toString(), Files.readString(path).replace("\r\n", "\n"));
                if (PsiTreeUtil.findChildOfType(file, PsiErrorElement.class) != null)
                    throw new IllegalStateException("Cannot parse " + path);
                var target = file.getDeclarations().stream()
                    .filter(d -> d instanceof KtClassOrObject && columns[1].equals(d.getName()))
                    .map(KtClassOrObject.class::cast).findFirst().orElseThrow();
                int[] actual = {0, 0, target.getPrimaryConstructorParameters().size(), 0};
                for (var member : target.getDeclarations()) {
                    if (member.hasModifier(KtTokens.PRIVATE_KEYWORD) || member.hasModifier(KtTokens.PROTECTED_KEYWORD)) continue;
                    if (member instanceof KtNamedFunction) actual[0]++;
                    if (member instanceof KtProperty) actual[1]++;
                }
                for (var call : PsiTreeUtil.findChildrenOfType(target, KtCallExpression.class)) {
                    if (call.getCalleeExpression() != null && "launch".equals(call.getCalleeExpression().getText()))
                        actual[3]++;
                }
                System.out.println(columns[1] + " [methods, properties, constructor inputs, launches] " + Arrays.toString(actual));
                for (int i = 0; i < actual.length; i++) {
                    int maximum = Integer.parseInt(columns[2 + i]);
                    if (actual[i] > maximum) {
                        failed = true;
                        System.err.println(columns[1] + " metric " + (i + 1) + " exceeds " + maximum);
                    }
                }
            }
            if (failed) throw new IllegalStateException("Surface area increased. Review the owning feature boundary.");
        } finally {
            Disposer.dispose(disposable);
        }
    }
}
