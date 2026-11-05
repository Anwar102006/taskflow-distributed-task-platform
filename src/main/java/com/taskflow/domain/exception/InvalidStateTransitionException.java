package com.taskflow.domain.exception;

/**
 * Thrown when an illegal state machine transition is attempted on a Task or Execution.
 */
public class InvalidStateTransitionException extends RuntimeException {

    public InvalidStateTransitionException(String message) {
        super(message);
    }

    public InvalidStateTransitionException(String fromState, String toState, String reason) {
        super(String.format("Invalid state transition from [%s] to [%s]: %s", fromState, toState, reason));
    }
}

