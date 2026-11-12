package com.taskflow;

import com.taskflow.api.AdminApiKeyController;
import com.taskflow.api.TaskController;
import com.taskflow.application.ApiKeyAuthenticationService;
import com.taskflow.application.TaskFlowPrincipal;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.infrastructure.security.AdminProvisioningRunner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.SecurityFilterChain;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@DisplayName("Worker Profile Startup, Zero-Auto-Admin Invariant & CLI Provisioning Tests")
class WorkerProfileAndCliBootstrapTests {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("taskflow_worker_cli_test")
            .withUsername("taskflow_wc_user")
            .withPassword("taskflow_wc_pw");

    @Test
    @DisplayName("Worker profile starts cleanly without API/Security web beans and creates zero default API keys")
    void workerProfileStartsCleanlyWithoutApiWebBeansOrDefaultKeys() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(TaskFlowApplication.class)
                .profiles("worker")
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--management.server.port=-1"
                )) {

            assertThat(ctx.getBeansOfType(SecurityFilterChain.class)).isEmpty();
            assertThat(ctx.getBeansOfType(TaskController.class)).isEmpty();
            assertThat(ctx.getBeansOfType(AdminApiKeyController.class)).isEmpty();

            JdbcTemplate jdbc = ctx.getBean(JdbcTemplate.class);
            jdbc.execute("DELETE FROM api_keys");
            Integer keyCount = jdbc.queryForObject("SELECT COUNT(*) FROM api_keys", Integer.class);
            assertThat(keyCount).isZero();

            // CLI provisioning runner creates one ROLE_ADMIN key only when --provision-admin is supplied
            AdminProvisioningRunner runner = ctx.getBean(AdminProvisioningRunner.class);
            ApiKeyAuthenticationService authService = ctx.getBean(ApiKeyAuthenticationService.class);

            PrintStream originalOut = System.out;
            ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
            try {
                System.setOut(new PrintStream(capturedOut, true, StandardCharsets.UTF_8));
                runner.run(new DefaultApplicationArguments(
                        "--provision-admin",
                        "--client-name=cli-ops-admin",
                        "--tenant-id=tenant-ops"
                ));
            } finally {
                System.setOut(originalOut);
            }

            String cliOutput = capturedOut.toString(StandardCharsets.UTF_8);
            Matcher matcher = Pattern.compile("API Key\\s*:\\s*(tf_live_[0-9a-f]{12}_[A-Za-z0-9_-]+)").matcher(cliOutput);
            assertThat(matcher.find()).isTrue();
            String provisionedRawKey = matcher.group(1);

            Optional<TaskFlowPrincipal> principal = authService.authenticate(provisionedRawKey);
            assertThat(principal).isPresent();
            assertThat(principal.get().clientName()).isEqualTo("cli-ops-admin");
            assertThat(principal.get().tenantId()).isEqualTo("tenant-ops");
            assertThat(principal.get().roles()).containsExactly(TaskFlowRole.ROLE_ADMIN);
        }
    }
}

