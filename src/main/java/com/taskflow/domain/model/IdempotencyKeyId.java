package com.taskflow.domain.model;

import java.io.Serializable;
import java.util.Objects;

/**
 * Composite Primary Key for IdempotencyKey entity: (scope, key).
 */
public class IdempotencyKeyId implements Serializable {

    private String scope;
    private String key;

    public IdempotencyKeyId() {
    }

    public IdempotencyKeyId(String scope, String key) {
        this.scope = scope;
        this.key = key;
    }

    public String getScope() {
        return scope;
    }

    public String getKey() {
        return key;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        IdempotencyKeyId that = (IdempotencyKeyId) o;
        return Objects.equals(scope, that.scope) && Objects.equals(key, that.key);
    }

    @Override
    public int hashCode() {
        return Objects.hash(scope, key);
    }
}

