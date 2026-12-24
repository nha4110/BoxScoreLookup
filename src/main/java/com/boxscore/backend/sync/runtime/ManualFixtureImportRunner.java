package com.boxscore.backend.sync.runtime;

import java.time.LocalDate;

import com.boxscore.backend.sync.fixture.FixtureImportService;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportRequest;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Runs only after an explicit worker command-line enable flag; never runs on normal startup. */
@Component
@Profile("worker")
@ConditionalOnProperty(name = "ingestion.manual.enabled", havingValue = "true")
public class ManualFixtureImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ManualFixtureImportRunner.class);

    private final FixtureImportService importer;
    private final String competition;
    private final String season;
    private final LocalDate dateFrom;
    private final LocalDate dateTo;
    private final boolean dryRun;
    private final int maxRequests;
    private final int maxFixtures;
    private final String confirmation;

    public ManualFixtureImportRunner(FixtureImportService importer,
            @Value("${ingestion.manual.competition:}") String competition,
            @Value("${ingestion.manual.season:}") String season,
            @Value("${ingestion.manual.date-from:}") String dateFrom,
            @Value("${ingestion.manual.date-to:}") String dateTo,
            @Value("${ingestion.manual.dry-run:true}") boolean dryRun,
            @Value("${ingestion.manual.max-requests:1}") int maxRequests,
            @Value("${ingestion.manual.max-fixtures:100}") int maxFixtures,
            @Value("${ingestion.manual.confirm-import:}") String confirmation) {
        this.importer = importer;
        this.competition = competition;
        this.season = season;
        this.dateFrom = parseDate(dateFrom, "date-from");
        this.dateTo = parseDate(dateTo, "date-to");
        this.dryRun = dryRun;
        this.maxRequests = maxRequests;
        this.maxFixtures = maxFixtures;
        this.confirmation = confirmation;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!dryRun && !"IMPORT_FIXTURES".equals(confirmation)) {
            throw new IllegalArgumentException("Actual fixture import requires --ingestion.manual.confirm-import=IMPORT_FIXTURES.");
        }
        ImportSummary summary = importer.execute(new ImportRequest(competition,
                season.isBlank() ? null : season, dateFrom, dateTo, dryRun, maxRequests, maxFixtures));
        log.info("MANUAL_FIXTURE_IMPORT mode={} providerRequests={} avoidedRequests={} examined={} inserted={} "
                        + "updated={} unchanged={} skipped={} failures={} databaseTransactions={}",
                summary.dryRun() ? "DRY_RUN" : "IMPORT", summary.providerRequestsMade(),
                summary.providerRequestsAvoided(), summary.fixturesExamined(), summary.fixturesInserted(),
                summary.fixturesUpdated(), summary.fixturesUnchanged(), summary.fixturesSkipped(),
                summary.failureCount(), summary.databaseTransactions());
        for (String failure : summary.failures()) log.warn("MANUAL_FIXTURE_IMPORT_ISSUE reason={}", failure);
        if (summary.failureCount() > 0) {
            throw new IllegalStateException("Manual fixture import completed with reported issues; inspect safe summary logs.");
        }
    }

    private static LocalDate parseDate(String value, String option) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDate.parse(value);
        } catch (java.time.DateTimeException invalid) {
            throw new IllegalArgumentException("Manual fixture import " + option + " must use YYYY-MM-DD.");
        }
    }
}
