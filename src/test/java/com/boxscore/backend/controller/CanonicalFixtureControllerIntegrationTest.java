package com.boxscore.backend.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.boxscore.backend.events.CanonicalFixtureReadRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "BACKEND_SECRET=test-only-backend-secret")
@AutoConfigureMockMvc
@ActiveProfiles("api")
class CanonicalFixtureControllerIntegrationTest {

    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("fixture_read_test")
            .withUsername("test_owner")
            .withPassword("test_owner_password");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Objects.requireNonNull(POSTGRES.getJdbcUrl()));
        registry.add("spring.datasource.username", () -> Objects.requireNonNull(POSTGRES.getUsername()));
        registry.add("spring.datasource.password", () -> Objects.requireNonNull(POSTGRES.getPassword()));
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CanonicalFixtureReadRepository fixtureRepository;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE events.event_participants, events.sport_events, integration.season_refs, "
                + "catalog.teams, catalog.sport_entities, catalog.seasons, catalog.competitions, "
                + "catalog.sports, integration.providers CASCADE");

        UUID providerId = jdbc.queryForObject(
                "INSERT INTO integration.providers (name, code) VALUES ('Football-Data.org', 'FOOTBALL_DATA_ORG') RETURNING id",
                UUID.class);
        UUID sportId = jdbc.queryForObject(
                "INSERT INTO catalog.sports (name, slug) VALUES ('Football', 'football') RETURNING id",
                UUID.class);
        UUID compId = jdbc.queryForObject(
                "INSERT INTO catalog.competitions (sport_id, name, code) VALUES (?, 'Premier League', 'PL') RETURNING id",
                UUID.class, sportId);
        UUID seasonId = jdbc.queryForObject(
                "INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                + "VALUES (?, ?, '2026/27', DATE '2026-08-21', DATE '2027-05-30', TRUE) RETURNING id",
                UUID.class, sportId, compId);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, '2502')",
                providerId, seasonId);

        UUID homeId = jdbc.queryForObject(
                "INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name, short_name) "
                + "VALUES (?, 'TEAM', 'Arsenal FC', 'Arsenal') RETURNING id",
                UUID.class, sportId);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id, entity_type, abbreviation) VALUES (?, ?, 'TEAM', 'ARS')",
                homeId, sportId);

        UUID awayId = jdbc.queryForObject(
                "INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name, short_name) "
                + "VALUES (?, 'TEAM', 'Chelsea FC', 'Chelsea') RETURNING id",
                UUID.class, sportId);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id, entity_type, abbreviation) VALUES (?, ?, 'TEAM', 'CHE')",
                awayId, sportId);

        UUID eventId = jdbc.queryForObject(
                "INSERT INTO events.sport_events (sport_id, competition_id, season_id, scheduled_at, status, matchday) "
                + "VALUES (?, ?, ?, TIMESTAMPTZ '2026-08-22T14:00:00Z', 'SCHEDULED', 1) RETURNING id",
                UUID.class, sportId, compId, seasonId);
        jdbc.update("INSERT INTO events.event_participants (event_id, sport_id, entity_id, entity_type, participant_order, is_home) "
                + "VALUES (?, ?, ?, 'TEAM', 0, TRUE)", eventId, sportId, homeId);
        jdbc.update("INSERT INTO events.event_participants (event_id, sport_id, entity_id, entity_type, participant_order, is_home) "
                + "VALUES (?, ?, ?, 'TEAM', 1, FALSE)", eventId, sportId, awayId);
    }

    @Test
    void returnsCanonicalFixturesForPlSeason() throws Exception {
        mockMvc.perform(get("/api/v1/fixtures")
                        .header("X-Backend-Secret", "test-only-backend-secret")
                        .param("competition", "PL")
                        .param("season", "2502"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.competition").value("PL"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.fixtures[0].status").value("SCHEDULED"))
                .andExpect(jsonPath("$.fixtures[0].homeTeam.name").value("Arsenal FC"))
                .andExpect(jsonPath("$.fixtures[0].homeTeam.abbreviation").value("ARS"))
                .andExpect(jsonPath("$.fixtures[0].awayTeam.name").value("Chelsea FC"))
                .andExpect(jsonPath("$.fixtures[0].awayTeam.abbreviation").value("CHE"));
    }

    @Test
    void fixtureViewPreservesProviderIndependenceScoresAndOptionalVenueData() {
        UUID eventId = jdbc.queryForObject("SELECT id FROM events.sport_events", UUID.class);
        UUID homeId = jdbc.queryForObject("SELECT entity_id FROM events.event_participants WHERE event_id = ? AND is_home", UUID.class, eventId);
        UUID awayId = jdbc.queryForObject("SELECT entity_id FROM events.event_participants WHERE event_id = ? AND is_home = FALSE", UUID.class, eventId);
        UUID homeParticipantId = jdbc.queryForObject("SELECT id FROM events.event_participants WHERE event_id = ? AND is_home", UUID.class, eventId);
        jdbc.update("UPDATE catalog.teams SET venue_id = NULL WHERE entity_id = ?", homeId);
        jdbc.update("INSERT INTO integration.providers (name, code) VALUES ('Second provider', 'SECOND')");
        UUID secondProvider = jdbc.queryForObject("SELECT id FROM integration.providers WHERE code = 'SECOND'", UUID.class);
        UUID originalProvider = jdbc.queryForObject("SELECT provider_id FROM integration.season_refs WHERE external_id = '2502'", UUID.class);
        UUID seasonId = jdbc.queryForObject("SELECT season_id FROM integration.season_refs WHERE external_id = '2502'", UUID.class);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, 'alt-2502')", secondProvider, seasonId);
        jdbc.update("INSERT INTO integration.event_refs (provider_id, event_id, external_id) VALUES (?, ?, 'event-a')", originalProvider, eventId);
        jdbc.update("INSERT INTO integration.event_refs (provider_id, event_id, external_id) VALUES (?, ?, 'event-b')", secondProvider, eventId);
        jdbc.update("UPDATE events.event_participants SET final_score = 2 WHERE id = ?", homeParticipantId);

        Integer matches = jdbc.queryForObject("SELECT count(*) FROM events.v_fixtures WHERE fixture_id = ? "
                + "AND home_team_id = ? AND away_team_id = ? AND home_score = 2 "
                + "AND away_score IS NULL AND home_venue_name IS NULL", Integer.class, eventId, homeId, awayId);
        assertThat(matches).isEqualTo(1);

        UUID venueId = jdbc.queryForObject(
                "INSERT INTO catalog.venues (name) VALUES ('Stamford Bridge') RETURNING id", UUID.class);
        jdbc.update("UPDATE catalog.teams SET venue_id = ? WHERE entity_id = ?", venueId, awayId);
        String awayVenue = jdbc.queryForObject("SELECT away_venue_name FROM events.v_fixtures WHERE fixture_id = ?",
                String.class, eventId);
        assertThat(awayVenue).isEqualTo("Stamford Bridge");

        UUID orphanFixture = jdbc.queryForObject(
                "INSERT INTO events.sport_events (sport_id, competition_id, season_id, status) "
                + "SELECT sport_id, competition_id, id, 'SCHEDULED' FROM catalog.seasons WHERE id = ? RETURNING id",
                UUID.class, seasonId);
        Integer orphanRows = jdbc.queryForObject(
                "SELECT count(*) FROM events.v_fixtures WHERE fixture_id = ? AND home_team_id IS NULL AND away_team_id IS NULL",
                Integer.class, orphanFixture);
        assertThat(orphanRows).isEqualTo(1);
    }

    @Test
    void repositoryFiltersByCanonicalAndProviderSeasonIdsWithoutDuplicates() {
        UUID seasonId = jdbc.queryForObject("SELECT id FROM catalog.seasons WHERE name = '2026/27'", UUID.class);
        UUID secondProvider = jdbc.queryForObject(
                "INSERT INTO integration.providers (name, code) VALUES ('Second provider', 'SECOND') RETURNING id",
                UUID.class);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, 'alt-2502')",
                secondProvider, seasonId);

        assertThat(fixtureRepository.findFixtures("PL", "2502")).hasSize(1);
        assertThat(fixtureRepository.findFixtures("PL", "alt-2502")).hasSize(1);
        assertThat(fixtureRepository.findFixtures("PL", "2026/27")).hasSize(1);
    }

    @Test
    void fixtureIndexesAndReferenceUniquenessArePresent() {
        String combinedIndex = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = 'events' "
                + "AND indexname = 'idx_events_competition_season_date'", String.class);
        String teamIndex = jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = 'events' "
                + "AND indexname = 'idx_event_participants_team_event'", String.class);
        assertThat(combinedIndex).contains("(competition_id, season_id, scheduled_at, id)");
        assertThat(teamIndex).contains("WHERE (entity_type = 'TEAM'::text)");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname = 'idx_event_period_scores_event'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_index i "
                + "JOIN pg_class t ON t.oid = i.indrelid JOIN pg_namespace n ON n.oid = t.relnamespace "
                + "WHERE n.nspname = 'events' AND t.relname = 'event_period_scores' AND i.indisunique "
                + "AND pg_get_indexdef(i.indexrelid) LIKE '%(participant_id, period_number, period_type)%'",
                Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conname IN "
                + "('event_refs_provider_id_external_id_key', 'event_refs_provider_id_event_id_key', "
                + "'season_refs_provider_id_external_id_key', 'season_refs_provider_id_season_id_key')", Integer.class))
                .isEqualTo(4);
    }

    @Test
    void returnsEmptyListForValidCompetitionWithNoFixtures() throws Exception {
        mockMvc.perform(get("/api/v1/fixtures")
                        .header("X-Backend-Secret", "test-only-backend-secret")
                        .param("competition", "SA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.fixtures").isEmpty());
    }

    @Test
    void rejectsMissingOrInvalidBackendSecret() throws Exception {
        mockMvc.perform(get("/api/v1/fixtures").param("competition", "PL"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/v1/fixtures")
                        .header("X-Backend-Secret", "wrong-secret")
                        .param("competition", "PL"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsUnsupportedCompetition() throws Exception {
        mockMvc.perform(get("/api/v1/fixtures")
                        .header("X-Backend-Secret", "test-only-backend-secret")
                        .param("competition", "INVALID"))
                .andExpect(status().isBadRequest());
    }
}
