package com.boxscore.backend.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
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
class CatalogBootstrapIntegrationTest {
    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("catalog_test").withUsername("test_owner").withPassword("test_owner_password");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()));
        registry.add("spring.datasource.username", () -> java.util.Objects.requireNonNull(POSTGRES.getUsername()));
        registry.add("spring.datasource.password", () -> java.util.Objects.requireNonNull(POSTGRES.getPassword()));
    }

    @Autowired CatalogBootstrap bootstrap;
    @Autowired CatalogBootstrapRepository repository;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearCatalog() {
        jdbc.update("DELETE FROM ops.provider_request_log");
        jdbc.update("DELETE FROM integration.season_refs");
        jdbc.update("DELETE FROM integration.competition_refs");
        jdbc.update("DELETE FROM catalog.seasons");
        jdbc.update("DELETE FROM catalog.competitions");
        jdbc.update("DELETE FROM catalog.sports");
        jdbc.update("DELETE FROM integration.providers");
    }

    @Test
    void bootstrapsOnlySuppliedApprovedCatalogAndIsIdempotent() {
        var input = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "777001",
                LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{\"currentSeason\":true}");
        var first = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input));
        var second = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input));

        assertThat(second.providerId()).isEqualTo(first.providerId());
        assertThat(second.sportId()).isEqualTo(first.sportId());
        assertThat(second.competitions()).containsExactlyElementsOf(first.competitions());
        assertThat(count("integration.providers")).isEqualTo(1);
        assertThat(count("catalog.sports")).isEqualTo(1);
        assertThat(count("catalog.competitions")).isEqualTo(1);
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(count("integration.competition_refs")).isEqualTo(1);
        assertThat(count("integration.season_refs")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.competition_refs", String.class)).isEqualTo("2021");
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("777001");
        assertThat(repository.resolveCompetition(first.providerId(), "2021"))
                .isEqualTo(first.competitions().get(0).competitionId());
        assertThat(repository.resolveSeason(first.providerId(), "777001"))
                .isEqualTo(first.competitions().get(0).seasonId());
        assertThatThrownBy(() -> repository.resolveCompetition(first.providerId(), "unknown"))
                .isInstanceOf(CatalogBootstrapRepository.UnknownProviderIdentityException.class);
        assertThatThrownBy(() -> repository.resolveSeason(first.providerId(), "unknown"))
                .isInstanceOf(CatalogBootstrapRepository.UnknownProviderIdentityException.class);
    }

    @Test
    void storesAllFiveVerifiedProviderSeasonIdsDatesAndGeneratedDisplayLabels() {
        var verified = List.of(
                input("PL", "2021", "Premier League", "2502", LocalDate.of(2026, 8, 21), LocalDate.of(2027, 5, 30)),
                input("PD", "2014", "Primera Division", "2518", LocalDate.of(2026, 8, 16), LocalDate.of(2027, 5, 30)),
                input("BL1", "2002", "Bundesliga", "2522", LocalDate.of(2026, 8, 28), LocalDate.of(2027, 5, 22)),
                input("SA", "2019", "Serie A", "2494", LocalDate.of(2026, 8, 23), LocalDate.of(2027, 5, 30)),
                input("FL1", "2015", "Ligue 1", "2497", LocalDate.of(2026, 8, 22), LocalDate.of(2027, 5, 29)));

        var first = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, verified);
        var second = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, verified);

        assertThat(first.competitions()).extracting(result -> result.externalId())
                .containsExactly("2002", "2015", "2014", "2021", "2019");
        assertThat(first.competitions()).extracting(result -> result.seasonExternalId())
                .containsExactly("2522", "2497", "2518", "2502", "2494");
        assertThat(second.competitions()).containsExactlyElementsOf(first.competitions());
        assertThat(jdbc.queryForList("SELECT name FROM catalog.seasons ORDER BY competition_id", String.class))
                .containsExactly("2026/27", "2026/27", "2026/27", "2026/27", "2026/27");
        assertThat(jdbc.queryForList("SELECT external_id FROM integration.season_refs ORDER BY external_id", String.class))
                .containsExactly("2494", "2497", "2502", "2518", "2522");
        assertThat(jdbc.queryForList("SELECT c.code || ':' || sr.external_id || ':' || s.start_date::text || ':' "
                + "|| s.end_date::text FROM catalog.seasons s JOIN catalog.competitions c "
                + "ON c.id = s.competition_id JOIN integration.season_refs sr ON sr.season_id = s.id ORDER BY c.code",
                String.class)).containsExactly(
                        "BL1:2522:2026-08-28:2027-05-22",
                        "FL1:2497:2026-08-22:2027-05-29",
                        "PD:2518:2026-08-16:2027-05-30",
                        "PL:2502:2026-08-21:2027-05-30",
                        "SA:2494:2026-08-23:2027-05-30");
        assertThat(count("catalog.seasons")).isEqualTo(5);
        assertThat(count("integration.season_refs")).isEqualTo(5);
    }

    @Test
    void rejectsConflictingDatesForAnExistingGeneratedSeasonLabel() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "2502",
                LocalDate.of(2026, 8, 21), LocalDate.of(2027, 5, 30))));
        var changedDates = input("PL", "2021", "Premier League", "2502",
                LocalDate.of(2026, 8, 22), LocalDate.of(2027, 5, 30));

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(changedDates)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT start_date::text FROM catalog.seasons", String.class))
                .isEqualTo("2026-08-21");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog.seasons WHERE is_current", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("2502");
    }

    @Test
    void populatesMissingNullableSeasonDatesForMatchingIdentity() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "2502",
                LocalDate.of(2026, 8, 21), LocalDate.of(2027, 5, 30))));
        jdbc.update("UPDATE catalog.seasons SET start_date = NULL, end_date = NULL");

        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "2502",
                LocalDate.of(2026, 8, 21), LocalDate.of(2027, 5, 30))));

        assertThat(jdbc.queryForObject("SELECT start_date::text FROM catalog.seasons", String.class))
                .isEqualTo("2026-08-21");
        assertThat(jdbc.queryForObject("SELECT end_date::text FROM catalog.seasons", String.class))
                .isEqualTo("2027-05-30");
        assertThat(jdbc.queryForObject("SELECT name FROM catalog.seasons", String.class)).isEqualTo("2026/27");
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("2502");
    }

    @Test
    void refusesProviderExternalIdReassignmentWithoutOverwritingReference() {
        var first = input("PL", "2021", "Premier League", "777001");
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(first));
        var conflict = input("PL", "2021", "Premier League", "777002");

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(conflict)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("777001");
        assertThat(count("integration.season_refs")).isEqualTo(1);
    }

    @Test
    void refusesReusedSeasonExternalIdBeforeCreatingAnotherCanonicalSeason() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "777001")));
        var nextSeason = input("PL", "2021", "Premier League", "777001",
                LocalDate.of(2027, 8, 1), LocalDate.of(2028, 5, 31));
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(nextSeason)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(count("integration.season_refs")).isEqualTo(1);
    }

    @Test
    void rejectsUnknownCompetitionBeforeWritingAnything() {
        var unknown = input("INTL", "9999", "International Friendlies", "777001");
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(unknown)))
                .isInstanceOf(CatalogBootstrap.UnsupportedProviderIdentifierException.class);
        assertThat(count("integration.providers")).isZero();
        assertThat(count("catalog.sports")).isZero();
    }

    @Test
    void reusesMatchingProviderAndPopulatesMissingNullableMetadata() {
        jdbc.update("INSERT INTO integration.providers (name, code, base_url, description, is_active) "
                + "VALUES (?, ?, NULL, NULL, FALSE)", CatalogBootstrap.PROVIDER_NAME, CatalogBootstrap.PROVIDER_CODE);

        var result = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "777001")));

        assertThat(result.providerId()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT base_url FROM integration.providers WHERE code = ?", String.class,
                CatalogBootstrap.PROVIDER_CODE)).isEqualTo(CatalogBootstrap.PROVIDER_BASE_URL);
        assertThat(jdbc.queryForObject("SELECT description FROM integration.providers WHERE code = ?", String.class,
                CatalogBootstrap.PROVIDER_CODE)).isEqualTo("Approved Football-Data.org v4 provider identity.");
        assertThat(jdbc.queryForObject("SELECT is_active FROM integration.providers WHERE code = ?", Boolean.class,
                CatalogBootstrap.PROVIDER_CODE)).isTrue();
        assertThat(count("integration.providers")).isEqualTo(1);
    }

    @Test
    void rejectsProviderNameCodeAndBaseUrlConflictsWithoutMutation() {
        jdbc.update("INSERT INTO integration.providers (name, code, base_url) VALUES (?, ?, ?)",
                "Different provider", CatalogBootstrap.PROVIDER_CODE, CatalogBootstrap.PROVIDER_BASE_URL);
        assertProviderConflict();
        assertThat(jdbc.queryForObject("SELECT name FROM integration.providers", String.class))
                .isEqualTo("Different provider");

        clearCatalog();
        jdbc.update("INSERT INTO integration.providers (name, code, base_url) VALUES (?, ?, ?)",
                CatalogBootstrap.PROVIDER_NAME, "OTHER_PROVIDER", CatalogBootstrap.PROVIDER_BASE_URL);
        assertProviderConflict();
        assertThat(jdbc.queryForObject("SELECT code FROM integration.providers", String.class)).isEqualTo("OTHER_PROVIDER");

        clearCatalog();
        jdbc.update("INSERT INTO integration.providers (name, code, base_url) VALUES (?, ?, ?)",
                CatalogBootstrap.PROVIDER_NAME, CatalogBootstrap.PROVIDER_CODE, "https://wrong.example/v4");
        assertProviderConflict();
        assertThat(jdbc.queryForObject("SELECT base_url FROM integration.providers", String.class))
                .isEqualTo("https://wrong.example/v4");
        assertThat(count("catalog.sports")).isZero();
    }

    @Test
    void rejectsConflictingExistingCompetitionMetadataWithoutOverwritingIt() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "fixture-season")));
        jdbc.update("UPDATE catalog.competitions SET country_name = 'Wales', country_code = 'GB', is_active = FALSE "
                + "WHERE code = 'PL'");

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season"))))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT country_name FROM catalog.competitions WHERE code = 'PL'", String.class))
                .isEqualTo("Wales");
        assertThat(jdbc.queryForObject("SELECT country_code FROM catalog.competitions WHERE code = 'PL'", String.class))
                .isEqualTo("GB");
        assertThat(jdbc.queryForObject("SELECT is_active FROM catalog.competitions WHERE code = 'PL'", Boolean.class))
                .isFalse();
    }

    @Test
    void populatesMissingNullableCompetitionMetadataWithoutChangingIdentity() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "fixture-season")));
        jdbc.update("UPDATE catalog.competitions SET short_name = NULL, country_name = NULL, country_code = NULL "
                + "WHERE code = 'PL'");

        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input("PL", "2021", "Premier League", "fixture-season")));

        assertThat(jdbc.queryForObject("SELECT short_name FROM catalog.competitions WHERE code = 'PL'", String.class))
                .isEqualTo("Premier League");
        assertThat(jdbc.queryForObject("SELECT country_name FROM catalog.competitions WHERE code = 'PL'", String.class))
                .isEqualTo("England");
        assertThat(jdbc.queryForObject("SELECT country_code FROM catalog.competitions WHERE code = 'PL'", String.class))
                .isEqualTo("GB");
    }

    @Test
    void enforcesRequiredAndOrderedSeasonDatesBeforeWriting() {
        var missingDate = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "777001",
                null, LocalDate.of(2026, 5, 31), "{}");
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(missingDate)))
                .isInstanceOf(IllegalArgumentException.class);
        var missingEndDate = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "777001",
                LocalDate.of(2025, 8, 1), null, "{}");
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(missingEndDate)))
                .isInstanceOf(IllegalArgumentException.class);
        var reversed = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "777001",
                LocalDate.of(2026, 5, 31), LocalDate.of(2025, 8, 1), "{}");
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(reversed)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(count("integration.providers")).isZero();
        assertThat(count("catalog.seasons")).isZero();
    }

    @Test
    void replacesCurrentSeasonAndLeavesExactlyOneCurrentSeason() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season-1", LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31))));
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season-2", LocalDate.of(2026, 8, 1), LocalDate.of(2027, 5, 31))));

        assertThat(jdbc.queryForList("SELECT name FROM catalog.seasons WHERE is_current", String.class))
                .containsExactly("2026/27");
        assertThat(jdbc.queryForList("SELECT name FROM catalog.seasons WHERE NOT is_current", String.class))
                .containsExactly("2025/26");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog.seasons WHERE competition_id = "
                + "(SELECT id FROM catalog.competitions WHERE code = 'PL') AND is_current", Integer.class)).isEqualTo(1);
    }

    @Test
    void failedTransitionRollsBackAndPreservesPriorCurrentSeason() {
        bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season-1", LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31))));
        var invalidJson = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "fixture-season-2",
                LocalDate.of(2026, 8, 1), LocalDate.of(2027, 5, 31), "not-json");

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(invalidJson)))
                .isInstanceOf(RuntimeException.class);

        assertThat(jdbc.queryForList("SELECT name FROM catalog.seasons WHERE is_current", String.class))
                .containsExactly("2025/26");
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class))
                .isEqualTo("fixture-season-1");
    }

    @Test
    void concurrentIdenticalRequestsConvergeWithoutDuplicates() throws Exception {
        var input = input("PL", "2021", "Premier League", "fixture-season");
        var results = runTogether(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input)),
                () -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(input)));

        assertThat(results.firstFailure()).isNull();
        assertThat(results.secondFailure()).isNull();
        assertThat(results.firstResult().providerId()).isEqualTo(results.secondResult().providerId());
        assertThat(results.firstResult().competitions()).containsExactlyElementsOf(results.secondResult().competitions());
        assertThat(count("integration.providers")).isEqualTo(1);
        assertThat(count("catalog.competitions")).isEqualTo(1);
        assertThat(count("catalog.seasons")).isEqualTo(1);
    }

    @Test
    void concurrentConflictingSeasonReferencesFailWithoutCorruption() throws Exception {
        var left = input("PL", "2021", "Premier League", "fixture-season-shared");
        var right = input("PL", "2021", "Premier League", "fixture-season-shared",
                LocalDate.of(2027, 8, 1), LocalDate.of(2028, 5, 31));
        var results = runTogether(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(left)),
                () -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(right)));

        assertThat((results.firstFailure() == null) ^ (results.secondFailure() == null)).isTrue();
        assertThat(count("catalog.competitions")).isEqualTo(1);
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(count("integration.season_refs")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM catalog.seasons WHERE is_current", Integer.class)).isEqualTo(1);
    }

    @Test
    void conflictingCompetitionReferenceIsRejectedWithoutOverwriting() {
        var first = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season")));
        jdbc.update("UPDATE integration.competition_refs SET external_id = 'fixture-conflict' WHERE provider_id = ?",
                first.providerId());

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season"))))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.competition_refs", String.class))
                .isEqualTo("fixture-conflict");
    }

    @Test
    void conflictingCompetitionExternalCodeIsRejectedWithoutOverwriting() {
        var first = bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season")));
        jdbc.update("UPDATE integration.competition_refs SET external_code = 'PD' WHERE provider_id = ?",
                first.providerId());

        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season"))))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT external_code FROM integration.competition_refs", String.class))
                .isEqualTo("PD");
    }

    @Test
    void rejectsApprovedCodePairedWithWrongProviderIdBeforeAnyRows() {
        var wrong = input("SA", "2014", "Serie A", "fixture-season");
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE, List.of(wrong)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(count("integration.providers")).isZero();
        assertThat(count("catalog.competitions")).isZero();
    }

    private void assertProviderConflict() {
        assertThatThrownBy(() -> bootstrap.bootstrap(CatalogBootstrap.PROVIDER_CODE,
                List.of(input("PL", "2021", "Premier League", "fixture-season"))))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
    }

    private ConcurrentResults runTogether(java.util.concurrent.Callable<CatalogBootstrap.BootstrapResult> first,
            java.util.concurrent.Callable<CatalogBootstrap.BootstrapResult> second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> invokeTogether(first, ready, start));
            var b = executor.submit(() -> invokeTogether(second, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            return new ConcurrentResults(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
        }
    }

    private ConcurrentOutcome invokeTogether(java.util.concurrent.Callable<CatalogBootstrap.BootstrapResult> call,
            CountDownLatch ready, CountDownLatch start) {
        ready.countDown();
        try {
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent test start timed out.");
            return new ConcurrentOutcome(call.call(), null);
        } catch (Throwable failure) {
            return new ConcurrentOutcome(null, failure);
        }
    }

    private record ConcurrentOutcome(CatalogBootstrap.BootstrapResult result, Throwable failure) { }
    private record ConcurrentResults(ConcurrentOutcome first, ConcurrentOutcome second) {
        CatalogBootstrap.BootstrapResult firstResult() { return first.result(); }
        CatalogBootstrap.BootstrapResult secondResult() { return second.result(); }
        Throwable firstFailure() { return first.failure(); }
        Throwable secondFailure() { return second.failure(); }
    }

    private int count(String table) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class),
                "COUNT(*) must return a row.");
    }

    private static CatalogBootstrap.CompetitionInput input(String code, String externalId, String name,
            String seasonId) {
        return input(code, externalId, name, seasonId, LocalDate.of(2026, 8, 1), LocalDate.of(2027, 5, 31));
    }

    private static CatalogBootstrap.CompetitionInput input(String code, String externalId, String name,
            String seasonId, LocalDate startDate, LocalDate endDate) {
        return new CatalogBootstrap.CompetitionInput(code, externalId, name, seasonId, startDate, endDate, "{}");
    }
}
