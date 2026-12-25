package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.Objects;
import java.time.OffsetDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class FootballDataRateLimiterIntegrationTest {
    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("football_rate_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private PlatformTransactionManager transactionManager;
    private UUID footballProviderId;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                Objects.requireNonNull(POSTGRES.getUsername()), Objects.requireNonNull(POSTGRES.getPassword()));
        jdbc = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactions = new TransactionTemplate(transactionManager);
        jdbc.update("DELETE FROM ops.provider_request_log");
        jdbc.update("DELETE FROM integration.providers");
        footballProviderId = jdbc.queryForObject("INSERT INTO integration.providers (name, code) VALUES (?, ?) RETURNING id",
                UUID.class, "Football-Data.org", "FOOTBALL_DATA_ORG");
    }

    @Test
    void admitsEightRequestsAndReturnsRetryAfterWhenExhausted() {
        var limiter = limiter();
        for (int i = 0; i < 8; i++) limiter.acquire();

        assertThatThrownBy(limiter::acquire)
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> {
                    var rejected = (FootballDataError) error;
                    assertThat(rejected.kind()).isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT);
                    assertThat(rejected.statusCode()).isEqualTo(429);
                    assertThat(rejected.retryAfterSeconds()).isBetween(1L, 60L);
                });
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void sharesQuotaAcrossIndependentLimiterInstancesAndApplicationRestarts() {
        var firstInstance = limiter();
        var restartedInstance = limiter();
        for (int i = 0; i < 5; i++) firstInstance.acquire();
        for (int i = 0; i < 3; i++) restartedInstance.acquire();

        assertThatThrownBy(limiter()::acquire)
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> assertThat(((FootballDataError) error).kind())
                        .isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT));
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void concurrentInstancesCannotExceedGlobalAllowance() throws Exception {
        var first = limiter();
        var second = limiter();
        var ready = new CountDownLatch(16);
        var start = new CountDownLatch(1);
        var admitted = new AtomicInteger();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        try (var pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 16; i++) {
                var candidate = i % 2 == 0 ? first : second;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test start timed out.");
                    try {
                        candidate.acquire();
                        admitted.incrementAndGet();
                    } catch (FootballDataError expected) {
                        if (expected.kind() != FootballDataError.Kind.APPLICATION_RATE_LIMIT) throw expected;
                    }
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
            for (var future : futures) future.get(1, TimeUnit.SECONDS);
        }
        assertThat(admitted.get()).isEqualTo(8);
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void reservationJustInsideWindowIsCounted() {
        assertBoundary(59_999, true);
    }

    @Test
    void reservationExactlyAtWindowBoundaryIsExcluded() {
        assertBoundary(60_000, false);
    }

    @Test
    void reservationJustOutsideWindowIsExcluded() {
        assertBoundary(60_001, false);
    }

    @Test
    void independentReservationCommitsAndReleasesAdvisoryLockBeforeHttpAndSurvivesOuterRollback() {
        var probeDataSource = new DriverManagerDataSource(
                Objects.requireNonNull(POSTGRES.getJdbcUrl()), Objects.requireNonNull(POSTGRES.getUsername()),
                Objects.requireNonNull(POSTGRES.getPassword()));
        var probeJdbc = new JdbcTemplate(probeDataSource);
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-token",
                limiter());
        server.expect(request -> {
            assertThat(probeJdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log "
                    + "WHERE provider_id = ? AND metadata @> '{\"rate_limit_reservation\":true}'::jsonb",
                    Integer.class, footballProviderId)).isEqualTo(1);
            assertThat(probeJdbc.queryForObject("SELECT pg_try_advisory_xact_lock(" + FootballDataRateLimiter.LOCK_KEY + ")",
                    Boolean.class)).isTrue();
        }).andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess("{}",
                org.springframework.http.MediaType.APPLICATION_JSON));

        transactions.execute(status -> {
            assertThat(client.getTeam(77)).isEqualTo("{}");
            status.setRollbackOnly();
            return null;
        });

        server.verify();
        assertThat(probeJdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log "
                + "WHERE provider_id = ? AND metadata @> '{\"rate_limit_reservation\":true}'::jsonb",
                Integer.class, footballProviderId)).isEqualTo(1);
    }

    @Test
    void reservationSqlFailureReturnsSanitized503WithoutHttpDispatch() {
        String role = "gate2_limiter_no_insert";
        cleanupRestrictedRole();
        try {
            jdbc.execute("CREATE ROLE " + role + " LOGIN PASSWORD 'test-only-password' BYPASSRLS");
            jdbc.execute("GRANT CONNECT ON DATABASE " + POSTGRES.getDatabaseName() + " TO " + role);
            jdbc.execute("GRANT USAGE ON SCHEMA integration, ops TO " + role);
            jdbc.execute("GRANT SELECT ON integration.providers TO " + role);
            jdbc.execute("GRANT SELECT, DELETE ON ops.provider_request_log TO " + role);
            var restrictedDataSource = new DriverManagerDataSource(
                    Objects.requireNonNull(POSTGRES.getJdbcUrl()), role, "test-only-password");
            var restrictedManager = new DataSourceTransactionManager(restrictedDataSource);
            var restrictedLimiter = new FootballDataRateLimiter(new JdbcTemplate(restrictedDataSource), restrictedManager);
            var builder = RestClient.builder();
            var server = MockRestServiceServer.bindTo(builder).build();
            var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-token", restrictedLimiter);

            assertThatThrownBy(() -> client.getTeam(77))
                    .isInstanceOf(FootballDataError.class)
                    .satisfies(error -> {
                        var response = new FootballDataErrorHandler().handle((FootballDataError) error);
                        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                        var body = Objects.requireNonNull(response.getBody());
                        assertThat(body.get("error")).isEqualTo("LIMITER_UNAVAILABLE");
                        assertThat(body.get("message")).doesNotContain("permission", role, "test-only-password");
                    });
            server.verify();
        } finally {
            cleanupRestrictedRole();
        }
    }

    private void cleanupRestrictedRole() {
        Integer roleCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_roles WHERE rolname = ?", Integer.class, "gate2_limiter_no_insert");
        if (roleCount != null && roleCount > 0) {
            jdbc.execute("DROP OWNED BY gate2_limiter_no_insert");
        }
        jdbc.execute("DROP ROLE IF EXISTS gate2_limiter_no_insert");
    }

    @Test
    void otherProviderReservationsDoNotConsumeFootballQuota() {
        UUID otherProvider = jdbc.queryForObject("INSERT INTO integration.providers (name, code) VALUES (?, ?) RETURNING id",
                UUID.class, "Unrelated", "UNRELATED");
        jdbc.update("INSERT INTO ops.provider_request_log (provider_id, request_path) "
                + "SELECT ?, '/unrelated' FROM generate_series(1, 20)", otherProvider);

        limiter().acquire();

        assertThat(requestCount(footballProviderId)).isEqualTo(1);
    }

    private FootballDataRateLimiter limiter() {
        return new FootballDataRateLimiter(jdbc, transactionManager, 0L, Thread::sleep);
    }

    private void assertBoundary(long ageMillis, boolean expectedRejected) {
        OffsetDateTime anchor = Objects.requireNonNull(
                jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class));
        OffsetDateTime activeTime = anchor.minusSeconds(1);
        OffsetDateTime candidateTime = anchor.minusNanos(ageMillis * 1_000_000L);
        jdbc.update("INSERT INTO ops.provider_request_log "
                        + "(provider_id, request_path, request_started_at, metadata) "
                        + "SELECT ?, '/active-boundary-test', ?, '{\"rate_limit_reservation\":true}'::jsonb "
                        + "FROM generate_series(1, 7)",
                footballProviderId, activeTime);
        jdbc.update("INSERT INTO ops.provider_request_log "
                        + "(provider_id, request_path, request_started_at, metadata) "
                        + "VALUES (?, '/boundary-test', ?, '{\"rate_limit_reservation\":true}'::jsonb)",
                footballProviderId, candidateTime);

        Long retryAfter = transactions.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + FootballDataRateLimiter.LOCK_KEY + ")");
            return limiter().reserveAt(anchor);
        });

        if (expectedRejected) {
            assertThat(retryAfter).isBetween(1L, 60L);
        } else {
            assertThat(retryAfter).isNull();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log WHERE provider_id = ? "
                        + "AND request_started_at > ?::timestamptz - INTERVAL '60 seconds'", Integer.class,
                footballProviderId, anchor)).isEqualTo(8);
    }

    @Test
    void waitsAndSucceedsAfterOldestReservationExpires() {
        for (int i = 0; i < 8; i++) {
            jdbc.update("INSERT INTO ops.provider_request_log "
                            + "(provider_id, request_method, request_path, request_started_at, metadata) "
                            + "VALUES (?, 'GET', '/wait-test', clock_timestamp() - INTERVAL '59 seconds', "
                            + "'{\"rate_limit_reservation\":true}'::jsonb)",
                    footballProviderId);
        }
        var waitingLimiter = new FootballDataRateLimiter(jdbc, transactionManager, 5_000L, Thread::sleep);
        waitingLimiter.acquire();
        assertThat(requestCount(footballProviderId)).isEqualTo(1);
    }

    @Test
    void interruptedWaitingAbortsSafelyAndRestoresInterruptFlag() {
        for (int i = 0; i < 8; i++) {
            limiter().acquire();
        }
        var interruptingLimiter = new FootballDataRateLimiter(jdbc, transactionManager, 5_000L, millis -> {
            throw new InterruptedException("test interrupt");
        });
        try {
            assertThatThrownBy(interruptingLimiter::acquire)
                    .isInstanceOf(FootballDataError.class)
                    .satisfies(error -> assertThat(((FootballDataError) error).kind())
                            .isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    private int requestCount(UUID providerId) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log WHERE provider_id = ? "
                + "AND request_started_at > clock_timestamp() - INTERVAL '60 seconds'", Integer.class, providerId));
    }
}
