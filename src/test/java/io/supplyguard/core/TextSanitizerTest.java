package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * NFR-3. Untrusted text is made inert before it is published. Partitions: plain text, HTML,
 * Markdown link and image, bare URL, mention, code fence, control characters, over the limit.
 */
@Tag("blackbox")
class TextSanitizerTest {
    @Test
    void plainTextIsUnchanged() {
        assertEquals("Line one\nline two", TextSanitizer.clean("Line one\nline two", 100));
    }

    @Test
    void activeContentIsNeutralised() {
        String out =
                TextSanitizer.clean(
                        "<img src=x onerror=alert(1)> ![pic](https://evil.example/p.png) "
                                + "[click](https://evil.example) https://evil.example/x @admin ```end``` \u0007\r",
                        1000);
        assertFalse(out.contains("<"));
        assertFalse(out.contains("https://"));
        assertFalse(out.contains("@admin"));
        assertFalse(out.contains("```"));
        assertFalse(out.contains("\u0007"));
        assertFalse(out.contains("\r"));
        assertTrue(out.contains("click"));
        assertTrue(out.contains("(at)admin"));
    }

    @Test
    void longTextIsCut() {
        String out = TextSanitizer.clean("a".repeat(50), 10);
        assertEquals(10, out.length());
        assertTrue(out.endsWith("..."));
    }
}
