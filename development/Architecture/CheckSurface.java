import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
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
                if (f.getName() == null) continue;
                name = (f.isLocal() ? "<local>." : "") + f.getName();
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

    private static boolean checkRoutines(KtPsiFactory parser, String[] args, Surfaces surfaces) throws Exception {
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
                    var error = PsiTreeUtil.findChildOfType(file, PsiErrorElement.class);
                    if (error != null)
                        throw new IllegalStateException("Cannot parse " + path + " at offset " + error.getTextOffset()
                            + ": " + error.getErrorDescription());
                    inspect(path, file, counts);
                    surfaces.inspect(path.toString().replace('\\', '/'), file);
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
        if (args.length != 0 && !(args.length == 2 && args[0].equals("--propose-surfaces"))) throw new IllegalArgumentException("Expected no arguments, --propose-routines <file> or --propose-surfaces <file>");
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

    private static final Path EXTRAS = Path.of("development/Architecture/surfaces.tsv");
    private static final String CHAT = "com.newoether.agora.viewmodel.ChatViewModel";
    private record Target(String path, int[] limits) {}
    private record Reference(String path, String type, String metric) {}

    // Retain identifiers and counts across files, never a second tree of Kotlin syntax.
    private static final class Surfaces {
        final Map<String, Target> watched = new TreeMap<>();
        final Map<String, String> types = new HashMap<>();
        final Map<String, String> aliases = new HashMap<>();
        final Map<String, Set<String>> wrappedTypes = new HashMap<>();
        final List<Reference> references = new ArrayList<>();
        final Map<String, int[]> actual = new TreeMap<>();
        final Map<String, Integer> extras = new TreeMap<>();

        private static boolean visible(KtDeclaration member) {
            return !member.hasModifier(KtTokens.PRIVATE_KEYWORD) && !member.hasModifier(KtTokens.PROTECTED_KEYWORD);
        }

        private static String resolve(KtUserType type, String pkg, Map<String, String> imports) {
            String simple = type.getReferencedName();
            if (simple == null) return "";
            if (type.getQualifier() != null)
                return type.getQualifier().getText().replace("`", "") + "." + simple;
            return imports.getOrDefault(simple, pkg + "." + simple);
        }

        private static KtUserType receiver(KtTypeReference ref) {
            if (ref == null) return null;
            KtTypeElement type = ref.getTypeElement();
            while (type instanceof KtNullableType nullable) type = nullable.getInnerType();
            return type instanceof KtUserType user ? user : null;
        }

        private void count(String key) { extras.merge(key, 1, Integer::sum); }

        void inspect(String path, KtFile file) {
            String pkg = file.getPackageFqName().asString();
            var imports = new HashMap<String, String>();
            var stars = new HashSet<String>();
            for (var directive : file.getImportDirectives()) {
                var fq = directive.getImportedFqName();
                if (fq == null) continue;
                if (directive.isAllUnder()) stars.add(fq.asString());
                else imports.put(directive.getAliasName() == null ? fq.shortName().asString() : directive.getAliasName(), fq.asString());
            }
            for (var entry : types.entrySet()) {
                var name = entry.getValue();
                if (stars.contains(name.substring(0, name.lastIndexOf('.')))) imports.putIfAbsent(entry.getKey(), name);
            }
            for (var decl : file.getDeclarations()) {
                if (decl instanceof KtTypeAlias alias && receiver(alias.getTypeReference()) != null) {
                    var target = receiver(alias.getTypeReference());
                    aliases.put(pkg + "." + alias.getName(), resolve(target, pkg, imports));
                }
                if (decl instanceof KtTypeAlias alias && alias.getTypeReference() != null) {
                    var nested = new HashSet<String>();
                    for (var child : PsiTreeUtil.findChildrenOfType(alias.getTypeReference(), KtUserType.class))
                        nested.add(resolve(child, pkg, imports));
                    wrappedTypes.put(pkg + "." + alias.getName(), nested);
                }
                if (!(decl instanceof KtClassOrObject owner) || !watched.containsKey(owner.getName())) continue;
                String name = owner.getName();
                if (!path.equals(watched.get(name).path())) {
                    if (types.get(name).equals(pkg + "." + name))
                        throw new IllegalStateException("Unreviewed duplicate declaration of " + name + " in " + path);
                    continue;
                }
                if (!types.get(name).equals(pkg + "." + name)) throw new IllegalStateException("Moved owner " + name);
                int[] metrics = {0, 0, owner.getPrimaryConstructorParameters().size(), 0};
                if (actual.put(name, metrics) != null) throw new IllegalStateException("Duplicate owner " + name);
                for (var parameter : owner.getPrimaryConstructorParameters())
                    if (parameter.hasValOrVar() && visible(parameter)) count("constructor-property " + name);
                for (var member : owner.getDeclarations()) {
                    if (!visible(member)) continue;
                    if (member instanceof KtNamedFunction) metrics[0]++;
                    if (member instanceof KtProperty) metrics[1]++;
                    if (member instanceof KtSecondaryConstructor) count("secondary-constructor " + name);
                    if (member instanceof KtObjectDeclaration companion && companion.isCompanion()) {
                        for (var child : companion.getDeclarations())
                            if (visible(child) && (child instanceof KtNamedFunction || child instanceof KtProperty))
                                count("companion " + name);
                    }
                }
                for (var call : PsiTreeUtil.findChildrenOfType(owner, KtCallExpression.class)) {
                    if (call.getCalleeExpression() == null) continue;
                    String callee = call.getCalleeExpression().getText();
                    if ("launch".equals(callee)) metrics[3]++;
                    else if ("kotlinx.coroutines.launch".equals(imports.get(callee))) count("aliased-launch " + name);
                }
            }
            for (var member : PsiTreeUtil.findChildrenOfType(file, KtCallableDeclaration.class)) {
                if (!(member instanceof KtNamedFunction || member instanceof KtProperty)) continue;
                var extension = receiver(member.getReceiverTypeReference());
                if (extension == null) continue;
                String metric = visible(member) ? "extension" : "private-extension";
                references.add(new Reference(path, resolve(extension, pkg, imports), metric));
            }
            String scope = path.contains("/ui/") || pkg.contains(".ui.") || pkg.endsWith(".ui")
                ? "chat-ui" : "chat-source";
            inspectChatReferences(path, file, pkg, imports, scope);
        }

        private void inspectChatReferences(String path, KtFile file, String pkg,
                                           Map<String, String> imports, String scope) {
            for (var type : PsiTreeUtil.findChildrenOfType(file, KtUserType.class))
                references.add(new Reference(path, resolve(type, pkg, imports), scope));
            // Constructor calls and class literals are expressions rather than declared types.
            for (var id : PsiTreeUtil.findChildrenOfType(file, KtNameReferenceExpression.class)) {
                String name = id.getReferencedName();
                if (id.getParent() instanceof KtUserType ||
                    PsiTreeUtil.getParentOfType(id, KtImportDirective.class) != null) continue;
                var expression = id.getParent() instanceof KtCallExpression call &&
                    call.getCalleeExpression() == id ? call : id;
                String candidate = imports.getOrDefault(name, pkg + "." + name);
                if (expression.getParent() instanceof KtDotQualifiedExpression qualified &&
                    qualified.getSelectorExpression() == expression)
                    candidate = qualified.getReceiverExpression().getText().replace("`", "") + "." + name;
                if (name.equals("ChatViewModel") || CHAT.equals(candidate) ||
                        expression.getParent() instanceof KtClassLiteralExpression ||
                        (expression instanceof KtCallExpression && imports.containsKey(name)))
                    references.add(new Reference(path, candidate, scope));
            }
        }

        private boolean reachesChat(String type, Set<String> seen) {
            if (CHAT.equals(type)) return true;
            if (seen.add(type))
                for (var nested : wrappedTypes.getOrDefault(type, Set.of()))
                    if (reachesChat(nested, seen)) return true;
            return false;
        }

        void finish() {
            for (String name : watched.keySet()) {
                if (!actual.containsKey(name)) throw new IllegalStateException("Missing owner " + name);
            }
            for (var ref : references) {
                String type = ref.type();
                if (ref.metric().startsWith("chat-")) {
                    if (CHAT.equals(type) || (wrappedTypes.containsKey(type) && reachesChat(type, new HashSet<>())))
                        count(ref.metric() + " " + ref.path());
                } else {
                    var seen = new HashSet<String>();
                    while (aliases.containsKey(type) && seen.add(type)) type = aliases.get(type);
                    String simple = type.substring(type.lastIndexOf('.') + 1);
                    if (type.equals(types.get(simple))) count(ref.metric() + " " + simple + " " + ref.path());
                }
            }
        }

        List<String> growth(Map<String, Integer> limits) {
            return extras.entrySet().stream()
                .filter(e -> e.getValue() > limits.getOrDefault(e.getKey(), 0))
                .map(e -> e.getKey() + " = " + e.getValue()).toList();
        }

        boolean check(String[] args) throws Exception {
            finish();
            boolean valid = true;
            for (var entry : actual.entrySet()) {
                String name = entry.getKey();
                int[] metrics = entry.getValue();
                System.out.println(name + " [methods, properties, constructor inputs, launches] " + Arrays.toString(metrics));
                for (int i = 0; i < metrics.length; i++) {
                    int max = watched.get(name).limits()[i];
                    if (metrics[i] > max) {
                        valid = false;
                        System.err.println(name + " metric " + (i + 1) + " exceeds " + max);
                    }
                    if (metrics[i] < max) System.out.println("Can tighten " + name + " metric " + (i + 1) + " to " + metrics[i]);
                }
            }
            if (args.length == 2 && args[0].equals("--propose-surfaces")) {
                Files.write(Path.of(args[1]), extras.entrySet().stream().map(e -> e.getValue() + "\t" + e.getKey()).toList(),
                    java.nio.file.StandardOpenOption.CREATE_NEW);
                return valid;
            }
            var limits = new TreeMap<String, Integer>();
            for (String line : Files.readAllLines(EXTRAS)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var fields = line.split("\t", 2);
                if (limits.put(fields[1], Integer.parseInt(fields[0])) != null)
                    throw new IllegalArgumentException("Duplicate surface " + fields[1]);
            }
            for (String issue : growth(limits)) {
                valid = false;
                System.err.println(issue + ". Review receiver ownership and consumer scope.");
            }
            for (var entry : limits.entrySet()) {
                int now = extras.getOrDefault(entry.getKey(), 0);
                if (now < entry.getValue()) System.out.println("Can tighten " + entry.getKey() + " to " + now);
            }
            return valid;
        }
    }

    private static void selfTest(KtPsiFactory parser) {
        var surfaces = new Surfaces();
        surfaces.watched.put("ChatViewModel", new Target("chat.kt", new int[]{0, 0, 2, 0}));
        surfaces.types.put("ChatViewModel", CHAT);
        surfaces.inspect("feature/ui/use.kt", parser.createFile("use.kt", """
            package feature.ui
            import api.Chat as Engine
            import api.Wrapper
            import com.newoether.agora.viewmodel.ChatViewModel as Full
            fun render(model: List<Engine>, wrapped: Wrapper) {
                val token = Full::class
                val other = Engine::class
                val value = com.newoether.agora.viewmodel.ChatViewModel("", 1)
            }
            fun Engine?.leak() {}
            private val Engine.hidden get() = 1
            class ChatViewModel
            fun ChatViewModel.unrelated() {}
            """));
        surfaces.inspect("alias.kt", parser.createFile("alias.kt", """
            package api
            typealias Chat = com.newoether.agora.viewmodel.ChatViewModel
            typealias Wrapper = List<Chat>
            class Hidden(val chat: Wrapper)
            """));
        surfaces.inspect("chat.kt", parser.createFile("chat.kt", """
            package com.newoether.agora.viewmodel
            import kotlinx.coroutines.launch as startJob
            class ChatViewModel(val exposed: String, private val secret: Int) {
                companion object { fun build() {} }
                private fun work() { startJob {} }
            }
            """));
        var routines = new TreeMap<String, Integer>();
        inspect(Path.of("local.kt"), parser.createFile("local.kt",
            "fun ordinary() { fun longLocal() {\n" + "\n".repeat(201) + "} }"), routines);
        if (routines.size() != 2 || !routines.containsKey("length local.kt <local>.longLocal#1"))
            throw new IllegalStateException("Local routine escaped " + routines);
        surfaces.finish();
        var expected = Map.of("chat-source alias.kt", 3, "chat-ui feature/ui/use.kt", 7, "extension ChatViewModel feature/ui/use.kt", 1,
            "private-extension ChatViewModel feature/ui/use.kt", 1, "constructor-property ChatViewModel", 1,
            "companion ChatViewModel", 1, "aliased-launch ChatViewModel", 1);
        if (!surfaces.extras.equals(expected)) throw new IllegalStateException("Unexpected measurements " + surfaces.extras);
        if (!surfaces.growth(expected).isEmpty()) throw new IllegalStateException("Unchanged budget failed");
        var restricted = new TreeMap<>(expected);
        restricted.remove("chat-source alias.kt");
        restricted.remove("extension ChatViewModel feature/ui/use.kt");
        restricted.remove("constructor-property ChatViewModel");
        restricted.put("chat-ui feature/ui/use.kt", 2);
        if (surfaces.growth(restricted).size() != 4)
            throw new IllegalStateException("A consumer, aggregate, constructor property or extension escaped");
        System.out.println("Passed split-file aliases, nullable receivers, primary properties, companion and namesake cases.");
    }

    public static void main(String[] args) throws Exception {
        var disposable = Disposer.newDisposable();
        try {
            var environment = KotlinCoreEnvironment.createForProduction(
                disposable, new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var parser = new KtPsiFactory(environment.getProject(), false);
            if (Arrays.equals(args, new String[]{"--self-test"})) { selfTest(parser); return; }
            var surfaces = new Surfaces();
            for (String line : Files.readAllLines(Path.of("development/Architecture/limits.tsv"))) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var columns = line.split("\t");
                var limits = Arrays.stream(columns, 2, 6).mapToInt(Integer::parseInt).toArray();
                String name = columns[1];
                String pkg = Path.of(columns[0]).getParent().toString().replace('\\', '/')
                    .replaceFirst("^.*?/(java|kotlin)/", "").replace('/', '.');
                surfaces.types.put(name, pkg + "." + name);
                if (surfaces.watched.put(name, new Target(columns[0], limits)) != null)
                    throw new IllegalArgumentException("Duplicate target " + name);
            }
            boolean valid = checkRoutines(parser, args, surfaces);
            if (!surfaces.check(args) || !valid) throw new IllegalStateException("Surface area increased. Review the owning feature boundary.");
        } finally {
            Disposer.dispose(disposable);
        }
    }
}
