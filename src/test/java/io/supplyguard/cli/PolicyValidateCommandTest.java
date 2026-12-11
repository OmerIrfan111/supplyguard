package io.supplyguard.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** SRS 3.3.1, T4.4. Partitions: valid file, invalid file, missing file, shipped default policy. */
@Tag("blackbox")
class PolicyValidateCommandTest {
    @TempDir Path dir;
    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private int validate(String file) {
        return Main.execute(
                new String[] {"policy", "validate", file},
                Map.of(),
                new PrintWriter(out, true),
                new PrintWriter(err, true),
                command -> new CommandRunner.Result(0, ""));
    }

    @Test
    void srs331_validPolicyIsAccepted() throws IOException {
        Path file = Files.writeString(dir.resolve("ok.policy"), "IF cvss > 1 THEN log\n");
        assertEquals(0, validate(file.toString()), err.toString());
        assertTrue(out.toString().contains("OK"), out.toString());
    }

    @Test
    void srs331_errorsAreListedWithLineAndColumn() throws IOException {
        Path file =
                Files.writeString(
                        dir.resolve("bad.policy"), "IF cvss > 1 THEN log\nIF cvss > 1 pr\n");
        assertEquals(1, validate(file.toString()));
        assertTrue(out.toString().contains(":2:"), out.toString());
    }

    @Test
    void srs331_missingFileIsAUsageError() {
        assertEquals(2, validate(dir.resolve("none.policy").toString()));
    }

    @Test
    void srs331_shippedDefaultPolicyIsValid() {
        assertEquals(0, validate("policies/default.policy"), out + err.toString());
    }
}
