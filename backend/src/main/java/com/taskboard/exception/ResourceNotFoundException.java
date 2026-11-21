package com.taskboard.exception;

/**
 * Exception thrown when a requested resource is not found.
 *
 * <p>No {@code @ResponseStatus}: {@link GlobalExceptionHandler} maps it, and having both meant two
 * places deciding the status and the body.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }

    public ResourceNotFoundException(String resourceName, String fieldName, Object fieldValue) {
        super(String.format("%s not found with %s: '%s'", resourceName, fieldName, fieldValue));
    }

    public ResourceNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
