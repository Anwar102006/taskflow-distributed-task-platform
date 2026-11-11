package com.taskflow.api.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that an optional task priority matches one of:
 * LOW, NORMAL, HIGH, or CRITICAL.
 */
@Documented
@Constraint(validatedBy = TaskPriorityValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidTaskPriority {

    String message() default "priority must be one of: LOW, NORMAL, HIGH, CRITICAL";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}

