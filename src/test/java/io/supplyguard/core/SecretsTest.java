package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. required variable: present, absent, blank; number missing: 0, 1, 2; environment:
 * unrelated variables present. Boundary values: no required variables.
 */
@Tag("blackbox")
class SecretsTest {
    private static final String A = "SUPPLYGUARD_GITHUB_TOKEN";
    private static final String B = "SUPPLYGUARD_WEBHOOK_SECRET";

    @Test
    void nfr4_presentVariablesAreReadAndUnrelatedOnesDropped() {
        Secrets secrets = Secrets.load(Map.of(A, "tok-123", "PATH", "/bin"), List.of(A));
        assertEquals(Optional.of("tok-123"), secrets.get(A));
        assertEquals(Optional.empty(), secrets.get("PATH"));
    }

    @Test
    void nfr4_everyMissingOrBlankVariableIsNamed() {
        ConfigException e =
                assertThrows(
                        ConfigException.class,
                        () -> Secrets.load(Map.of(B, "  "), List.of(A, B)));
        assertTrue(e.getMessage().contains(A), e.getMessage());
        assertTrue(e.getMessage().contains(B), e.getMessage());
    }

    @Test
    void nfr4_nothingRequiredSucceedsOnEmptyEnvironment() {
        assertEquals(Optional.empty(), Secrets.load(Map.of(), List.of()).get(A));
    }

    @Test
    void nfr4_textFormNeverShowsValues() {
        Secrets secrets = Secrets.load(Map.of(A, "tok-123"), List.of(A));
        assertFalse(secrets.toString().contains("tok-123"));
    }

    @Test
    void nfr4_laterChangesToTheSourceMapHaveNoEffect() {
        Map<String, String> env = new HashMap<>(Map.of(A, "tok-123"));
        Secrets secrets = Secrets.load(env, List.of(A));
        env.put(A, "changed");
        assertEquals(Optional.of("tok-123"), secrets.get(A));
        assertThrows(UnsupportedOperationException.class, () -> secrets.values().clear());
    }
}
