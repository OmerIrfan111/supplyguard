package io.supplyguard.adt;

/** Signals that a dependency chain is deeper than {@link DependencyGraph#MAX_DEPTH}. */
public final class GraphTooDeepException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what happened; mentions the depth limit
     * @requires message is not null
     * @ensures getMessage() equals message
     */
    public GraphTooDeepException(String message) {
        super(message);
    }
}
