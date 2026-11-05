package com.taskflow.domain.exception;

/**
 * Thrown when a domain invariant or validation rule is violated.
 */
public class DomainValidationException extends RuntimeException {

    public DomainValidationException(String message) {
        super(message);
    }
}

