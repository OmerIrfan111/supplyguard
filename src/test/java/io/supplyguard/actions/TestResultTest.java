package io.supplyguard.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Partitions. exit code: zero, non-zero; timed out: yes, no; duration: negative, zero. */
@Tag("blackbox")
class TestResultTest {

    @Test
    void fr14_onlyAFinishedZeroExitPasses() {
        assertEquals(true, new TestResult(0, false, "", Duration.ZERO).passed());
        assertEquals(false, new TestResult(1, false, "", Duration.ZERO).passed());
        assertEquals(false, new TestResult(0, true, "", Duration.ZERO).passed());
    }

    @Test
    void fr14_negativeDurationIsRejected() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new TestResult(0, false, "", Duration.ofSeconds(-1)));
    }
}
