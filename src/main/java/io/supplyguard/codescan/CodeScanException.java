package io.supplyguard.codescan;

/** A code scan could not be done; the message is written for the user. */
public final class CodeScanException extends Exception {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what went wrong, for the user
     * @requires message is not blank
     * @ensures getMessage() is message
     */
    public CodeScanException(String message) {
        super(message);
    }
}
