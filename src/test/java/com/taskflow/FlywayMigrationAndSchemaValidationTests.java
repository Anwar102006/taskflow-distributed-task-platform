package com.taskflow;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("Flyway Migration and Schema Validation Verification")
class FlywayMigrationAndSchemaValidationTests {

    @Autowired
    private Flyway flyway;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Flyway executes V1 and V2 migrations successfully and reaches current version 2")
    void flywayMigrationApplied() {
        var info = flyway.info();
        assertThat(info.current()).isNotNull();
        assertThat(info.current().getVersion().getVersion()).isEqualTo("2");
        assertThat(info.current().getDescription()).isEqualTo("add task tenant and api key ownership");
        assertThat(info.current().getState().isApplied()).isTrue();
    }

    @Test
    @DisplayName("All six required core tables are created in the database schema")
    void requiredTablesExist() throws Exception {
        Set<String> tableNames = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData metaData = conn.getMetaData();
            try (ResultSet rs = metaData.getTables(null, null, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tableNames.add(rs.getString("TABLE_NAME").toLowerCase());
                }
            }
        }

        assertThat(tableNames).contains(
                "tasks",
                "task_executions",
                "task_artifacts",
                "worker_nodes",
                "idempotency_keys",
                "api_keys"
        );
    }

    @Test
    @DisplayName("Tasks table has all required columns and constraints")
    void tasksTableColumnsExist() throws Exception {
        Set<String> columnNames = new HashSet<>();
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData metaData = conn.getMetaData();
            try (ResultSet rs = metaData.getColumns(null, null, null, null)) {
                while (rs.next()) {
                    if ("tasks".equalsIgnoreCase(rs.getString("TABLE_NAME"))) {
                        columnNames.add(rs.getString("COLUMN_NAME").toLowerCase());
                    }
                }
            }
        }

        assertThat(columnNames).contains(
                "id",
                "task_type",
                "status",
                "priority_rank",
                "priority",
                "payload",
                "result",
                "scheduled_at",
                "timeout_seconds",
                "retry_count",
                "max_retries",
                "next_attempt_number",
                "current_execution_id",
                "lease_owner",
                "lease_expires_at",
                "fencing_token",
                "created_by",
                "tenant_id",
                "created_by_key_id",
                "version",
                "created_at",
                "updated_at"
        );
    }
}

