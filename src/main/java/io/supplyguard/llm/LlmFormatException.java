package io.supplyguard.llm;

import io.supplyguard.core.ServiceException;

/** A model answered, but not in the required JSON shape. */
public final class LlmFormatException extends ServiceException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what was wrong; never contains the model's text
     * @requires message is not null
     * @ensures getMessage() equals message
     */
    public LlmFormatException(String message) {
        super(message, null);
    }
}
