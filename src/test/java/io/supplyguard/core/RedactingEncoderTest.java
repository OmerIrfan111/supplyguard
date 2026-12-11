package io.supplyguard.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import ch.qos.logback.core.OutputStreamAppender;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Partitions. token position: message, message argument, exception message. */
@Tag("whitebox")
class RedactingEncoderTest {
    private static final String TOKEN = "ghp_" + "Zz09".repeat(9);

    @Test
    void nfr4_tokensNeverReachTheLogOutput() {
        LoggerContext context = new LoggerContext();
        context.setMDCAdapter(new LogbackMDCAdapter());
        RedactingEncoder encoder = new RedactingEncoder();
        encoder.setContext(context);
        encoder.setPattern("%msg%n%ex");
        encoder.start();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OutputStreamAppender<ILoggingEvent> appender = new OutputStreamAppender<>();
        appender.setContext(context);
        appender.setEncoder(encoder);
        appender.setOutputStream(bytes);
        appender.start();
        Logger logger = context.getLogger("test");
        logger.addAppender(appender);

        logger.error("direct " + TOKEN + " argument {}", TOKEN, new IllegalStateException(TOKEN));

        String out = bytes.toString(StandardCharsets.UTF_8);
        assertFalse(out.contains(TOKEN), out);
        assertTrue(out.contains("direct *** argument ***"), out);
        assertTrue(out.contains("IllegalStateException: ***"), out);
    }
}
