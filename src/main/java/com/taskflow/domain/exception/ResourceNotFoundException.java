package com.taskflow.domain.exception;

/**
 * Thrown when a requested resource does not exist or is outside the caller's tenant scope.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}

