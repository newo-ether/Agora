import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
    public static void main(String[] args) throws Exception {
        var disposable = Disposer.newDisposable();
        try {
            var environment = KotlinCoreEnvironment.createForProduction(
                disposable, new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var parser = new KtPsiFactory(environment.getProject(), false);
            boolean failed = false;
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
