package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/** Strict Docker/PostgreSQL preflight included only in the gate2-acceptance Maven profile. */
class Gate2DockerAcceptanceIT {
    @Test
    @SuppressWarnings("resource") // Deterministically closed by the try-with-resources block below.
    void disposablePostgresCanStartForRequiredIntegrationTests() throws Exception {
        try (var postgres = new PostgreSQLContainer<>("postgres:17-alpine")
                .withDatabaseName("gate2_acceptance")
                .withUsername("gate2_test")
                .withPassword("gate2_test_password")) {
            postgres.start();
            try (var connection = DriverManager.getConnection(
                    postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
                assertThat(connection.isValid(2)).isTrue();
            }
        }
    }
}
