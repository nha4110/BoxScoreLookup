package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;

class DatabaseStartupCheckTest {

    @Test
    void missingUrlFailsBeforeOpeningAConnection() throws SQLException {
        assertMissingConfiguration(new DataSourceProperties(), "SPRING_DATASOURCE_URL");
    }

    @Test
    void missingUsernameFailsBeforeOpeningAConnection() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        properties.setUsername(null);

        assertMissingConfiguration(properties, "SPRING_DATASOURCE_USERNAME");
    }

    @Test
    void missingPasswordFailsBeforeOpeningAConnection() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        properties.setPassword(null);

        assertMissingConfiguration(properties, "SPRING_DATASOURCE_PASSWORD");
    }

    @Test
    void temporaryConnectionFailurePreservesCauseWithoutExposingDriverDetailsInTopLevelMessage() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        SQLException rootFailure = new SQLException("sensitive driver detail", "08001", 1234);
        when(dataSource.getConnection()).thenThrow(rootFailure);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verify datasource configuration and network access")
                .hasCause(rootFailure)
                .hasMessageNotContaining("sensitive driver detail");
    }

    @Test
    void runtimePoolFailurePreservesCauseWithoutExposingPoolDetailsInTopLevelMessage() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        IllegalArgumentException rootFailure = new IllegalArgumentException("sensitive pool detail");
        when(dataSource.getConnection()).thenThrow(rootFailure);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connectivity check failed")
                .hasCause(rootFailure)
                .hasMessageNotContaining("sensitive pool detail");
    }

    @Test
    void runtimeExceptionWrappingSqlExceptionPreservesCauseAndExtractsDiagnostics() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        SQLException sqlCause = new SQLException("sensitive cause", "28P01", 7);
        RuntimeException wrapper = new RuntimeException("sensitive wrapper", sqlCause);
        when(dataSource.getConnection()).thenThrow(wrapper);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verify datasource configuration and network access")
                .hasCause(wrapper)
                .hasMessageNotContaining("sensitive wrapper")
                .hasMessageNotContaining("sensitive cause");
        assertSame(sqlCause, DatabaseStartupCheck.findSqlException(wrapper));
    }

    @Test
    void nestedSqlExceptionViaNextExceptionPreservesCauseAndExtractsDiagnostics() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        SQLException outer = new SQLException("sensitive outer", null, 0);
        SQLException inner = new SQLException("sensitive inner", "08006", 42);
        outer.setNextException(inner);
        when(dataSource.getConnection()).thenThrow(outer);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verify datasource configuration and network access")
                .hasCause(outer)
                .hasMessageNotContaining("sensitive outer")
                .hasMessageNotContaining("sensitive inner");
        assertSame(inner, DatabaseStartupCheck.findSqlException(outer));
    }

    @Test
    void cyclicExceptionChainWithoutSqlStateTerminatesSafely() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);

        assertNull(DatabaseStartupCheck.findSqlException(first));
    }

    @Test
    void successfulConnectionIsClosed() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(5)).thenReturn(true);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        check.run(null);

        verify(connection).close();
    }

    @Test
    void invalidConnectionFailsAndIsClosed() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(5)).thenReturn(false);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connectivity check failed");
        verify(connection).close();
    }

    private static void assertMissingConfiguration(DataSourceProperties properties, String expectedVariable)
            throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedVariable);
        verify(dataSource, never()).getConnection();
    }

    private static DataSourceProperties configuredProperties() {
        DataSourceProperties properties = new DataSourceProperties();
        properties.setUrl("jdbc:postgresql://localhost:5432/test");
        properties.setUsername("test-role");
        properties.setPassword("test-password");
        return properties;
    }
}
