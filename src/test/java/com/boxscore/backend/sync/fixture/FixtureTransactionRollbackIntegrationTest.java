package com.boxscore.backend.sync.fixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import com.boxscore.backend.provider.footballdata.FootballDataParser;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ImportScope;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ResolvedFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class FixtureTransactionRollbackIntegrationTest {
    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("fixture_rollback_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate jdbc;
    private FixturePersistenceService persistence;
    private FixturePersistenceRepository repository;
    private UUID providerId;
    private UUID sportId;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                java.util.Objects.requireNonNull(POSTGRES.getUsername()), java.util.Objects.requireNonNull(POSTGRES.getPassword()));
        jdbc = new JdbcTemplate(dataSource);
        providerId = jdbc.queryForObject("INSERT INTO integration.providers (name, code) "
                + "VALUES ('Football-Data.org', 'FOOTBALL_DATA_ORG') RETURNING id", UUID.class);
        sportId = jdbc.queryForObject("INSERT INTO catalog.sports (name, slug) "
                + "VALUES ('Football', 'football') RETURNING id", UUID.class);
        UUID competition = jdbc.queryForObject("INSERT INTO catalog.competitions (sport_id, name, code) "
                + "VALUES (?, 'Premier League', 'PL') RETURNING id", UUID.class, sportId);
        UUID season = jdbc.queryForObject("INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                + "VALUES (?, ?, '2025/26', DATE '2025-08-01', DATE '2026-05-31', TRUE) RETURNING id",
                UUID.class, sportId, competition);
        jdbc.update("INSERT INTO integration.competition_refs (provider_id, competition_id, external_id) VALUES (?, ?, '2021')",
                providerId, competition);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, '777001')",
                providerId, season);
        insertTeam("Arsenal", "57");
        insertTeam("Manchester City", "65");
        repository = new FixturePersistenceRepository(jdbc);
        persistence = new FixturePersistenceService(repository, new DataSourceTransactionManager(dataSource));
    }

    @Test
    void providerReferenceFailureRollsBackEventAndBothParticipants() {
        ImportScope scope = repository.resolveScope("PL", null, null, null);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
        var normalized = new FootballDataParser(mapper).parseCompetitionMatches("{\"matches\":[{"
                + "\"id\":12345,\"utcDate\":\"2025-08-16T14:00:00Z\",\"status\":\"SCHEDULED\","
                + "\"competition\":{\"id\":2021},\"season\":{\"id\":777001},"
                + "\"homeTeam\":{\"id\":57,\"name\":\"Arsenal\"},"
                + "\"awayTeam\":{\"id\":65,\"name\":\"Manchester City\"}}]}").normalized();
        @SuppressWarnings("unchecked")
        var match = ((java.util.List<com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized.Match>) normalized).get(0);
        ResolvedFixture fixture = repository.resolveFixture(scope, match);
        jdbc.execute("CREATE FUNCTION fail_fixture_ref() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN RAISE EXCEPTION 'test failure'; END $$");
        jdbc.execute("CREATE TRIGGER fail_fixture_ref_before_insert BEFORE INSERT ON integration.event_refs "
                + "FOR EACH ROW EXECUTE FUNCTION fail_fixture_ref()");
        try {
            assertThatThrownBy(() -> persistence.persist(fixture)).isInstanceOf(RuntimeException.class);
            assertThat(count("events.sport_events")).isZero();
            assertThat(count("events.event_participants")).isZero();
            assertThat(count("integration.event_refs")).isZero();
        } finally {
            jdbc.execute("DROP FUNCTION IF EXISTS fail_fixture_ref() CASCADE");
        }
    }

    private void insertTeam(String name, String externalId) {
        UUID entity = jdbc.queryForObject("INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name) "
                + "VALUES (?, 'TEAM', ?) RETURNING id", UUID.class, sportId, name);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id) VALUES (?, ?)", entity, sportId);
        jdbc.update("INSERT INTO integration.entity_refs (provider_id, entity_id, external_id) VALUES (?, ?, ?)",
                providerId, entity, externalId);
    }

    private int count(String table) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class),
                "COUNT(*) must return a row.");
    }
}
