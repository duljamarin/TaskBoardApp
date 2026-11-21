package com.taskboard.exception;

/**
 * The request is well-formed but conflicts with the current state of the resource — a duplicate
 * name, or an operation the resource's state forbids.
 *
 * <p>Maps to 409. Distinguishes "you cannot do this to this resource right now" from
 * {@link InvalidRequestException}, which means the request itself was wrong.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
