package io.supplyguard.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import javax.lang.model.element.Modifier;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. method: public with both tags, missing one, missing all documentation; visibility:
 * public type, non-public type, interface member.
 */
@Tag("whitebox")
class ContractTagsTest {

    @Test
    void nfr6_checkerReportsPublicMethodsWithoutBothTags() throws IOException {
        String source =
                """
                public interface Sample {
                    /** Doc. @requires true @ensures true */
                    void good();
                    /** Doc. @requires true */
                    void noEnsures();
                    void bare();
                }
                """;
        JavaFileObject file =
                new SimpleJavaFileObject(
                        URI.create("string:///Sample.java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                };
        assertEquals(List.of("Sample.noEnsures", "Sample.bare"), violations(List.of(file)));
    }

    @Test
    void nfr6_everyPublicMethodStatesItsContract() throws IOException {
        try (var manager =
                        ToolProvider.getSystemJavaCompiler()
                                .getStandardFileManager(null, null, null);
                Stream<Path> paths = Files.walk(Path.of("src/main/java"))) {
            List<Path> sources =
                    paths.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            List<JavaFileObject> files = new ArrayList<>();
            manager.getJavaFileObjectsFromPaths(sources).forEach(files::add);
            assertEquals(List.of(), violations(files));
        }
    }

    private static List<String> violations(List<JavaFileObject> files) throws IOException {
        JavacTask task =
                (JavacTask)
                        ToolProvider.getSystemJavaCompiler()
                                .getTask(null, null, null, null, null, files);
        DocTrees docs = DocTrees.instance(task);
        List<String> found = new ArrayList<>();
        for (CompilationUnitTree unit : task.parse()) {
            new TreePathScanner<Void, Void>() {
                @Override
                public Void visitClass(ClassTree type, Void unused) {
                    boolean topLevel = getCurrentPath().getParentPath().getLeaf() == unit;
                    boolean visible =
                            type.getModifiers().getFlags().contains(Modifier.PUBLIC)
                                    || (!topLevel && inInterface(getCurrentPath()));
                    return visible ? super.visitClass(type, unused) : null;
                }

                @Override
                public Void visitMethod(MethodTree method, Void unused) {
                    boolean isPublic =
                            method.getModifiers().getFlags().contains(Modifier.PUBLIC)
                                    || inInterface(getCurrentPath());
                    var comment = docs.getDocCommentTree(getCurrentPath());
                    String text = comment == null ? "" : comment.toString();
                    if (isPublic && !(text.contains("@requires") && text.contains("@ensures"))) {
                        ClassTree owner = (ClassTree) getCurrentPath().getParentPath().getLeaf();
                        found.add(owner.getSimpleName() + "." + method.getName());
                    }
                    return null;
                }
            }.scan(unit, null);
        }
        return found;
    }

    private static boolean inInterface(TreePath path) {
        return path.getParentPath().getLeaf().getKind() == com.sun.source.tree.Tree.Kind.INTERFACE;
    }
}
