package io.supplyguard.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.sun.source.tree.AssertTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.TryTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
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
 * Every public method of an ADT calls {@code assert checkRep()} first and just before it returns.
 * Partitions. method: observer, mutator, void, several returns, constructor, static; check: both
 * ends, start only, end only, none; body: plain, inside lock and try; type: with and without
 * checkRep.
 */
@Tag("whitebox")
class CheckRepTest {

    @Test
    void checkerReportsAMissingCheckAtEitherEnd() throws IOException {
        String source =
                """
                public final class Sample {
                    public Sample() { assert checkRep(); }
                    public static int fixed() { return 1; }
                    public int both() { assert checkRep(); int r = 1; assert checkRep(); return r; }
                    public int startOnly() { assert checkRep(); return 1; }
                    public int endOnly() { int r = 1; assert checkRep(); return r; }
                    public void voidBoth() { assert checkRep(); n(); assert checkRep(); }
                    public void voidStart() { assert checkRep(); n(); }
                    public int early() {
                        assert checkRep();
                        if (x) { return 2; }
                        assert checkRep();
                        return 1;
                    }
                    public int locked() {
                        lock.lock();
                        try { assert checkRep(); int r = 1; assert checkRep(); return r; }
                        finally { lock.unlock(); }
                    }
                    public int none() { return 1; }
                    private boolean checkRep() { return true; }
                }
                class NoRep { public int any() { return 1; } }
                """;
        JavaFileObject file =
                new SimpleJavaFileObject(
                        URI.create("string:///Sample.java"), JavaFileObject.Kind.SOURCE) {
                    @Override
                    public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                        return source;
                    }
                };
        assertEquals(
                List.of(
                        "Sample.startOnly",
                        "Sample.endOnly",
                        "Sample.voidStart",
                        "Sample.early",
                        "Sample.none"),
                violations(List.of(file)));
    }

    @Test
    void everyPublicAdtMethodChecksTheRepAtBothEnds() throws IOException {
        try (var manager =
                        ToolProvider.getSystemJavaCompiler()
                                .getStandardFileManager(null, null, null);
                Stream<Path> paths = Files.list(Path.of("src/main/java/io/supplyguard/adt"))) {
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
        List<String> found = new ArrayList<>();
        for (CompilationUnitTree unit : task.parse()) {
            for (var type : unit.getTypeDecls()) {
                if (type instanceof ClassTree c && methods(c).anyMatch(CheckRepTest::isCheckRep)) {
                    methods(c)
                            .filter(CheckRepTest::mustCheck)
                            .filter(m -> !checksBothEnds(m))
                            .forEach(m -> found.add(c.getSimpleName() + "." + m.getName()));
                }
            }
        }
        return found;
    }

    private static Stream<MethodTree> methods(ClassTree c) {
        return c.getMembers().stream()
                .filter(MethodTree.class::isInstance)
                .map(MethodTree.class::cast);
    }

    private static boolean isCheckRep(MethodTree m) {
        return m.getName().contentEquals("checkRep");
    }

    private static boolean mustCheck(MethodTree m) {
        var flags = m.getModifiers().getFlags();
        return flags.contains(Modifier.PUBLIC)
                && !flags.contains(Modifier.STATIC)
                && m.getReturnType() != null;
    }

    private static boolean checksBothEnds(MethodTree m) {
        List<? extends StatementTree> body = m.getBody().getStatements();
        if (body.size() == 2 && body.get(1) instanceof TryTree t) {
            body = t.getBlock().getStatements();
        }
        if (body.isEmpty() || !isCheck(body.get(0))) {
            return false;
        }
        boolean isVoid = "void".equals(m.getReturnType().toString());
        if (isVoid && (body.size() < 2 || !isCheck(body.get(body.size() - 1)))) {
            return false;
        }
        // The check at the start does not count as the check at the end.
        StatementTree first = body.get(0);
        int[] returns = new int[2];
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitLambdaExpression(LambdaExpressionTree lambda, Void unused) {
                return null;
            }

            @Override
            public Void visitReturn(ReturnTree r, Void unused) {
                returns[0]++;
                return super.visitReturn(r, unused);
            }

            @Override
            public Void visitBlock(BlockTree block, Void unused) {
                List<? extends StatementTree> s = block.getStatements();
                for (int i = 1; i < s.size(); i++) {
                    StatementTree before = s.get(i - 1);
                    if (s.get(i) instanceof ReturnTree && isCheck(before) && before != first) {
                        returns[1]++;
                    }
                }
                return super.visitBlock(block, unused);
            }
        }.scan(m.getBody(), null);
        return returns[0] == returns[1];
    }

    private static boolean isCheck(StatementTree s) {
        return s instanceof AssertTree a && "checkRep()".equals(a.getCondition().toString());
    }
}
