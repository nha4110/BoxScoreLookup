package com.boxscore.backend.events;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent persistence for V4 supplementary football data:
 * - events.event_period_scores (half-time scores)
 * - catalog.venues (team home venues)
 * - events.standings_snapshots + events.standing_entries + events.standing_metrics
 */
@Service
public class SupplementaryDataPersistenceService {

    public record PeriodScoreInput(UUID eventId, UUID sportId, UUID participantId, BigDecimal halfTimeScore, boolean isFinal) {}

    public record VenueInput(UUID teamEntityId, String venueName, @Nullable String address) {}

    public record StandingEntryInput(
            String teamExternalId,
            int position,
            int played,
            int won,
            int drawn,
            int lost,
            BigDecimal points,
            @Nullable Integer goalsFor,
            @Nullable Integer goalsAgainst,
            @Nullable Integer goalDifference) {}

    private final JdbcTemplate jdbc;

    public SupplementaryDataPersistenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public int upsertHalfTimeScores(List<PeriodScoreInput> inputs) {
        int written = 0;
        for (PeriodScoreInput input : inputs) {
            if (input.halfTimeScore() == null) {
                continue;
            }
            UUID existingId = findUuid(
                    "SELECT id FROM events.event_period_scores WHERE participant_id = ? AND period_number = 1 AND period_type = 'HALF'",
                    input.participantId());
            if (existingId == null) {
                jdbc.update("INSERT INTO events.event_period_scores "
                        + "(event_id, sport_id, participant_id, period_number, period_type, period_name, score, is_final) "
                        + "VALUES (?, ?, ?, 1, 'HALF', 'Half Time', ?, ?)",
                        input.eventId(), input.sportId(), input.participantId(), input.halfTimeScore(), input.isFinal());
            } else {
                jdbc.update("UPDATE events.event_period_scores SET score = ?, is_final = ? WHERE id = ?",
                        input.halfTimeScore(), input.isFinal(), existingId);
            }
            written++;
        }
        return written;
    }

    @Transactional
    public int upsertTeamVenues(List<VenueInput> inputs) {
        int linked = 0;
        for (VenueInput input : inputs) {
            if (input.venueName() == null || input.venueName().isBlank()) {
                continue;
            }
            String trimmedName = input.venueName().trim();
            UUID venueId = findUuid("SELECT id FROM catalog.venues WHERE name = ?", trimmedName);
            if (venueId == null) {
                venueId = jdbc.queryForObject(
                        "INSERT INTO catalog.venues (name, address) VALUES (?, ?) RETURNING id",
                        UUID.class, trimmedName, input.address());
            }
            jdbc.update("UPDATE catalog.teams SET venue_id = ? WHERE entity_id = ?", venueId, input.teamEntityId());
            linked++;
        }
        return linked;
    }

    @Transactional
    public UUID recordStandingsSnapshot(
            UUID sportId,
            UUID competitionId,
            UUID seasonId,
            UUID providerId,
            OffsetDateTime capturedAt,
            String stageName,
            String tableType,
            List<StandingEntryInput> entries) {
        UUID snapshotId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO events.standings_snapshots "
                + "(sport_id, competition_id, season_id, provider_id, snapshot_date, stage_name, table_type) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id",
                UUID.class, sportId, competitionId, seasonId, providerId, capturedAt, stageName, tableType));

        for (StandingEntryInput entry : entries) {
            UUID entityId = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT entity_id FROM integration.entity_refs WHERE provider_id = ? AND external_id = ?",
                    UUID.class, providerId, entry.teamExternalId()));
            UUID entryId = Objects.requireNonNull(jdbc.queryForObject(
                    "INSERT INTO events.standing_entries "
                    + "(snapshot_id, sport_id, entity_id, position, played, won, drawn, lost, points) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                    UUID.class, snapshotId, sportId, entityId, entry.position(), entry.played(),
                    entry.won(), entry.drawn(), entry.lost(), entry.points()));
            insertMetricIfPresent(entryId, "GOALS_FOR", entry.goalsFor());
            insertMetricIfPresent(entryId, "GOALS_AGAINST", entry.goalsAgainst());
            insertMetricIfPresent(entryId, "GOAL_DIFFERENCE", entry.goalDifference());
        }
        return snapshotId;
    }

    private void insertMetricIfPresent(UUID entryId, String metricCode, @Nullable Integer value) {
        if (value == null) {
            return;
        }
        jdbc.update("INSERT INTO events.standing_metrics (standing_entry_id, metric_code, numeric_value) VALUES (?, ?, ?)",
                entryId, metricCode, BigDecimal.valueOf(value));
    }

    @Nullable
    private UUID findUuid(String sql, Object... args) {
        try {
            return jdbc.queryForObject(Objects.requireNonNull(sql, "sql"), UUID.class, args);
        } catch (EmptyResultDataAccessException ignored) {
            return null;
        }
    }
}
