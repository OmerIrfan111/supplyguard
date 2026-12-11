package io.supplyguard.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.supplyguard.core.ActionType;
import io.supplyguard.core.AuditRecord;
import io.supplyguard.core.Outcome;
import io.supplyguard.store.AuditStore;
import io.supplyguard.store.Database;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T8.7, FR-20. Partitions. command: audit list (all, by repository, limit), audit show (found,
 * missing), report now; content: a secret value inside a stored detail.
 */
@Tag("blackbox")
class AuditCommandTest {
    private static final String TOKEN = "ghp_exampleSecretValue123";
    @TempDir Path dir;

    private Path db() {
        Path file = dir.resolve("a.db");
        try (Database db = Database.open(file, Clock.systemUTC())) {
            AuditStore audit = new AuditStore(db);
            audit.append(
                    new AuditRecord(
                            Instant.parse("2026-12-11T08:00:00Z"),
                            "e1",
                            "me/demo",
                            "me/demo|GHSA-x|pyyaml@5.3",
                            "{\"severity\":\"CRITICAL\",\"reachability\":\"REACHABLE\"}",
                            "a".repeat(64),
                            List.of(1),
                            Optional.of("proposed [OPEN_FIX_PR]: model text"),
                            ActionType.OPEN_FIX_PR,
                            Outcome.SUCCEEDED,
                            "fix https://github.com/me/demo/pull/1 token " + TOKEN));
            audit.append(
                    new AuditRecord(
                            Instant.parse("2026-12-11T08:00:01Z"),
                            "e1",
                            "me/other",
                            "me/other|GHSA-y|lodash@1.0.0",
                            "{}",
                            "a".repeat(64),
                            List.of(),
                            Optional.empty(),
                            ActionType.WRITE_LOG,
                            Outcome.SUCCEEDED,
                            "logged"));
        }
        return file;
    }

    private static String[] run(String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code =
                Main.execute(
                        args,
                        Map.of("SUPPLYGUARD_GITHUB_TOKEN", TOKEN),
                        new PrintWriter(out, true),
                        new PrintWriter(err, true),
                        c -> new CommandRunner.Result(0, ""));
        return new String[] {Integer.toString(code), out.toString(), err.toString()};
    }

    @Test
    void t87_listShowsRuleActionAndOutcomeWithoutSecrets() {
        Path file = db();
        String[] r = run("audit", "list", "--db", file.toString());
        assertEquals("0", r[0], r[2]);
        assertTrue(
                r[1].contains("OPEN_FIX_PR")
                        && r[1].contains("SUCCEEDED")
                        && r[1].contains("me/demo"));
        assertTrue(r[1].contains("WRITE_LOG"));
        assertFalse(r[1].contains(TOKEN));
        String[] only = run("audit", "list", "--db", file.toString(), "--repo", "me/other");
        assertFalse(only[1].contains("OPEN_FIX_PR"));
    }

    @Test
    void t87_showGivesInputRuleProposalAndRedactsSecrets() {
        Path file = db();
        String[] r = run("audit", "show", "1", "--db", file.toString());
        assertEquals("0", r[0], r[2]);
        for (String part :
                List.of(
                        "REACHABLE",
                        "rule lines: [1]",
                        "aaaaaaaaaaaa",
                        "model text",
                        "OPEN_FIX_PR",
                        "SUCCEEDED",
                        "pull/1")) {
            assertTrue(r[1].contains(part), part + " in " + r[1]);
        }
        assertFalse(r[1].contains(TOKEN));
        assertEquals("1", run("audit", "show", "99", "--db", file.toString())[0]);
    }

    @Test
    void uc4_reportNowWritesTheReport() throws Exception {
        Path file = db();
        Path reports = dir.resolve("reports");
        String[] r =
                run(
                        "report",
                        "now",
                        "--db",
                        file.toString(),
                        "--date",
                        "2026-12-11",
                        "--out",
                        reports.toString());
        assertEquals("0", r[0], r[2]);
        String text = Files.readString(reports.resolve("2026-12-11.md"));
        assertTrue(text.contains("OPEN_FIX_PR"));
        assertFalse(text.contains(TOKEN));
    }
}
