package com.boxscore.backend.sync.runtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import com.boxscore.backend.events.SupplementaryDataPersistenceService;
import com.boxscore.backend.provider.footballdata.FootballDataClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;

class ManualSupplementaryImportRunnerTest {

    @Test
    void rejectsUnsupportedMode() {
        var runner = new ManualSupplementaryImportRunner(
                mock(FootballDataClient.class),
                new ObjectMapper(),
                mock(JdbcTemplate.class),
                mock(SupplementaryDataPersistenceService.class),
                "invalid", "PL", "2026-12-01", "2026-12-31", "");

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported --ingestion.supplementary.mode");
    }

    @Test
    void rejectsVenuesModeWithoutTeamsFile() {
        var runner = new ManualSupplementaryImportRunner(
                mock(FootballDataClient.class),
                new ObjectMapper(),
                mock(JdbcTemplate.class),
                mock(SupplementaryDataPersistenceService.class),
                "venues", "PL", "2026-12-01", "2026-12-31", "");

        assertThatThrownBy(() -> runner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("teams-file");
    }

    @Test
    void executesVenuesModeWithoutProviderCalls(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("teams.json");
        Files.writeString(file, "{\"teams\":[{\"id\":57,\"venue\":\"Emirates Stadium\"}]}");

        FootballDataClient client = mock(FootballDataClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SupplementaryDataPersistenceService persistence = mock(SupplementaryDataPersistenceService.class);
        when(jdbc.queryForObject(
                "SELECT id FROM integration.providers WHERE code = ?",
                UUID.class,
                "FOOTBALL_DATA_ORG"))
                .thenReturn(UUID.randomUUID());

        var runner = new ManualSupplementaryImportRunner(
                client, new ObjectMapper(), jdbc, persistence,
                "venues", "PL", "2026-12-01", "2026-12-31", file.toString());

        runner.run(new DefaultApplicationArguments());
        verify(persistence).upsertTeamVenues(anyList());
    }
}
