package io.supplyguard.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. identifiers: none, one, several, repeated, lower case, GHSA, too short; ranges: word
 * forms (before, through, and earlier, from), symbol forms, combined, none; text: ordinary, 200 000
 * characters of digits and dots. Boundary values: 7-digit CVE number, 3-digit number.
 */
@Tag("blackbox")
class AdvisoryExtractorTest {
    private static List<String[]> labelled() throws IOException {
        try (InputStream in =
                AdvisoryExtractorTest.class.getResourceAsStream("/advisories-labelled.tsv")) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            List<String[]> rows = new ArrayList<>();
            for (String line : text.split("\n")) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    rows.add(line.split("\t", -1));
                }
            }
            return rows;
        }
    }

    private static Set<String> set(String csv) {
        return csv.equals("-") ? Set.of() : new TreeSet<>(List.of(csv.split(",")));
    }

    @Test
    void fr7_atLeastThirtyLabelledTextsAreExtractedCorrectly() throws IOException {
        List<String[]> rows = labelled();
        assertTrue(rows.size() >= 30, "rows: " + rows.size());
        List<String> misses = new ArrayList<>();
        for (String[] row : rows) {
            AdvisoryExtractor.Extraction got = AdvisoryExtractor.extract(row[0]);
            List<String> wantRanges = row[2].equals("-") ? List.of() : List.of(row[2].split(","));
            if (!got.ids().equals(set(row[1])) || !got.ranges().equals(wantRanges)) {
                misses.add(row[0] + " -> " + got);
            }
        }
        assertEquals(List.of(), misses);
    }

    @Test
    void fr7_knownMissesStillMiss() {
        assertEquals(
                List.of(),
                AdvisoryExtractor.extract("All versions of this package are affected.").ranges());
        assertEquals(
                List.of(),
                AdvisoryExtractor.extract("Versions 1.0 to 1.5 inclusive are vulnerable.")
                        .ranges());
        assertEquals(Set.of(), AdvisoryExtractor.extract("CVE-2024-1 is too short.").ids());
    }

    @Test
    void fr7_veryLongInputIsHandledQuickly() {
        String hostile = "1.".repeat(100_000) + " before " + "9".repeat(100_000);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> AdvisoryExtractor.extract(hostile));
    }
}
