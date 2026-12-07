package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Partitions. text: no secret, one occurrence, several occurrences; secret source: known value,
 * recognised token shape; known values: blank, shorter than 4, exactly 4, one containing another.
 * Boundary values: secret length 3 and 4; empty text.
 *
 * <p>Fake tokens are assembled at run time so that secret scanners do not flag this file.
 */
@Tag("blackbox")
class RedactorTest {
    private static final String GITHUB = "ghp_" + "a1B2".repeat(9);
    private static final String FINE_GRAINED = "github_pat_" + "x9_Z".repeat(10);
    private static final String GEMINI = "AIza" + "Sy0-".repeat(9);
    private static final String SLACK =
            "https://hooks.slack.com/services/" + "T000/B000/" + "abcDEF123";

    @Test
    void nfr4_textWithoutSecretsIsUnchanged() {
        assertEquals("push on demo", new Redactor(List.of("hunter22")).redact("push on demo"));
        assertEquals("", new Redactor(List.of()).redact(""));
    }

    @Test
    void nfr4_everyOccurrenceOfAKnownSecretIsMasked() {
        Redactor redactor = new Redactor(List.of("hunter22"));
        assertEquals("a=*** b=***", redactor.redact("a=hunter22 b=hunter22"));
    }

    @Test
    void nfr4_secretShorterThanFourIsIgnoredAndFourIsMasked() {
        assertEquals("abc", new Redactor(List.of("abc", " ", "")).redact("abc"));
        assertEquals("***", new Redactor(List.of("abcd")).redact("abcd"));
    }

    @Test
    void nfr4_longerSecretContainingShorterOneIsFullyMasked() {
        Redactor redactor = new Redactor(List.of("pass", "password-1"));
        assertEquals("***", redactor.redact("password-1"));
    }

    @Test
    void nfr4_recognisedTokenShapesAreMaskedWithoutBeingKnown() {
        Redactor redactor = new Redactor(List.of());
        for (String token : List.of(GITHUB, FINE_GRAINED, GEMINI, SLACK)) {
            String out = redactor.redact("value " + token + " end");
            assertEquals("value *** end", out);
        }
    }

    @Test
    void nfr4_bearerHeaderValueIsMasked() {
        String out = new Redactor(List.of()).redact("Authorization: Bearer abc.def-ghi");
        assertFalse(out.contains("abc.def-ghi"));
    }

    @Test
    void nfr4_environmentSecretsAreMaskedButOtherVariablesAreNot() {
        Redactor redactor =
                Redactor.fromEnvironment(
                        Map.of("SUPPLYGUARD_WEBHOOK_SECRET", "s3cr3t-value", "HOME", "/home/me"));
        assertEquals("*** /home/me", redactor.redact("s3cr3t-value /home/me"));
    }
}
