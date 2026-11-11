package com.taskflow.api.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.util.Set;

/**
 * Validator enforcing allowed TaskFlow priority string values when supplied.
 * Null (omitted) values are accepted and defaulted to NORMAL during mapping.
 */
public class TaskPriorityValidator implements ConstraintValidator<ValidTaskPriority, String> {

    private static final Set<String> ALLOWED_PRIORITIES = Set.of("LOW", "NORMAL", "HIGH", "CRITICAL");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return ALLOWED_PRIORITIES.contains(value);
    }
}

