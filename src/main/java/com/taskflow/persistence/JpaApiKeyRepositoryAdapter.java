package com.taskflow.persistence;

import com.taskflow.domain.model.ApiKey;
import com.taskflow.domain.port.ApiKeyRepository;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence adapter bridging {@link ApiKeyRepository} to PostgreSQL.
 */
@Repository
public class JpaApiKeyRepositoryAdapter implements ApiKeyRepository {

    private final SpringDataApiKeyJpaRepository jpaRepository;

    public JpaApiKeyRepositoryAdapter(SpringDataApiKeyJpaRepository jpaRepository) {
        this.jpaRepository = Objects.requireNonNull(jpaRepository, "jpaRepository cannot be null");
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public ApiKey persistNew(ApiKey apiKey) {
        Objects.requireNonNull(apiKey, "apiKey cannot be null");

        int rowsAffected = jpaRepository.insertApiKey(
                apiKey.getId(),
                apiKey.getKeyPrefix(),
                apiKey.getSalt(),
                apiKey.getSecretHash(),
                apiKey.getClientName(),
                apiKey.getTenantId(),
                apiKey.getRoles(),
                apiKey.isActive(),
                apiKey.getExpiresAt()
        );

        if (rowsAffected != 1) {
            throw new DataRetrievalFailureException(
                    String.format("Expected 1 api_keys row to be inserted for id %s, but affected %d rows",
                            apiKey.getId(), rowsAffected));
        }

        return jpaRepository.findById(apiKey.getId())
                .orElseThrow(() -> new DataRetrievalFailureException(
                        "Inserted API key could not be reloaded from persistence store: " + apiKey.getId()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ApiKey> findActiveNonExpiredByPrefix(String keyPrefix) {
        Objects.requireNonNull(keyPrefix, "keyPrefix cannot be null");
        return jpaRepository.findActiveNonExpiredByPrefix(keyPrefix);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ApiKey> findByIdAndTenantId(UUID id, String tenantId) {
        Objects.requireNonNull(id, "id cannot be null");
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        return jpaRepository.findByIdAndTenantId(id, tenantId);
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public int revokeByIdAndTenantId(UUID id, String tenantId) {
        Objects.requireNonNull(id, "id cannot be null");
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        return jpaRepository.revokeByIdAndTenantId(id, tenantId);
    }
}

