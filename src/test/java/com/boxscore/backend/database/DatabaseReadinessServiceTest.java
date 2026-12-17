package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

class DatabaseReadinessServiceTest {

    @Test
    void reportsSuccessfulDatabaseConnectivity() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class)).thenReturn(1);

        assertThat(new DatabaseReadinessService(jdbcTemplate).isDatabaseConnectionReady()).isTrue();
    }

    @Test
    void reportsDatabaseUnavailableWithoutExposingDriverDetails() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject("SELECT 1", Integer.class))
                .thenThrow(new DataAccessResourceFailureException("sensitive database detail"));

        assertThat(new DatabaseReadinessService(jdbcTemplate).isDatabaseConnectionReady()).isFalse();
    }
}
