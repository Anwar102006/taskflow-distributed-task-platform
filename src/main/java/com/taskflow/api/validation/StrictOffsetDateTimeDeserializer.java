package com.taskflow.api.validation;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Jackson 3 deserializer requiring an ISO-8601 timestamp string with explicit timezone offset
 * (e.g. {@code 2026-12-01T10:15:30Z} or {@code 2026-12-01T10:15:30+05:30}).
 * Rejects numeric epoch values, blank strings, and timestamps lacking timezone offsets.
 */
public class StrictOffsetDateTimeDeserializer extends ValueDeserializer<OffsetDateTime> {

    @Override
    public OffsetDateTime deserialize(JsonParser p, DeserializationContext ctxt) throws JacksonException {
        JsonToken token = p.currentToken();
        if (token == JsonToken.VALUE_NULL) {
            return null;
        }
        if (token != JsonToken.VALUE_STRING) {
            throw MismatchedInputException.from(p, OffsetDateTime.class,
                    "Expected an ISO-8601 timestamp string with timezone offset");
        }

        String raw = p.getString();
        if (raw == null || raw.isBlank()) {
            throw InvalidFormatException.from(p,
                    "Timestamp must be a non-blank ISO-8601 timestamp with timezone offset",
                    raw,
                    OffsetDateTime.class);
        }

        try {
            return OffsetDateTime.parse(raw, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException ex) {
            throw InvalidFormatException.from(p,
                    "Timestamp must be a valid ISO-8601 timestamp with timezone offset",
                    raw,
                    OffsetDateTime.class);
        }
    }
}

