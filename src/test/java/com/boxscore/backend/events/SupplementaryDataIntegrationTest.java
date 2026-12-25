package com.boxscore.backend.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.boxscore.backend.events.SupplementaryDataPersistenceService.PeriodScoreInput;
import com.boxscore.backend.events.SupplementaryDataPersistenceService.StandingEntryInput;
import com.boxscore.backend.events.SupplementaryDataPersistenceService.VenueInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.main.web-application-type=none",
        "BACKEND_SECRET=test-only-backend-secret"
})
class SupplementaryDataIntegrationTest {

    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("supplementary_test")
            .withUsername("test_owner")
            .withPassword("test_owner_password");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Objects.requireNonNull(POSTGRES.getJdbcUrl()));
        registry.add("spring.datasource.username", () -> Objects.requireNonNull(POSTGRES.getUsername()));
        registry.add("spring.datasource.password", () -> Objects.requireNonNull(POSTGRES.getPassword()));
    }

    @Autowired
    private SupplementaryDataPersistenceService service;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID providerId;
    private UUID sportId;
    private UUID compId;
    private UUID seasonId;
    private UUID teamId;
    private UUID eventId;
    private UUID participantId;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE events.standing_entries, events.standings_snapshots, events.event_period_scores, "
                + "events.event_participants, events.sport_events, integration.entity_refs, catalog.teams, "
                + "catalog.venues, catalog.sport_entities, catalog.seasons, catalog.competitions, "
                + "catalog.sports, integration.providers CASCADE");

        providerId = jdbc.queryForObject(
                "INSERT INTO integration.providers (name, code) VALUES ('Football-Data.org', 'FOOTBALL_DATA_ORG') RETURNING id",
                UUID.class);
        sportId = jdbc.queryForObject(
                "INSERT INTO catalog.sports (name, slug) VALUES ('Football', 'football') RETURNING id",
                UUID.class);
        compId = jdbc.queryForObject(
                "INSERT INTO catalog.competitions (sport_id, name, code) VALUES (?, 'Premier League', 'PL') RETURNING id",
                UUID.class, sportId);
        seasonId = jdbc.queryForObject(
                "INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                + "VALUES (?, ?, '2026/27', DATE '2026-08-21', DATE '2027-05-30', TRUE) RETURNING id",
                UUID.class, sportId, compId);
        teamId = jdbc.queryForObject(
                "INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name) VALUES (?, 'TEAM', 'Arsenal FC') RETURNING id",
                UUID.class, sportId);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id, entity_type, abbreviation) VALUES (?, ?, 'TEAM', 'ARS')",
                teamId, sportId);
        jdbc.update("INSERT INTO integration.entity_refs (provider_id, entity_id, external_id) VALUES (?, ?, '57')",
                providerId, teamId);
        eventId = jdbc.queryForObject(
                "INSERT INTO events.sport_events (sport_id, competition_id, season_id, scheduled_at, status) "
                + "VALUES (?, ?, ?, TIMESTAMPTZ '2026-12-05T15:00:00Z', 'FINISHED') RETURNING id",
                UUID.class, sportId, compId, seasonId);
        participantId = jdbc.queryForObject(
                "INSERT INTO events.event_participants (event_id, sport_id, entity_id, entity_type, participant_order, is_home) "
                + "VALUES (?, ?, ?, 'TEAM', 0, TRUE) RETURNING id",
                UUID.class, eventId, sportId, teamId);
    }

    @Test
    void upsertsHalfTimeScoresIdempotentlyAndSkipsNulls() {
        int first = service.upsertHalfTimeScores(List.of(
                new PeriodScoreInput(eventId, sportId, participantId, new BigDecimal("1"), true),
                new PeriodScoreInput(eventId, sportId, participantId, null, false)));
        int second = service.upsertHalfTimeScores(List.of(
                new PeriodScoreInput(eventId, sportId, participantId, new BigDecimal("2"), true)));

        assertThat(first).isEqualTo(1);
        assertThat(second).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events.event_period_scores", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT score FROM events.event_period_scores", BigDecimal.class))
                .isEqualByComparingTo("2");
    }

    @Test
    void upsertsVenuesWithoutDuplicates() {
        int linked = service.upsertTeamVenues(List.of(
                new VenueInput(teamId, "Emirates Stadium", null),
                new VenueInput(teamId, "Emirates Stadium", null)));

        assertThat(linked).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.venues", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT venue_id FROM catalog.teams WHERE entity_id = ?", UUID.class, teamId))
                .isNotNull();
    }

    @Test
    void recordsStandingsSnapshotAndEntries() {
        UUID snapshotId = service.recordStandingsSnapshot(
                sportId, compId, seasonId, providerId, OffsetDateTime.now(),
                "REGULAR_SEASON", "TOTAL",
                List.of(new StandingEntryInput("57", 1, 17, 12, 3, 2, new BigDecimal("39"), 35, 14, 21)));

        assertThat(snapshotId).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events.standings_snapshots", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events.standing_entries", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM events.standing_metrics", Integer.class)).isEqualTo(3);
    }
}
