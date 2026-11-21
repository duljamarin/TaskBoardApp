package com.taskboard.exception;

/**
 * The caller sent something the application cannot accept.
 *
 * <p>Maps to 400. Used instead of {@code IllegalArgumentException} so that a genuine programming
 * error — which is also an {@code IllegalArgumentException} — is not reported to the client as a
 * bad request.
 */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
