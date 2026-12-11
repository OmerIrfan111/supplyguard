package io.supplyguard.core;

/** Signals that an external service or tool failed. The message contains no secret. */
public class ServiceException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what failed
     * @param cause the underlying failure, or null
     * @requires message is not null and contains no secret
     * @ensures getMessage() equals message
     */
    public ServiceException(String message, Throwable cause) {
        super(message, cause);
    }
}
