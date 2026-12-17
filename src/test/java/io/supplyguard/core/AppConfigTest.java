package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Partitions. document: minimal, full, empty, not a mapping, malformed; keys: known, unknown; repo
 * name: owner/name, other; numbers: valid, below minimum, not a number; simulator: on, off; file:
 * present, absent. Boundary values: poll interval, workers, timeout and rate 0 and 1; daily budget
 * -1 and 0.
 */
@Tag("blackbox")
class AppConfigTest {
    private static final String MINIMAL = "repos:\n  - name: me/demo\n";

    @Test
    void srs24_minimalFileGetsDocumentedDefaults() {
        AppConfig config = AppConfig.parse(MINIMAL);
        assertEquals("me/demo", config.repos().get(0).name());
        assertEquals(15, config.pollIntervalMinutes());
        assertEquals(4, config.workers());
        assertEquals("gemini", config.llm().provider());
        assertEquals(20, config.llm().dailyBudget());
        assertEquals(30, config.llm().timeoutSeconds());
        assertEquals(LocalTime.of(9, 0), config.report().time());
        assertEquals(ZoneId.of("Asia/Karachi"), config.report().timezone());
        assertEquals(List.of("github", "slack"), config.report().channels());
        assertEquals("policies/default.policy", config.policyFile());
        assertEquals(false, config.simulator().enabled());
    }

    @Test
    void srs24_exampleFileInTheRepositoryIsValid() {
        AppConfig config = AppConfig.load(Path.of("config.example.yaml"));
        assertEquals(2, config.repos().size());
        assertEquals(
                "PYTHONPATH=/work/.deps python -m pytest -q",
                config.repos().get(0).test().orElseThrow().run());
        assertEquals(List.of("your-github-username"), config.alerts().mention());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "- a\n- b\n",
                "repos: [unclosed",
                MINIMAL + "colour: blue\n",
                "repos:\n  - name: no-slash\n",
                "repos:\n  - name: me/demo; rm -rf\n",
                MINIMAL + "poll_interval_minutes: 0\n",
                MINIMAL + "workers: 0\n",
                MINIMAL + "workers: many\n",
                MINIMAL + "llm: {daily_budget: -1}\n",
                MINIMAL + "llm: {timeout_seconds: 0}\n",
                MINIMAL + "llm: {provider: paid-thing}\n",
                MINIMAL + "report: {time: '25:00'}\n",
                MINIMAL + "report: {timezone: Mars/Base}\n",
                MINIMAL + "report: {channels: [telegram]}\n",
                MINIMAL + "simulator: {records_per_second: 0}\n",
            })
    void srs24_invalidDocumentsAreRejected(String yaml) {
        assertThrows(ConfigException.class, () -> AppConfig.parse(yaml));
    }

    @Test
    void fr21_theDefaultsNeedOnlyTheGitHubToken() {
        AppConfig d = AppConfig.defaults();
        assertEquals(List.of(), d.repos());
        assertEquals("none", d.llm().provider());
        assertEquals(List.of("github"), d.report().channels());
        assertEquals("policies/default.policy", d.policyFile());
        assertEquals(Set.of("SUPPLYGUARD_GITHUB_TOKEN"), d.requiredVariables());
    }

    @Test
    void fr21_aFileWithNoRepositoriesIsAccepted() {
        // FR-21: repositories can be connected from the dashboard instead.
        assertEquals(List.of(), AppConfig.parse("repos: []\n").repos());
        assertEquals(List.of(), AppConfig.parse("workers: 2\n").repos());
    }

    @Test
    void srs24_smallestAllowedNumbersAreAccepted() {
        AppConfig config =
                AppConfig.parse(
                        MINIMAL
                                + "poll_interval_minutes: 1\nworkers: 1\n"
                                + "llm: {daily_budget: 0, timeout_seconds: 1}\n"
                                + "simulator: {records_per_second: 1}\n");
        assertEquals(1, config.workers());
        assertEquals(0, config.llm().dailyBudget());
    }

    @Test
    void srs24_missingFileIsReportedByName(@TempDir Path dir) {
        Path missing = dir.resolve("nope.yaml");
        assertTrue(Files.notExists(missing));
        ConfigException e = assertThrows(ConfigException.class, () -> AppConfig.load(missing));
        assertTrue(e.getMessage().contains("nope.yaml"));
    }

    @Test
    void nfr4_requiredVariablesFollowTheChosenServices() {
        assertEquals(
                Set.of(
                        "SUPPLYGUARD_GITHUB_TOKEN",
                        "SUPPLYGUARD_GEMINI_API_KEY",
                        "SUPPLYGUARD_SLACK_WEBHOOK_URL"),
                AppConfig.parse(MINIMAL).requiredVariables());
        assertEquals(
                Set.of("SUPPLYGUARD_GITHUB_TOKEN"),
                AppConfig.parse(MINIMAL + "llm: {provider: ollama}\nreport: {channels: [github]}\n")
                        .requiredVariables());
        assertEquals(Set.of(), AppConfig.parse("simulator: {enabled: true}\n").requiredVariables());
    }

    @Test
    void srs24_collectionsCannotBeChanged() {
        AppConfig config = AppConfig.parse(MINIMAL);
        assertThrows(UnsupportedOperationException.class, () -> config.repos().clear());
        assertThrows(UnsupportedOperationException.class, () -> config.report().channels().clear());
        assertThrows(UnsupportedOperationException.class, () -> config.alerts().mention().clear());
    }
}
