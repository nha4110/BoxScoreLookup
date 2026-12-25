
package com.boxscore.backend.events;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

import com.boxscore.backend.events.CanonicalFixtureReadRepository.FixtureSummary;
import com.boxscore.backend.sync.fixture.FixtureImportService;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportRequest;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Coordinates Supabase-first canonical fixture reads with opt-in, coalesced
 * Football-Data.org provider fallback when canonical data is missing or stale.
 */
@Service
public class CanonicalFixtureQueryService {

    private static final Logger log =
            LoggerFactory.getLogger(CanonicalFixtureQueryService.class);

    private static final Set<String> ACTIVE_STATUSES =
            Set.of("IN_PLAY", "PAUSED", "LIVE");

    private static final Set<String> SCHEDULED_STATUSES =
            Set.of("SCHEDULED", "TIMED");

    private final CanonicalFixtureReadRepository repository;
    private final FixtureImportService importer;
    private final boolean fallbackEnabled;

    private final ConcurrentHashMap<String, ReentrantLock> keyLocks =
            new ConcurrentHashMap<>();

    public CanonicalFixtureQueryService(
            CanonicalFixtureReadRepository repository,
            FixtureImportService importer,
            @Value("${fixtures.fallback.enabled:false}") boolean fallbackEnabled) {

        this.repository = repository;
        this.importer = importer;
        this.fallbackEnabled = fallbackEnabled;
    }

    public List<FixtureSummary> getFixtures(
            String competitionCode,
            String seasonFilter) {

        List<FixtureSummary> existing =
                repository.findFixtures(competitionCode, seasonFilter);

        if (!fallbackEnabled || !needsRefresh(existing)) {
            return existing;
        }

        String lockKey = competitionCode + ":"
                + (seasonFilter == null ? "CURRENT" : seasonFilter);

        ReentrantLock lock =
                keyLocks.computeIfAbsent(lockKey, key -> new ReentrantLock());

        lock.lock();

        try {
            // Recheck after acquiring the lock in case another request
            // refreshed this competition and season while we were waiting.
            List<FixtureSummary> rechecked =
                    repository.findFixtures(competitionCode, seasonFilter);

            if (!needsRefresh(rechecked)) {
                return rechecked;
            }

            try {
                ImportSummary summary = importer.execute(
                        new ImportRequest(
                                competitionCode,
                                seasonFilter,
                                null,
                                null,
                                false,
                                1,
                                500));

                if (summary != null
                        && summary.failureCount() > 0
                        && rechecked.isEmpty()) {

                    throw new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            "Fixture data is temporarily unavailable.");
                }

            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429) {
                    if (!rechecked.isEmpty()) {
                        log.warn(
                                "Provider fallback returned HTTP {} for competition={} season={}; serving stale canonical data",
                                ex.getStatusCode().value(),
                                competitionCode,
                                seasonFilter);

                        return rechecked;
                    }

                    log.warn(
                            "Provider fallback returned HTTP {} for competition={} season={}; no cached fixtures are available",
                            ex.getStatusCode().value(),
                            competitionCode,
                            seasonFilter);

                    throw new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE,
                            "Fixture data is temporarily unavailable.");
                }

                // Do not hide client-side errors such as invalid requests.
                throw ex;

            } catch (RuntimeException ex) {
                log.warn(
                        "Provider fallback failed for competition={} season={}: {}",
                        competitionCode,
                        seasonFilter,
                        ex.getClass().getSimpleName());

                if (!rechecked.isEmpty()) {
                    return rechecked;
                }

                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Fixture data is temporarily unavailable.");
            }

            List<FixtureSummary> refreshed =
                    repository.findFixtures(competitionCode, seasonFilter);

            if (refreshed.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Fixture data is temporarily unavailable.");
            }

            return refreshed;

        } finally {
            lock.unlock();
        }
    }

    static boolean needsRefresh(List<FixtureSummary> fixtures) {
        if (fixtures == null || fixtures.isEmpty()) {
            return true;
        }

        OffsetDateTime staleCutoff =
                OffsetDateTime.now().minusHours(2);

        for (FixtureSummary fixture : fixtures) {
            String status = fixture.status();

            if (status == null) {
                continue;
            }

            if (ACTIVE_STATUSES.contains(status)) {
                return true;
            }

            if (SCHEDULED_STATUSES.contains(status)
                    && fixture.scheduledAt() != null
                    && fixture.scheduledAt().isBefore(staleCutoff)) {
                return true;
            }
        }

        return false;
    }
}
