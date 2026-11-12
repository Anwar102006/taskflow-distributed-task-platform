package com.taskflow.application;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.model.ApiKey;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.port.ApiKeyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Authenticates incoming {@code X-API-Key} credentials against PostgreSQL using prefix indexing,
 * authoritative DB clock expiration, salted SHA-256 hashing, and constant-time digest comparison.
 */
@Service
public class ApiKeyAuthenticationService {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyCryptoService cryptoService;

    public ApiKeyAuthenticationService(
            ApiKeyRepository apiKeyRepository,
            ApiKeyCryptoService cryptoService
    ) {
        this.apiKeyRepository = Objects.requireNonNull(apiKeyRepository, "apiKeyRepository cannot be null");
        this.cryptoService = Objects.requireNonNull(cryptoService, "cryptoService cannot be null");
    }

    @Transactional(readOnly = true)
    public Optional<TaskFlowPrincipal> authenticate(String rawApiKey) {
        Optional<ApiKeyCryptoService.ParsedApiKey> parsedOpt = cryptoService.parseRawKey(rawApiKey);
        if (parsedOpt.isEmpty()) {
            return Optional.empty();
        }
        ApiKeyCryptoService.ParsedApiKey parsed = parsedOpt.get();

        List<ApiKey> candidates = apiKeyRepository.findActiveNonExpiredByPrefix(parsed.keyPrefix());
        if (candidates.isEmpty()) {
            cryptoService.performDummyVerification(parsed.secretToken());
            return Optional.empty();
        }

        ApiKey matchedKey = null;
        for (ApiKey candidate : candidates) {
            boolean matches = cryptoService.verifySecret(
                    candidate.getSalt(),
                    parsed.secretToken(),
                    candidate.getSecretHash()
            );
            if (matches && matchedKey == null) {
                matchedKey = candidate;
            }
        }

        if (matchedKey == null) {
            return Optional.empty();
        }

        Optional<Set<TaskFlowRole>> roles = parseRoles(matchedKey.getRoles());
        if (roles.isEmpty() || roles.get().isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(new TaskFlowPrincipal(
                matchedKey.getId(),
                matchedKey.getKeyPrefix(),
                matchedKey.getClientName(),
                matchedKey.getTenantId(),
                roles.get()
        ));
    }

    private Optional<Set<TaskFlowRole>> parseRoles(String rawRoles) {
        if (rawRoles == null || rawRoles.isBlank()) {
            return Optional.empty();
        }
        try {
            Set<TaskFlowRole> parsed = new LinkedHashSet<>();
            Arrays.stream(rawRoles.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(TaskFlowRole::fromString)
                    .forEach(parsed::add);
            return Optional.of(Set.copyOf(parsed));
        } catch (DomainValidationException ex) {
            return Optional.empty();
        }
    }
}

