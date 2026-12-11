package io.supplyguard.core;

import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.nio.charset.StandardCharsets;

/**
 * Log encoder that masks secrets in the finished line, including exception text.
 *
 * <p>Thread safety: its only added state is an immutable {@link Redactor}.
 */
public final class RedactingEncoder extends PatternLayoutEncoder {
    private final Redactor redactor = Redactor.fromEnvironment(System.getenv());

    /**
     * Creates an encoder that hides this process's SupplyGuard variables and known token shapes.
     *
     * @requires true
     * @ensures the encoder still needs a context, a pattern and a call to start()
     */
    public RedactingEncoder() {
        super();
    }

    /**
     * Starts the encoder using UTF-8.
     *
     * @requires a context and a pattern are set
     * @ensures the encoder is started and writes UTF-8
     */
    @Override
    public void start() {
        setCharset(StandardCharsets.UTF_8);
        super.start();
    }

    /**
     * Formats one log event.
     *
     * @param event the event to format
     * @return the formatted line in UTF-8 with secrets masked
     * @requires the encoder has been started and event is not null
     * @ensures event is not modified
     */
    @Override
    public byte[] encode(ILoggingEvent event) {
        String line = new String(super.encode(event), StandardCharsets.UTF_8);
        return redactor.redact(line).getBytes(StandardCharsets.UTF_8);
    }
}
