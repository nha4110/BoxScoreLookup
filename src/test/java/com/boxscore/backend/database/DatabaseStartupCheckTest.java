package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    void temporaryConnectionFailureDoesNotExposeDriverDetails() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new SQLException("sensitive driver detail"));
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("verify datasource configuration and network access")
                .hasNoCause()
                .hasMessageNotContaining("sensitive driver detail");
    }

    @Test
    void runtimePoolFailureIsSanitized() throws SQLException {
        DataSourceProperties properties = configuredProperties();
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenThrow(new IllegalArgumentException("sensitive pool detail"));
        DatabaseStartupCheck check = new DatabaseStartupCheck(properties, dataSource);

        assertThatThrownBy(() -> check.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("connectivity check failed")
                .hasNoCause()
                .hasMessageNotContaining("sensitive pool detail");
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
