package com.taskflow.infrastructure.security;

import com.taskflow.application.ApiKeyService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/**
 * Explicit CLI provisioning utility triggered only when {@code --provision-admin} is passed.
 * Disabled in normal API/worker startup and tests.
 * Outputs the initial administrative API key once to standard output and never logs secrets.
 */
@Component
public class AdminProvisioningRunner implements ApplicationRunner {

    private final ApiKeyService apiKeyService;

    public AdminProvisioningRunner(ApiKeyService apiKeyService) {
        this.apiKeyService = Objects.requireNonNull(apiKeyService, "apiKeyService cannot be null");
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!args.containsOption("provision-admin")) {
            return;
        }

        String clientName = singleOption(args, "client-name", "bootstrap-admin");
        String tenantId = singleOption(args, "tenant-id", "default");
        Instant expiresAt = parseExpiration(args);

        ApiKeyService.CreatedApiKeyResult created = apiKeyService.provisionAdminKey(clientName, tenantId, expiresAt);

        System.out.println("=================================================================");
        System.out.println("TaskFlow Initial Admin API Key Provisioned");
        System.out.println("Key ID     : " + created.keyId());
        System.out.println("Key Prefix : " + created.keyPrefix());
        System.out.println("Client     : " + created.clientName());
        System.out.println("Tenant     : " + created.tenantId());
        System.out.println("Expires At : " + (created.expiresAt() != null ? created.expiresAt() : "never"));
        System.out.println("API Key    : " + created.apiKey());
        System.out.println("Store this API key securely now; it cannot be displayed again.");
        System.out.println("=================================================================");
    }

    private static String singleOption(ApplicationArguments args, String name, String defaultValue) {
        List<String> values = args.getOptionValues(name);
        if (values == null || values.isEmpty() || values.get(0) == null || values.get(0).isBlank()) {
            return defaultValue;
        }
        return values.get(0).trim();
    }

    private static Instant parseExpiration(ApplicationArguments args) {
        List<String> expiresAtValues = args.getOptionValues("expires-at");
        if (expiresAtValues != null && !expiresAtValues.isEmpty() && !expiresAtValues.get(0).isBlank()) {
            return Instant.parse(expiresAtValues.get(0).trim());
        }
        List<String> daysValues = args.getOptionValues("expires-in-days");
        if (daysValues != null && !daysValues.isEmpty() && !daysValues.get(0).isBlank()) {
            long days = Long.parseLong(daysValues.get(0).trim());
            if (days <= 0) {
                throw new IllegalArgumentException("--expires-in-days must be positive");
            }
            return Instant.now().plus(days, ChronoUnit.DAYS);
        }
        return null;
    }
}

