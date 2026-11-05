package com.taskflow;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
@DisplayName("PostgreSQL Testcontainers Connectivity & Migration Verification")
class PostgresTestcontainersConnectivityTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("taskflow_test")
            .withUsername("test_user")
            .withPassword("test_password");

    @Test
    @DisplayName("Verify Docker availability, PostgreSQL 16 container startup, and Flyway migration")
    void testPostgresContainerAndFlyway() throws Exception {
        boolean dockerAvailable = false;
        try {
            dockerAvailable = DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            // Docker client not available
        }

        Assumptions.assumeTrue(dockerAvailable, "Docker daemon is not running; skipping live Testcontainers container test");

        assertThat(postgres.isRunning()).isTrue();

        // 1. Test basic JDBC connectivity to real PostgreSQL 16 container
        try (Connection conn = DriverManager.getConnection(
                postgres.getJdbcUrl(),
                postgres.getUsername(),
                postgres.getPassword()
        )) {
            try (Statement stmt = conn.createStatement()) {
                try (ResultSet rs = stmt.executeQuery("SELECT version();")) {
                    assertThat(rs.next()).isTrue();
                    String version = rs.getString(1);
                    assertThat(version).containsIgnoringCase("PostgreSQL 16");
                }
            }
        }

        // 2. Execute Flyway migration against real PostgreSQL 16 container
        Flyway flyway = Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();

        var migrateResult = flyway.migrate();
        assertThat(migrateResult.success).isTrue();
        assertThat(migrateResult.migrationsExecuted).isGreaterThanOrEqualTo(1);
    }
}

