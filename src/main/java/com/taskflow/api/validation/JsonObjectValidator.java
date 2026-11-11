package com.taskflow.api.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import tools.jackson.databind.JsonNode;

/**
 * Jakarta Bean Validation validator enforcing that task payload roots are JSON objects.
 */
public class JsonObjectValidator implements ConstraintValidator<JsonObject, JsonNode> {

    @Override
    public boolean isValid(JsonNode value, ConstraintValidatorContext context) {
        return value != null && value.isObject();
    }
}

