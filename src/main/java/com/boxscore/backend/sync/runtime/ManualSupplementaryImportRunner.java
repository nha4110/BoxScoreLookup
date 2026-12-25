package com.boxscore.backend.sync.runtime;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.boxscore.backend.catalog.CatalogBootstrap;
import com.boxscore.backend.events.SupplementaryDataPersistenceService;
import com.boxscore.backend.events.SupplementaryDataPersistenceService.PeriodScoreInput;
import com.boxscore.backend.events.SupplementaryDataPersistenceService.StandingEntryInput;
import com.boxscore.backend.events.SupplementaryDataPersistenceService.VenueInput;
import com.boxscore.backend.provider.footballdata.FootballDataClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Explicitly opt-in worker runner for supplementary PL data (period-scores, venues, standings). */
@Component
@Profile("worker")
@ConditionalOnProperty(name = "ingestion.supplementary.enabled", havingValue = "true")
public class ManualSupplementaryImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ManualSupplementaryImportRunner.class);

    private final FootballDataClient client;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;
    private final SupplementaryDataPersistenceService persistence;
    private final String mode;
    private final String competition;
    private final String dateFrom;
    private final String dateTo;
    private final String teamsFile;

    public ManualSupplementaryImportRunner(
            FootballDataClient client,
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            SupplementaryDataPersistenceService persistence,
            @Value("${ingestion.supplementary.mode:}") String mode,
            @Value("${ingestion.supplementary.competition:PL}") String competition,
            @Value("${ingestion.supplementary.date-from:2026-12-01}") String dateFrom,
            @Value("${ingestion.supplementary.date-to:2026-12-31}") String dateTo,
            @Value("${ingestion.supplementary.teams-file:}") String teamsFile) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.persistence = persistence;
        this.mode = mode;
        this.competition = competition;
        this.dateFrom = dateFrom;
        this.dateTo = dateTo;
        this.teamsFile = teamsFile;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        switch (mode) {
            case "period-scores" -> runPeriodScores();
            case "venues" -> runVenues();
            case "standings" -> runStandings();
            default -> throw new IllegalArgumentException(
                    "Unsupported --ingestion.supplementary.mode (expected period-scores, venues, or standings).");
        }
    }

    private void runPeriodScores() throws Exception {
        String json = client.getCompetitionMatches(competition, dateFrom, dateTo);
        JsonNode root = objectMapper.readTree(json);
        UUID providerId = jdbc.queryForObject(
                "SELECT id FROM integration.providers WHERE code = ?", UUID.class, CatalogBootstrap.PROVIDER_CODE);
        var inputs = new ArrayList<PeriodScoreInput>();
        int examined = 0;
        for (JsonNode match : root.path("matches")) {
            examined++;
            JsonNode ht = match.path("score").path("halfTime");
            if (ht.isMissingNode() || ht.isNull()) {
                continue;
            }
            String extMatchId = match.path("id").asText();
            var rows = jdbc.query(
                    "SELECT e.id AS event_id, e.sport_id, hp.id AS home_pid, ap.id AS away_pid "
                    + "FROM integration.event_refs er "
                    + "JOIN events.sport_events e ON e.id = er.event_id "
                    + "JOIN events.event_participants hp ON hp.event_id = e.id AND hp.is_home = TRUE "
                    + "JOIN events.event_participants ap ON ap.event_id = e.id AND ap.is_home = FALSE "
                    + "WHERE er.provider_id = ? AND er.external_id = ?",
                    (rs, r) -> new Object[] {
                            rs.getObject("event_id", UUID.class),
                            rs.getObject("sport_id", UUID.class),
                            rs.getObject("home_pid", UUID.class),
                            rs.getObject("away_pid", UUID.class)
                    },
                    providerId, extMatchId);
            if (rows.isEmpty()) {
                continue;
            }
            Object[] row = rows.get(0);
            boolean isFinal = "FINISHED".equalsIgnoreCase(match.path("status").asText(""));
            if (!ht.path("home").isNull() && ht.path("home").isNumber()) {
                inputs.add(new PeriodScoreInput((UUID) row[0], (UUID) row[1], (UUID) row[2],
                        BigDecimal.valueOf(ht.path("home").asLong()), isFinal));
            }
            if (!ht.path("away").isNull() && ht.path("away").isNumber()) {
                inputs.add(new PeriodScoreInput((UUID) row[0], (UUID) row[1], (UUID) row[3],
                        BigDecimal.valueOf(ht.path("away").asLong()), isFinal));
            }
        }
        int written = persistence.upsertHalfTimeScores(inputs);
        log.info("SUPPLEMENTARY_IMPORT mode=period-scores examined={} written={}", examined, written);
    }

    private void runVenues() throws Exception {
        if (teamsFile == null || teamsFile.isBlank()) {
            throw new IllegalArgumentException("--ingestion.supplementary.teams-file is required for venues mode.");
        }
        JsonNode root = objectMapper.readTree(Files.readString(Path.of(teamsFile)));
        UUID providerId = jdbc.queryForObject(
                "SELECT id FROM integration.providers WHERE code = ?", UUID.class, CatalogBootstrap.PROVIDER_CODE);
        var inputs = new ArrayList<VenueInput>();
        int examined = 0;
        for (JsonNode team : root.path("teams")) {
            examined++;
            String extId = team.path("id").asText();
            String venue = team.path("venue").asText(null);
            if (venue == null || venue.isBlank()) {
                continue;
            }
            List<UUID> entityIds = jdbc.query(
                    "SELECT entity_id FROM integration.entity_refs WHERE provider_id = ? AND external_id = ?",
                    (rs, r) -> rs.getObject(1, UUID.class), providerId, extId);
            if (!entityIds.isEmpty()) {
                inputs.add(new VenueInput(entityIds.get(0), venue, null));
            }
        }
        int linked = persistence.upsertTeamVenues(inputs);
        log.info("SUPPLEMENTARY_IMPORT mode=venues examined={} linked={}", examined, linked);
    }

    private void runStandings() throws Exception {
        String json = client.getCompetitionStandings(competition);
        JsonNode root = objectMapper.readTree(json);
        UUID providerId = jdbc.queryForObject(
                "SELECT id FROM integration.providers WHERE code = ?", UUID.class, CatalogBootstrap.PROVIDER_CODE);
        UUID sportId = jdbc.queryForObject(
                "SELECT id FROM catalog.sports WHERE slug = ?", UUID.class, CatalogBootstrap.SPORT_SLUG);
        UUID compId = jdbc.queryForObject(
                "SELECT id FROM catalog.competitions WHERE sport_id = ? AND code = ?", UUID.class, sportId, competition);
        UUID seasonId = jdbc.queryForObject(
                "SELECT id FROM catalog.seasons WHERE competition_id = ? AND is_current = TRUE", UUID.class, compId);

        JsonNode totalTable = null;
        for (JsonNode standing : root.path("standings")) {
            if ("TOTAL".equalsIgnoreCase(standing.path("type").asText())) {
                totalTable = standing;
                break;
            }
        }
        if (totalTable == null) {
            throw new IllegalStateException("No TOTAL standings table returned.");
        }
        var entries = new ArrayList<StandingEntryInput>();
        for (JsonNode row : totalTable.path("table")) {
            entries.add(new StandingEntryInput(
                    row.path("team").path("id").asText(),
                    row.path("position").asInt(),
                    row.path("playedGames").asInt(),
                    row.path("won").asInt(),
                    row.path("draw").asInt(),
                    row.path("lost").asInt(),
                    BigDecimal.valueOf(row.path("points").asDouble()),
                    row.path("goalsFor").isNumber() ? row.path("goalsFor").asInt() : null,
                    row.path("goalsAgainst").isNumber() ? row.path("goalsAgainst").asInt() : null,
                    row.path("goalDifference").isNumber() ? row.path("goalDifference").asInt() : null));
        }
        UUID snapshotId = persistence.recordStandingsSnapshot(
                sportId, compId, seasonId, providerId, OffsetDateTime.now(),
                totalTable.path("stage").asText("REGULAR_SEASON"), "TOTAL", entries);
        log.info("SUPPLEMENTARY_IMPORT mode=standings snapshotId={} entries={}", snapshotId, entries.size());
    }
}
