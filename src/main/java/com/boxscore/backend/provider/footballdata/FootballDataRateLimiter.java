package com.boxscore.backend.provider.footballdata;

import java.time.OffsetDateTime;
import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reserves Football-Data.org account requests in the shared PostgreSQL request log.
 * A transaction advisory lock serializes admissions across application instances.
 */
@Component
public class FootballDataRateLimiter {
    static final int LIMIT = 8;
    static final long WINDOW_SECONDS = 60;
    static final long LOCK_KEY = 0x464F4F5442414C44L;
    static final long DEFAULT_MAX_WAIT_MILLIS = 70_000L;
    private static final long RETRY_MARGIN_MILLIS = 50L;
    private static final String PROVIDER_CODE = "FOOTBALL_DATA_ORG";

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate reservationTransaction;
    private final long maxWaitMillis;
    private final Sleeper sleeper;

    @org.springframework.beans.factory.annotation.Autowired
    public FootballDataRateLimiter(JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this(jdbc, transactionManager, DEFAULT_MAX_WAIT_MILLIS, Thread::sleep);
    }

    FootballDataRateLimiter(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
            long maxWaitMillis, Sleeper sleeper) {
        this.jdbc = jdbc;
        this.reservationTransaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.reservationTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.maxWaitMillis = Math.max(0L, maxWaitMillis);
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /** Called after local validation and immediately before the provider transport sends. */
    public void acquire() {
        long deadlineNanos = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(maxWaitMillis);
        try {
            while (true) {
                Long retryAfter = reservationTransaction.execute(status -> reserveWithinTransaction());
                if (retryAfter == null) {
                    return;
                }
                long remainingMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
                if (remainingMillis <= 0L) {
                    throw new FootballDataError(FootballDataError.Kind.APPLICATION_RATE_LIMIT, 429,
                            "Football-Data.org request budget is temporarily exhausted.", null, retryAfter);
                }
                long sleepMillis = Math.min(Math.max(1L, retryAfter * 1000L + RETRY_MARGIN_MILLIS), remainingMillis);
                try {
                    sleeper.sleep(sleepMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new FootballDataError(FootballDataError.Kind.APPLICATION_RATE_LIMIT, 429,
                            "Interrupted while waiting for Football-Data.org request capacity.", interrupted, retryAfter);
                }
            }
        } catch (FootballDataError error) {
            throw error;
        } catch (RuntimeException exception) {
            throw new FootballDataError(FootballDataError.Kind.LIMITER_UNAVAILABLE, 503,
                    "Football-Data.org request capacity is temporarily unavailable.", null);
        }
    }

    /** Null means admitted; otherwise returns whole seconds until the oldest request expires. */
    private Long reserveWithinTransaction() {
        jdbc.execute("SELECT pg_advisory_xact_lock(" + LOCK_KEY + ")");
        OffsetDateTime databaseNow = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class);
        return reserveAt(databaseNow);
    }

    /**
     * Uses a single database-derived time anchor. The caller must hold LOCK_KEY in the current transaction;
     * package visibility allows deterministic PostgreSQL boundary fixtures.
     */
    Long reserveAt(OffsetDateTime databaseNow) {
        java.util.UUID providerId = jdbc.queryForObject(
                "SELECT id FROM integration.providers WHERE code = ?", java.util.UUID.class, PROVIDER_CODE);
        jdbc.update("DELETE FROM ops.provider_request_log WHERE provider_id = ? "
                + "AND metadata @> '{\"rate_limit_reservation\":true}'::jsonb "
                + "AND request_started_at <= ?::timestamptz - INTERVAL '60 seconds'", providerId, databaseNow);
        Integer used = jdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log "
                + "WHERE provider_id = ? AND request_started_at > ?::timestamptz - INTERVAL '60 seconds'",
                Integer.class, providerId, databaseNow);
        if (used != null && used >= LIMIT) {
            Long seconds = jdbc.queryForObject("SELECT GREATEST(1, CEIL(EXTRACT(EPOCH FROM "
                    + "(MIN(request_started_at) + INTERVAL '60 seconds' - ?::timestamptz))))::bigint "
                    + "FROM ops.provider_request_log WHERE provider_id = ? "
                    + "AND request_started_at > ?::timestamptz - INTERVAL '60 seconds'",
                    Long.class, databaseNow, providerId, databaseNow);
            return seconds == null ? 1L : seconds;
        }
        jdbc.update("INSERT INTO ops.provider_request_log "
                + "(provider_id, request_method, request_path, request_started_at, metadata) "
                + "VALUES (?, 'GET', '/football-data.org/request', clock_timestamp(), '{\"rate_limit_reservation\":true}'::jsonb)",
                providerId);
        return null;
    }
}
