package com.boxscore.backend.database;

import com.boxscore.backend.database.DatabasePreflightService.PreflightReport;
import com.boxscore.backend.database.DatabasePreflightService.PreflightStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Explicit one-shot preflight runner. It is isolated from API and ordinary worker profiles. */
@Component
@Profile("preflight")
@ConditionalOnProperty(name = "database.preflight.enabled", havingValue = "true")
public class DatabasePreflightRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DatabasePreflightRunner.class);
    private final DatabasePreflightService service;
    private final String competition;
    private final String season;

    public DatabasePreflightRunner(DatabasePreflightService service,
            @Value("${database.preflight.competition:}") String competition,
            @Value("${database.preflight.season:}") String season) {
        this.service = service;
        this.competition = competition;
        this.season = season;
    }

    @Override
    public void run(ApplicationArguments args) {
        PreflightReport report = service.inspect(blankToNull(competition), blankToNull(season));
        log.info("DATABASE_PREFLIGHT status={} readOnlyEnforced={} expectedSchemaVersion={} database={} effectiveUser={} sessionUser={}",
                report.status(), report.readOnlyEnforced(), report.expectedSchemaVersion(),
                report.identity() == null ? "unavailable" : report.identity().databaseName(),
                report.identity() == null ? "unavailable" : report.identity().effectiveUser(),
                report.identity() == null ? "unavailable" : report.identity().sessionUser());
        log.info("DATABASE_PREFLIGHT_REPORT schemas={} tables={} structures={} privileges={} rls={} references={} blockers={} inconclusive={}",
                report.schemas(), report.tables(), report.structuralChecks(), report.privileges(), report.rls(), report.references(),
                report.blockers(), report.inconclusiveReasons());
        if (report.identity() != null) log.info("DATABASE_PREFLIGHT_SERVER_VERSION {}", report.identity().serverVersion());
        if (report.status() != PreflightStatus.PASS) {
            throw new IllegalStateException("Database preflight did not pass; no ingestion was run.");
        }
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
}
