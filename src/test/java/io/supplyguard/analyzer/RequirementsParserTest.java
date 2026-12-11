package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.Dependency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. line: pinned, extras, environment marker, comment, blank, unpinned, option, garbage;
 * include: none, one, nested, diamond, cycle (direct and indirect), missing file, too deep.
 * Boundary values: include chain of 20 and 21 files; empty file.
 */
@Tag("blackbox")
class RequirementsParserTest {
    private final Map<String, String> files = new HashMap<>();

    private RequirementsParser.Result parse(String path) {
        return RequirementsParser.parse(path, p -> Optional.ofNullable(files.get(p)));
    }

    private static List<String> described(RequirementsParser.Result result) {
        return result.dependencies().stream().map(d -> d.name() + "==" + d.version()).toList();
    }

    @Test
    void fr5_pinnedLinesBecomeDirectDependenciesWithNormalisedNames() {
        files.put(
                "requirements.txt",
                "Flask==2.0.1\nrequests==2.25.0  # http\n\n# note\nTyping_Extensions==4.0\n");
        RequirementsParser.Result result = parse("requirements.txt");
        assertEquals(
                List.of("flask==2.0.1", "requests==2.25.0", "typing-extensions==4.0"),
                described(result));
        assertTrue(result.dependencies().stream().allMatch(Dependency::direct));
    }

    @Test
    void fr5_extrasAndMarkersAreIgnoredForTheVersion() {
        files.put("r.txt", "uvicorn[standard]==0.20.0\npywin32==305 ; sys_platform == 'win32'\n");
        assertEquals(List.of("uvicorn==0.20.0", "pywin32==305"), described(parse("r.txt")));
    }

    @Test
    void fr5_unpinnedOptionAndUnreadableLinesAreReportedAsSkipped() {
        files.put("r.txt", "django>=3.0\n--index-url https://x.example\n!!!\nok==1.0\n");
        RequirementsParser.Result result = parse("r.txt");
        assertEquals(List.of("ok==1.0"), described(result));
        assertEquals(3, result.skipped().size());
        assertTrue(result.skipped().get(0).contains("django>=3.0"));
    }

    @Test
    void fr5_emptyFileGivesNothing() {
        files.put("r.txt", "");
        assertEquals(List.of(), described(parse("r.txt")));
    }

    @Test
    void t25_includesAreFollowedRelativeToTheIncludingFile() {
        files.put("requirements.txt", "-r base/base.txt\na==1\n");
        files.put("base/base.txt", "--requirement ../common.txt\nb==2\n");
        files.put("common.txt", "c==3\n");
        assertEquals(List.of("c==3", "b==2", "a==1"), described(parse("requirements.txt")));
    }

    @Test
    void t25_fileIncludedTwiceIsNotACycleAndGivesOneEntry() {
        files.put("top.txt", "-r left.txt\n-r right.txt\n");
        files.put("left.txt", "-r shared.txt\n");
        files.put("right.txt", "-r shared.txt\n");
        files.put("shared.txt", "s==1\n");
        assertEquals(List.of("s==1"), described(parse("top.txt")));
    }

    @Test
    void t25_cyclesAreReportedNotFollowedForever() {
        files.put("a.txt", "-r b.txt\n");
        files.put("b.txt", "-r a.txt\n");
        ParseFailure e = assertThrows(ParseFailure.class, () -> parse("a.txt"));
        assertTrue(e.getMessage().contains("cycle"), e.getMessage());
        files.put("self.txt", "-r self.txt\n");
        assertThrows(ParseFailure.class, () -> parse("self.txt"));
    }

    @Test
    void t25_missingIncludeIsReportedByName() {
        files.put("a.txt", "-r gone.txt\n");
        ParseFailure e = assertThrows(ParseFailure.class, () -> parse("a.txt"));
        assertTrue(e.getMessage().contains("gone.txt"), e.getMessage());
    }

    @Test
    void t25_includeChainHasADocumentedDepthLimit() {
        for (int i = 0; i < 25; i++) {
            files.put("f" + i + ".txt", "-r f" + (i + 1) + ".txt\n");
        }
        files.put("f25.txt", "end==1\n");
        assertEquals(List.of("end==1"), described(parse("f5.txt")));
        ParseFailure e = assertThrows(ParseFailure.class, () -> parse("f0.txt"));
        assertTrue(e.getMessage().contains("depth"), e.getMessage());
    }

    @Test
    void fr5_missingRootFileIsReported() {
        assertThrows(ParseFailure.class, () -> parse("nothing.txt"));
    }
}
