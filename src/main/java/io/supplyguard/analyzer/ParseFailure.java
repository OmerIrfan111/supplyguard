package io.supplyguard.analyzer;

/** Signals that a repository file or advisory could not be read. The text is safe to log. */
public final class ParseFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is wrong, naming the file where there is one
     * @requires message is not null
     * @ensures getMessage() equals message
     */
    public ParseFailure(String message) {
        super(message);
    }
}
