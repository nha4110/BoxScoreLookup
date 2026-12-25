package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized.Match;
import com.boxscore.backend.sync.fixture.FixtureImportService;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository;
import com.boxscore.backend.sync.fixture.FixturePersistenceService;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportRequest;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ImportScope;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.Outcome;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ResolvedFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class FixtureImportIntegrationTest {
    private static final String BASE_URL = "http://provider.test/v4";
    private static final String MATCH_PATH = BASE_URL + "/competitions/PL/matches?dateFrom=2025-08-01&dateTo=2026-05-31";

    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("fixture_import_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate jdbc;
    private FixtureImportService importer;
    private FixturePersistenceRepository repository;
    private FixturePersistenceService persistence;
    private UUID providerId;
    private UUID sportId;
    private UUID competitionId;
    private UUID seasonId;
    private UUID homeEntityId;
    private UUID awayEntityId;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                java.util.Objects.requireNonNull(POSTGRES.getUsername()), java.util.Objects.requireNonNull(POSTGRES.getPassword()));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP FUNCTION IF EXISTS fail_fixture_ref() CASCADE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pg_trigger WHERE tgname = 'fail_fixture_ref_before_insert' "
                + "AND NOT tgisinternal", Integer.class)).isZero();
        jdbc.execute("TRUNCATE ops.provider_request_log, integration.event_refs, events.event_participants, "
                + "events.sport_events, integration.entity_refs, catalog.teams, catalog.sport_entities, "
                + "integration.season_refs, integration.competition_refs, catalog.seasons, catalog.competitions, "
                + "catalog.sports, integration.providers CASCADE");
        providerId = jdbc.queryForObject("INSERT INTO integration.providers (name, code, base_url) "
                + "VALUES ('Football-Data.org', 'FOOTBALL_DATA_ORG', 'https://api.football-data.org/v4') RETURNING id", UUID.class);
        sportId = jdbc.queryForObject("INSERT INTO catalog.sports (name, slug) VALUES ('Football', 'football') RETURNING id", UUID.class);
        competitionId = jdbc.queryForObject("INSERT INTO catalog.competitions (sport_id, name, code) "
                + "VALUES (?, 'Premier League', 'PL') RETURNING id", UUID.class, sportId);
        seasonId = jdbc.queryForObject("INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                + "VALUES (?, ?, '2025/26', DATE '2025-08-01', DATE '2026-05-31', TRUE) RETURNING id",
                UUID.class, sportId, competitionId);
        jdbc.update("INSERT INTO integration.competition_refs (provider_id, competition_id, external_id, external_code) "
                + "VALUES (?, ?, '2021', 'PL')", providerId, competitionId);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, '777001')",
                providerId, seasonId);
        homeEntityId = createTeam("Arsenal", "57");
        awayEntityId = createTeam("Manchester City", "65");

        repository = new FixturePersistenceRepository(jdbc);
        var transactionManager = new DataSourceTransactionManager(dataSource);
        persistence = new FixturePersistenceService(repository, transactionManager);
        var limiter = new FootballDataRateLimiter(jdbc, transactionManager, 0L, Thread::sleep);
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl(BASE_URL).build(), "test-only-key", limiter);
        importer = new FixtureImportService(client, new FootballDataParser(testMapper()),
                repository, persistence);
    }

    @Test
    void dryRunUsesSharedLimiterAndDoesNotWriteFixtureData() {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 1, 100));

        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(summary.databaseTransactions()).isZero();
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
        assertThat(count("integration.event_refs")).isZero();
        assertThat(count("ops.provider_request_log")).isEqualTo(1);
    }

    @Test
    void actualImportPersistsCanonicalEventBothParticipantsAndProviderReference() {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(false, 1, 100));

        assertThat(summary.failures()).as("safe import diagnostics").isEmpty();
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(summary.databaseTransactions()).isEqualTo(1);
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT competition_id FROM events.sport_events", UUID.class)).isEqualTo(competitionId);
        assertThat(jdbc.queryForObject("SELECT season_id FROM events.sport_events", UUID.class)).isEqualTo(seasonId);
        assertThat(jdbc.queryForList("SELECT entity_id FROM events.event_participants ORDER BY participant_order", UUID.class))
                .containsExactly(homeEntityId, awayEntityId);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.event_refs", String.class)).isEqualTo("12345");
    }

    @Test
    void repeatDeliveryIsUnchangedAndLaterProviderValuesUpdateExistingRows() {
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("FINISHED", "2025-08-16T15:00:00Z", 2, 0, "2025-08-16T16:00:00Z"));
        var first = importer.execute(request(false, 1, 100));
        var repeated = importer.execute(request(false, 1, 100));
        assertThat(repeated.fixturesUnchanged()).isEqualTo(1);
        assertThat(first.fixturesInserted()).isEqualTo(1);
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);

        var updated = importer.execute(request(false, 1, 100));
        server.verify();
        assertThat(updated.fixturesUpdated()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM events.sport_events", String.class)).isEqualTo("FINISHED");
        assertThat(jdbc.queryForList("SELECT final_score FROM events.event_participants ORDER BY participant_order", Integer.class))
                .containsExactly(2, 0);
        assertThat(jdbc.queryForObject("SELECT is_winner FROM events.event_participants WHERE is_home", Boolean.class)).isTrue();
    }

    @Test
    void missingTeamReferenceIsReportedAndDoesNotCreatePartialFixture() {
        jdbc.update("DELETE FROM integration.entity_refs WHERE external_id = '57'");
        var summary = importBody(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"), true);

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(summary.failureCount()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
    }

    @Test
    void missingAwayTeamReferenceIsReportedWithoutCreatingAnEvent() {
        jdbc.update("DELETE FROM integration.entity_refs WHERE external_id = '65'");

        var summary = importBody(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"), false);

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
    }

    @Test
    void providerCompetitionOrSeasonMismatchIsSkipped() {
        String wrongCompetition = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z").replace("\"competition\":{\"id\":2021}", "\"competition\":{\"id\":2014}");
        String wrongSeason = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z").replace("\"season\":{\"id\":777001}", "\"season\":{\"id\":777002}");
        expectFixture(server, wrongCompetition);
        expectFixture(server, wrongSeason);
        var competitionSummary = importer.execute(request(true, 1, 100));
        assertThat(competitionSummary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();

        var seasonSummary = importer.execute(request(false, 1, 100));
        assertThat(seasonSummary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        server.verify();
    }

    @Test
    void changedCanonicalParticipantIsRejectedWithoutOverwritingExistingIdentity() {
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("FINISHED", "2025-08-16T15:00:00Z", 2, 0,
                "2025-08-16T16:00:00Z"));
        var inserted = importer.execute(request(false, 1, 100));
        assertThat(inserted.fixturesInserted()).isEqualTo(1);
        UUID alternate = createTeam("Chelsea", "61");
        jdbc.update("UPDATE events.event_participants SET entity_id = ? WHERE event_id = "
                + "(SELECT event_id FROM integration.event_refs WHERE external_id = '12345') AND is_home", alternate);

        var summary = importer.execute(request(false, 1, 100));

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT entity_id FROM events.event_participants WHERE is_home", UUID.class))
                .isEqualTo(alternate);
        assertThat(jdbc.queryForObject("SELECT status FROM events.sport_events", String.class)).isEqualTo("SCHEDULED");
        server.verify();
    }

    @Test
    void concurrentDuplicateDeliveryCreatesOneEventAndTwoParticipants() throws Exception {
        ImportScope scope = repository.resolveScope("PL", null, null, null);
        // Resolve through the same parser path used by the importer.
        var normalized = new FootballDataParser(testMapper())
                .parseCompetitionMatches(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                        "2025-08-01T10:00:00Z")).normalized();
        @SuppressWarnings("unchecked")
        List<Match> matches = (List<Match>) normalized;
        ResolvedFixture fixture = repository.resolveFixture(scope, matches.get(0));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> persistAfterBarrier(fixture, ready, start));
            var second = pool.submit(() -> persistAfterBarrier(fixture, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> outcomes = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(Outcome.INSERTED, Outcome.UNCHANGED);
        }
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);
    }

    @Test
    void fixtureMaximumIsEnforcedBeforeAnyPersistence() {
        String body = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z")
                .replace("\"matches\":[{", "\"matches\":[{\"id\":12346,\"utcDate\":\"2025-08-17T14:00:00Z\","
                        + "\"status\":\"SCHEDULED\",\"competition\":{\"id\":2021},\"season\":{\"id\":777001},"
                        + "\"homeTeam\":{\"id\":57,\"name\":\"Arsenal\"},\"awayTeam\":{\"id\":65,\"name\":\"Manchester City\"}},{");
        var summary = importBody(body, false, 1);

        assertThat(summary.fixturesSkipped()).isEqualTo(2);
        assertThat(summary.failureCount()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
    }

    @Test
    void retryIsBoundedAndEveryUpstreamAttemptUsesTheSharedLimiter() {
        MockRestServiceServer server = serverForCurrentClient();
        server.expect(requestTo(MATCH_PATH)).andExpect(method(java.util.Objects.requireNonNull(org.springframework.http.HttpMethod.GET)))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(2);
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(count("ops.provider_request_log")).isEqualTo(2);
        server.verify();
    }

    @Test
    void transientConnectionFailureGetsOnlyOneExplicitlyBudgetedRetry() {
        server.expect(requestTo(MATCH_PATH)).andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators.withException(
                        new java.io.IOException("simulated test connection reset")));
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(2);
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(count("ops.provider_request_log")).isEqualTo(2);
        server.verify();
    }

    @Test
    void applicationRateLimitStopsBeforeAnotherUpstreamAttempt() {
        jdbc.update("INSERT INTO ops.provider_request_log (provider_id, request_method, request_path, request_started_at) "
                + "SELECT ?, 'GET', '/test', clock_timestamp() FROM generate_series(1, 8)", providerId);
        MockRestServiceServer server = serverForCurrentClient();

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isZero();
        assertThat(summary.failureCount()).isEqualTo(1);
        server.verify();
    }

    @Test
    void provider429IsNotRetriedAndRetryInformationIsReportedSafely() {
        server.expect(requestTo(MATCH_PATH)).andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators.withStatus(
                        org.springframework.http.HttpStatus.TOO_MANY_REQUESTS)
                        .header("Retry-After", "17"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(1);
        assertThat(summary.failures()).containsExactly("Provider request failed: RATE_LIMIT; status=429; retry-after-seconds=17");
        assertThat(count("ops.provider_request_log")).isEqualTo(1);
        server.verify();
    }

    @Test
    void onlyExplicitApprovedCompetitionAndValidBoundsAreAccepted() {
        assertThatThrownBy(() -> importer.execute(new FixtureImportService.ImportRequest("INTERNATIONAL_FRIENDLIES",
                null, null, null, true, 1, 100))).isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
        assertThatThrownBy(() -> importer.execute(new FixtureImportService.ImportRequest("PL", null,
                LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 1), true, 1, 100)))
                .isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
        assertThatThrownBy(() -> importer.execute(new ImportRequest("PL", null, null, null, true, 9, 100)))
                .isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
    }

    private Outcome persistAfterBarrier(ResolvedFixture fixture, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test barrier timed out.");
        return persistence.persist(fixture).outcome();
    }

    private UUID createTeam(String name, String externalId) {
        UUID entityId = jdbc.queryForObject("INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name) "
                + "VALUES (?, 'TEAM', ?) RETURNING id", UUID.class, sportId, name);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id) VALUES (?, ?)", entityId, sportId);
        jdbc.update("INSERT INTO integration.entity_refs (provider_id, entity_id, external_id, external_name) "
                + "VALUES (?, ?, ?, ?)", providerId, entityId, externalId, name);
        return entityId;
    }

    private FixtureImportService.ImportSummary importBody(String body, boolean dryRun) {
        return importBody(body, dryRun, 100);
    }

    private FixtureImportService.ImportSummary importBody(String body, boolean dryRun, int maxFixtures) {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, body);
        var summary = importer.execute(request(dryRun, 1, maxFixtures));
        server.verify();
        return summary;
    }

    private void expectFixture(MockRestServiceServer server, String body) {
        server.expect(requestTo(MATCH_PATH)).andExpect(method(java.util.Objects.requireNonNull(org.springframework.http.HttpMethod.GET)))
                .andRespond(withSuccess(java.util.Objects.requireNonNull(body, "body"),
                        org.springframework.http.MediaType.APPLICATION_JSON));
    }

    private MockRestServiceServer serverForCurrentClient() {
        // The test server created in setUp is held by the RestClient builder's mock request factory.
        // MockRestServiceServer has no public accessor, so this helper is replaced by the shared field below.
        return server;
    }

    private MockRestServiceServer server;

    private FixtureImportService.ImportRequest request(boolean dryRun, int maxRequests, int maxFixtures) {
        return new ImportRequest("PL", null, null, null, dryRun, maxRequests, maxFixtures);
    }

    private int count(String qualifiedTable) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM " + qualifiedTable, Integer.class),
                "COUNT(*) must return a row.");
    }

    private static com.fasterxml.jackson.databind.ObjectMapper testMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
    }

    private static String fixtureJson(String status, String utcDate, Integer homeScore, Integer awayScore, String lastUpdated) {
        String home = homeScore == null ? "null" : homeScore.toString();
        String away = awayScore == null ? "null" : awayScore.toString();
        return "{\"matches\":[{\"id\":12345,\"utcDate\":\"" + utcDate + "\",\"status\":\"" + status
                + "\",\"stage\":\"REGULAR_SEASON\",\"matchday\":1,\"competition\":{\"id\":2021},"
                + "\"season\":{\"id\":777001},\"homeTeam\":{\"id\":57,\"name\":\"Arsenal\"},"
                + "\"awayTeam\":{\"id\":65,\"name\":\"Manchester City\"},\"score\":{\"fullTime\":{\"home\":"
                + home + ",\"away\":" + away + "}},\"lastUpdated\":\"" + lastUpdated + "\"}]}";
    }
}
