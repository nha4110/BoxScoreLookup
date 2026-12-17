package com.boxscore.backend.database;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class DatabaseStartupCheck implements ApplicationRunner {

    private final DataSourceProperties dataSourceProperties;
    private final DataSource dataSource;

    public DatabaseStartupCheck(DataSourceProperties dataSourceProperties, DataSource dataSource) {
        this.dataSourceProperties = dataSourceProperties;
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        requireConfigured(dataSourceProperties.getUrl(), "SPRING_DATASOURCE_URL");
        requireConfigured(dataSourceProperties.getUsername(), "SPRING_DATASOURCE_USERNAME");
        requireConfigured(dataSourceProperties.getPassword(), "SPRING_DATASOURCE_PASSWORD");

        try (Connection connection = dataSource.getConnection()) {
            if (!connection.isValid(5)) {
                throw new IllegalStateException("PostgreSQL connectivity check failed; application startup aborted.");
            }
        } catch (SQLException | RuntimeException exception) {
            // Hikari/driver errors can include connection details; emit only a safe summary.
            throw new IllegalStateException(
                    "PostgreSQL connectivity check failed; verify datasource configuration and network access.");
        }
    }

    private static void requireConfigured(String value, String variableName) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(
                    "Required database configuration is missing: " + variableName + ". Application startup aborted.");
        }
    }
}
