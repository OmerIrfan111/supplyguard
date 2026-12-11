package io.supplyguard.core;

/** Signals missing or invalid configuration. The message is safe to show to an operator. */
public final class ConfigException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is wrong and how to fix it; contains no secret values
     * @requires message is not null
     * @ensures getMessage() equals message
     */
    public ConfigException(String message) {
        super(message);
    }
}
