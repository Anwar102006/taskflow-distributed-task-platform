package com.taskflow.domain.exception;

/**
 * Thrown when an administrator attempts to revoke the API key currently authenticating the request.
 */
public class SelfRevocationNotAllowedException extends RuntimeException {

    public SelfRevocationNotAllowedException(String message) {
        super(message);
    }
}

