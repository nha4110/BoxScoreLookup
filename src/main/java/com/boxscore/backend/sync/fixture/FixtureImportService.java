package com.boxscore.backend.sync.fixture;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.boxscore.backend.provider.footballdata.FootballDataClient;
import com.boxscore.backend.provider.footballdata.FootballDataError;
import com.boxscore.backend.provider.footballdata.FootballDataParser;
import com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized.Match;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.Assessment;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ImportScope;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ResolvedFixture;
import org.springframework.stereotype.Service;

/** One competition/season/date-bounded provider batch with per-fixture PostgreSQL transactions. */
@Service
public class FixtureImportService {
    private static final int MAX_TRANSIENT_RETRIES = 1;
    private static final long TRANSIENT_RETRY_DELAY_MILLIS = 250;

    private final FootballDataClient client;
    private final FootballDataParser parser;
    private final FixturePersistenceRepository repository;
    private final FixturePersistenceService persistence;

    public FixtureImportService(FootballDataClient client, FootballDataParser parser,
            FixturePersistenceRepository repository, FixturePersistenceService persistence) {
        this.client = client;
        this.parser = parser;
        this.repository = repository;
        this.persistence = persistence;
    }

    public ImportSummary execute(ImportRequest request) {
        validateRequest(request);
        ImportScope scope = repository.resolveScope(request.competitionCode(), request.seasonExternalId(),
                request.dateFrom(), request.dateTo());
        AtomicInteger providerRequests = new AtomicInteger();
        var failures = new ArrayList<String>();
        String json;
        try {
            json = fetch(scope, request.maxRequests(), providerRequests);
        } catch (RuntimeException error) {
            failures.add(safeFailure(error));
            return summary(request, providerRequests.get(), 0, 0, 0, 0, 0, failures);
        }

        final List<Match> matches;
        try {
            Object normalized = parser.parseCompetitionMatches(json).normalized();
            @SuppressWarnings("unchecked")
            List<Match> parsed = (List<Match>) normalized;
            matches = parsed;
        } catch (RuntimeException error) {
            failures.add(safeFailure(error));
            return summary(request, providerRequests.get(), 0, 0, 0, 0, 0, failures);
        }
        if (matches.size() > request.maxFixtures()) {
            failures.add("Fixture limit exceeded; no fixtures were persisted. Narrow the date range or increase the explicit limit.");
            return summary(request, providerRequests.get(), matches.size(), 0, 0, 0, matches.size(), failures);
        }

        int inserted = 0;
        int updated = 0;
        int unchanged = 0;
        int skipped = 0;
        int transactions = 0;
        for (Match match : matches) {
            try {
                ResolvedFixture fixture = repository.resolveFixture(scope, match);
                Assessment assessment;
                if (request.dryRun()) {
                    assessment = persistence.preview(fixture);
                } else {
                    transactions++;
                    assessment = persistence.persist(fixture);
                }
                switch (assessment.outcome()) {
                    case INSERTED -> inserted++;
                    case UPDATED -> updated++;
                    case UNCHANGED -> unchanged++;
                    case CONFLICT -> {
                        skipped++;
                        failures.add("A provider event reference conflicts with canonical event identity.");
                    }
                }
            } catch (FixturePersistenceRepository.UnresolvedReferenceException error) {
                skipped++;
                failures.add("A provider team has no valid canonical team reference.");
            } catch (FixturePersistenceRepository.ImportValidationException error) {
                skipped++;
                failures.add(error.getMessage());
            } catch (RuntimeException error) {
                failures.add(safeFailure(error));
                break;
            }
        }
        return summary(request, providerRequests.get(), matches.size(), inserted, updated, unchanged,
                skipped, failures, transactions);
    }

    private String fetch(ImportScope scope, int maxRequests, AtomicInteger requests) {
        for (int retry = 0; ; retry++) {
            if (requests.get() >= maxRequests) throw new IllegalStateException("Manual provider request limit reached.");
            try {
                return client.getCompetitionMatches(scope.competitionCode(), scope.dateFrom().toString(),
                        scope.dateTo().toString(), requests::incrementAndGet);
            } catch (FootballDataError error) {
                if (retry >= MAX_TRANSIENT_RETRIES || !isTransient(error)) throw error;
                try {
                    Thread.sleep(TRANSIENT_RETRY_DELAY_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Manual import was interrupted before provider retry.");
                }
            }
        }
    }

    private static boolean isTransient(FootballDataError error) {
        return error.kind() == FootballDataError.Kind.NETWORK
                || (error.kind() == FootballDataError.Kind.UPSTREAM && error.statusCode() >= 500);
    }

    private static String safeFailure(RuntimeException error) {
        if (error instanceof FootballDataError providerError) {
            String retry = providerError.retryAfterSeconds() == null ? "" : "; retry-after-seconds=" + providerError.retryAfterSeconds();
            return "Provider request failed: " + providerError.kind() + "; status=" + providerError.statusCode() + retry;
        }
        if (error instanceof FixturePersistenceRepository.ImportValidationException) return error.getMessage();
        String sqlState = sqlState(error);
        return "Fixture import stopped after a database or internal failure (" + error.getClass().getSimpleName()
                + (sqlState == null ? "" : "; SQLSTATE=" + sqlState) + ").";
    }

    private static String sqlState(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof java.sql.SQLException sqlException) return sqlException.getSQLState();
        }
        return null;
    }

    private static void validateRequest(ImportRequest request) {
        if (request == null || request.competitionCode() == null || request.competitionCode().isBlank()) {
            throw new FixturePersistenceRepository.ImportValidationException("An approved competition code is required.");
        }
        if (request.maxRequests() < 1 || request.maxRequests() > 8) {
            throw new FixturePersistenceRepository.ImportValidationException("Maximum provider requests must be between 1 and 8.");
        }
        if (request.maxFixtures() < 1 || request.maxFixtures() > 500) {
            throw new FixturePersistenceRepository.ImportValidationException("Maximum fixtures must be between 1 and 500.");
        }
        if (request.dateFrom() != null && request.dateTo() != null && request.dateFrom().isAfter(request.dateTo())) {
            throw new FixturePersistenceRepository.ImportValidationException("The requested date range is reversed.");
        }
    }

    private static ImportSummary summary(ImportRequest request, int providerRequests, int examined,
            int inserted, int updated, int unchanged, int skipped, List<String> failures) {
        return summary(request, providerRequests, examined, inserted, updated, unchanged, skipped, failures, 0);
    }

    private static ImportSummary summary(ImportRequest request, int providerRequests, int examined,
            int inserted, int updated, int unchanged, int skipped, List<String> failures, int transactions) {
        return new ImportSummary(request.dryRun(), providerRequests, 0, examined, inserted, updated,
                unchanged, skipped, List.copyOf(failures), transactions);
    }

    public record ImportRequest(String competitionCode, String seasonExternalId, LocalDate dateFrom,
            LocalDate dateTo, boolean dryRun, int maxRequests, int maxFixtures) { }

    public record ImportSummary(boolean dryRun, int providerRequestsMade, int providerRequestsAvoided,
            int fixturesExamined, int fixturesInserted, int fixturesUpdated, int fixturesUnchanged,
            int fixturesSkipped, List<String> failures, int databaseTransactions) {
        public int failureCount() { return failures.size(); }
    }
}
