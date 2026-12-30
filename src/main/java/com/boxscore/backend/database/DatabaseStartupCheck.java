package com.boxscore.backend.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Set;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class DatabaseStartupCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DatabaseStartupCheck.class);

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
            // Hikari/driver errors can include connection details; log only safe metadata and preserve cause.
            SQLException sqlException = findSqlException(exception);
            String sqlState = sqlException != null && StringUtils.hasText(sqlException.getSQLState())
                    ? sqlException.getSQLState()
                    : "none";
            String vendorCode = sqlException != null
                    ? Integer.toString(sqlException.getErrorCode())
                    : "none";
            String causeClass = exception.getCause() != null
                    ? exception.getCause().getClass().getName()
                    : "none";
            String sanitizedMessage = sanitizeMessage(sqlException != null ? sqlException : exception);
            log.error(
                    "PostgreSQL connectivity check failed: exceptionClass={}, sqlState={}, vendorCode={}, causeClass={}, sanitizedMessage={}",
                    exception.getClass().getName(),
                    sqlState,
                    vendorCode,
                    causeClass,
                    sanitizedMessage);
            throw new IllegalStateException(
                    "PostgreSQL connectivity check failed; verify datasource configuration and network access.",
                    exception);
        }
    }

    static SQLException findSqlException(Throwable root) {
        if (root == null) {
            return null;
        }
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Throwable> queue = new ArrayDeque<>();
        queue.add(root);
        SQLException firstSqlException = null;

        while (!queue.isEmpty()) {
            Throwable current = queue.removeFirst();
            if (!visited.add(current)) {
                continue;
            }
            if (current instanceof SQLException sqlException) {
                if (StringUtils.hasText(sqlException.getSQLState())) {
                    return sqlException;
                }
                if (firstSqlException == null) {
                    firstSqlException = sqlException;
                }
                SQLException nextException = sqlException.getNextException();
                if (nextException != null && !visited.contains(nextException)) {
                    queue.addLast(nextException);
                }
            }
            Throwable cause = current.getCause();
            if (cause != null && !visited.contains(cause)) {
                queue.addLast(cause);
            }
        }
        return firstSqlException;
    }

    private static String sanitizeMessage(Throwable throwable) {
        if (throwable == null || !StringUtils.hasText(throwable.getMessage())) {
            return "none";
        }
        String sanitized = throwable.getMessage()
                .replaceAll("jdbc:[^\\s]+", "jdbc:[REDACTED]")
                .replaceAll("(?i)(password|passwd|pwd|secret|token|apikey|api_key)\\s*=\\s*[^\\s,;]+", "$1=[REDACTED]")
                .replaceAll("(?i)(user|username)\\s*=\\s*[^\\s,;]+", "$1=[REDACTED]")
                .replaceAll("[\\r\\n]+", " ")
                .trim();
        return sanitized.length() > 200 ? sanitized.substring(0, 200) + "..." : sanitized;
    }

    private static void requireConfigured(String value, String variableName) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(
                    "Required database configuration is missing: " + variableName + ". Application startup aborted.");
        }
    }
}
