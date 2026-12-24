package com.boxscore.backend.sync.fixture;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.Objects;

import com.boxscore.backend.catalog.CatalogBootstrap;
import com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized.Match;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** V4 identity resolution and fixture SQL. Callers own the transaction boundary for writes. */
@Repository
public class FixturePersistenceRepository {
    private final JdbcTemplate jdbc;

    public FixturePersistenceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public ImportScope resolveScope(String competitionCode, String seasonExternalId,
            LocalDate requestedFrom, LocalDate requestedTo) {
        String approvedId = CatalogBootstrap.approvedProviderCompetitionId(competitionCode);
        if (approvedId == null) throw new ImportValidationException("Competition code is outside the approved provider scope.");
        if (requestedFrom != null && requestedTo != null && requestedFrom.isAfter(requestedTo)) {
            throw new ImportValidationException("The requested date range is reversed.");
        }

        List<ImportScope> found = jdbc.query("SELECT p.id AS provider_id, sp.id AS sport_id, c.id AS competition_id, "
                + "cr.external_id AS competition_external_id, s.id AS season_id, sr.external_id AS season_external_id, "
                + "s.start_date, s.end_date FROM integration.providers p "
                + "JOIN integration.competition_refs cr ON cr.provider_id = p.id "
                + "JOIN catalog.competitions c ON c.id = cr.competition_id "
                + "JOIN catalog.sports sp ON sp.id = c.sport_id "
                + "JOIN integration.season_refs sr ON sr.provider_id = p.id "
                + "JOIN catalog.seasons s ON s.id = sr.season_id AND s.competition_id = c.id "
                + "WHERE p.code = ? AND c.code = ? AND cr.external_id = ? "
                + "AND ((CAST(? AS TEXT) IS NULL AND s.is_current) OR sr.external_id = CAST(? AS TEXT)) ORDER BY sr.external_id",
                (rs, row) -> new ImportScope(rs.getObject("provider_id", UUID.class),
                        rs.getObject("sport_id", UUID.class), rs.getObject("competition_id", UUID.class),
                        rs.getString("competition_external_id"), rs.getObject("season_id", UUID.class),
                        rs.getString("season_external_id"), rs.getObject("start_date", LocalDate.class),
                        rs.getObject("end_date", LocalDate.class), null, null, competitionCode),
                CatalogBootstrap.PROVIDER_CODE, competitionCode, approvedId, seasonExternalId, seasonExternalId);
        if (found.isEmpty()) throw new ImportValidationException("Approved competition or requested season reference is missing.");
        if (found.size() != 1) throw new ImportValidationException("The selected competition does not resolve to exactly one season.");

        ImportScope scope = found.get(0);
        if (scope.seasonStart() == null || scope.seasonEnd() == null) {
            throw new ImportValidationException("The selected season has no complete date range.");
        }
        if (!approvedId.equals(scope.competitionExternalId())) {
            throw new ImportValidationException("The competition provider reference conflicts with the approved mapping.");
        }
        LocalDate from = requestedFrom == null ? scope.seasonStart() : max(requestedFrom, scope.seasonStart());
        LocalDate to = requestedTo == null ? scope.seasonEnd() : min(requestedTo, scope.seasonEnd());
        if (from.isAfter(to)) throw new ImportValidationException("The requested date range does not overlap the selected season.");
        return new ImportScope(scope.providerId(), scope.sportId(), scope.competitionId(),
                scope.competitionExternalId(), scope.seasonId(), scope.seasonExternalId(),
                scope.seasonStart(), scope.seasonEnd(), from, to, scope.competitionCode());
    }

    public ResolvedFixture resolveFixture(ImportScope scope, Match match) {
        if (match == null || match.providerId() <= 0 || match.utcDate() == null
                || match.providerStatus() == null || match.providerStatus().isBlank()
                || match.homeTeam() == null || match.awayTeam() == null) {
            throw new ImportValidationException("Provider fixture is missing required identity, date, status, or participants.");
        }
        if (match.competitionId() != null && match.competitionId() != Long.parseLong(scope.competitionExternalId())) {
            throw new ImportValidationException("Provider fixture competition does not match the requested competition.");
        }
        if (match.seasonId() != null && match.seasonId() != Long.parseLong(scope.seasonExternalId())) {
            throw new ImportValidationException("Provider fixture season does not match the requested season.");
        }
        LocalDate matchDate = match.utcDate().toLocalDate();
        if (matchDate.isBefore(scope.dateFrom()) || matchDate.isAfter(scope.dateTo())) {
            throw new ImportValidationException("Provider fixture falls outside the requested date range.");
        }
        UUID home = resolveTeam(scope, match.homeTeam().providerId());
        UUID away = resolveTeam(scope, match.awayTeam().providerId());
        if (home.equals(away)) throw new ImportValidationException("Provider fixture resolves both participants to the same team.");
        return new ResolvedFixture(scope, match, home, away);
    }

    public Assessment assess(ResolvedFixture fixture) {
        ExistingEvent existing;
        try {
            existing = Objects.requireNonNull(jdbc.queryForObject("SELECT er.id AS event_ref_id, er.event_id, er.external_status, "
                    + "e.sport_id, e.competition_id, e.season_id, e.scheduled_at, e.status, e.round_name, "
                    + "e.matchday, e.last_updated_at FROM integration.event_refs er "
                    + "JOIN events.sport_events e ON e.id = er.event_id "
                    + "WHERE er.provider_id = ? AND er.external_id = ?",
                    (rs, row) -> new ExistingEvent(rs.getObject("event_ref_id", UUID.class),
                            rs.getObject("event_id", UUID.class), rs.getString("external_status"),
                            rs.getObject("sport_id", UUID.class), rs.getObject("competition_id", UUID.class),
                            rs.getObject("season_id", UUID.class), rs.getObject("scheduled_at", OffsetDateTime.class),
                            rs.getString("status"), rs.getString("round_name"), rs.getObject("matchday", Integer.class),
                            rs.getObject("last_updated_at", OffsetDateTime.class)),
                    fixture.scope().providerId(), Long.toString(fixture.match().providerId())),
                    "Existing event reference query must return a row when mapped.");
        } catch (EmptyResultDataAccessException missing) {
            return new Assessment(Outcome.INSERTED, null);
        }

        List<ExistingParticipant> participants = jdbc.query("SELECT entity_id, entity_type, participant_order, "
                + "is_home, final_score, is_winner FROM events.event_participants WHERE event_id = ? ORDER BY participant_order",
                (rs, row) -> new ExistingParticipant(rs.getObject("entity_id", UUID.class), rs.getString("entity_type"),
                        rs.getObject("participant_order", Integer.class), (Boolean) rs.getObject("is_home"),
                        rs.getBigDecimal("final_score"), (Boolean) rs.getObject("is_winner")), existing.eventId());
        if (!java.util.Objects.equals(existing.sportId(), fixture.scope().sportId())
                || !java.util.Objects.equals(existing.competitionId(), fixture.scope().competitionId())
                || !java.util.Objects.equals(existing.seasonId(), fixture.scope().seasonId())
                || participants.size() != 2
                || !participantMatches(participants.get(0), fixture.homeEntityId(), true, 0)
                || !participantMatches(participants.get(1), fixture.awayEntityId(), false, 1)) {
            return new Assessment(Outcome.CONFLICT, existing.eventId());
        }
        Match match = fixture.match();
        if (match.lastUpdated() != null && existing.lastUpdatedAt() != null
                && match.lastUpdated().isBefore(existing.lastUpdatedAt())) {
            return new Assessment(Outcome.UNCHANGED, existing.eventId());
        }
        boolean changed = !java.util.Objects.equals(existing.scheduledAt(), match.utcDate())
                || !existing.status().equals(FixtureStatusMapper.toCanonical(match.providerStatus()))
                || (match.stage() != null && !match.stage().equals(existing.roundName()))
                || (match.matchday() != null && !match.matchday().equals(existing.matchday()))
                || !match.providerStatus().equals(existing.externalStatus())
                || scoresChanged(participants, fixture);
        return new Assessment(changed ? Outcome.UPDATED : Outcome.UNCHANGED, existing.eventId());
    }

    public Assessment persist(ResolvedFixture fixture) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                statement -> statement.setString(1,
                        "boxscore.fixture:" + fixture.scope().providerId() + ":" + fixture.match().providerId()),
                (org.springframework.jdbc.core.RowCallbackHandler) result -> result.getObject(1));
        Assessment assessment = assess(fixture);
        if (assessment.outcome() == Outcome.CONFLICT || assessment.outcome() == Outcome.UNCHANGED) return assessment;
        if (assessment.outcome() == Outcome.INSERTED) {
            insert(fixture);
            return assessment;
        }
        update(fixture, assessment.eventId());
        return assessment;
    }

    private UUID resolveTeam(ImportScope scope, long providerTeamId) {
        try {
            return jdbc.queryForObject("SELECT er.entity_id FROM integration.entity_refs er "
                    + "JOIN catalog.sport_entities se ON se.id = er.entity_id "
                    + "JOIN catalog.teams t ON t.entity_id = se.id AND t.sport_id = se.sport_id "
                    + "WHERE er.provider_id = ? AND er.external_id = ? AND se.sport_id = ? "
                    + "AND se.entity_type = 'TEAM' AND t.entity_type = 'TEAM'",
                    UUID.class, scope.providerId(), Long.toString(providerTeamId), scope.sportId());
        } catch (EmptyResultDataAccessException missing) {
            throw new UnresolvedReferenceException("A provider team reference is missing or belongs to another sport.");
        }
    }

    private void insert(ResolvedFixture fixture) {
        Match match = fixture.match();
        UUID eventId = jdbc.queryForObject("INSERT INTO events.sport_events "
                + "(sport_id, competition_id, season_id, event_type, round_name, matchday, scheduled_at, status, last_updated_at) "
                + "VALUES (?, ?, ?, 'MATCH', ?, ?, ?, ?, ?) RETURNING id", UUID.class,
                fixture.scope().sportId(), fixture.scope().competitionId(), fixture.scope().seasonId(),
                match.stage(), match.matchday(), match.utcDate(), FixtureStatusMapper.toCanonical(match.providerStatus()),
                match.lastUpdated());
        jdbc.update("INSERT INTO events.event_participants "
                + "(event_id, sport_id, entity_id, entity_type, participant_role, participant_order, is_home, final_score, is_winner) "
                + "VALUES (?, ?, ?, 'TEAM', 'COMPETITOR', 0, TRUE, ?, ?), (?, ?, ?, 'TEAM', 'COMPETITOR', 1, FALSE, ?, ?)",
                eventId, fixture.scope().sportId(), fixture.homeEntityId(), score(match, true), winner(match, true),
                eventId, fixture.scope().sportId(), fixture.awayEntityId(), score(match, false), winner(match, false));
        jdbc.update("INSERT INTO integration.event_refs (provider_id, event_id, external_id, external_status, last_synced_at) "
                + "VALUES (?, ?, ?, ?, clock_timestamp())", fixture.scope().providerId(), eventId,
                Long.toString(match.providerId()), match.providerStatus());
    }

    private void update(ResolvedFixture fixture, UUID eventId) {
        Match match = fixture.match();
        jdbc.update("UPDATE events.sport_events SET scheduled_at = ?, status = ?, round_name = COALESCE(?, round_name), "
                + "matchday = COALESCE(?, matchday), last_updated_at = COALESCE(?, last_updated_at) WHERE id = ?",
                match.utcDate(), FixtureStatusMapper.toCanonical(match.providerStatus()), match.stage(),
                match.matchday(), match.lastUpdated(), eventId);
        if (match.fullTime() != null && match.fullTime().home() != null && match.fullTime().away() != null) {
            jdbc.update("UPDATE events.event_participants SET final_score = ?, is_winner = ? "
                    + "WHERE event_id = ? AND is_home = TRUE", score(match, true), winner(match, true), eventId);
            jdbc.update("UPDATE events.event_participants SET final_score = ?, is_winner = ? "
                    + "WHERE event_id = ? AND is_home = FALSE", score(match, false), winner(match, false), eventId);
        }
        jdbc.update("UPDATE integration.event_refs SET external_status = ?, last_synced_at = clock_timestamp() "
                + "WHERE provider_id = ? AND external_id = ?", match.providerStatus(), fixture.scope().providerId(),
                Long.toString(match.providerId()));
    }

    private static boolean participantMatches(ExistingParticipant participant, UUID expectedId,
            boolean home, int order) {
        return participant.entityId().equals(expectedId) && "TEAM".equals(participant.entityType())
                && Integer.valueOf(order).equals(participant.participantOrder())
                && Boolean.valueOf(home).equals(participant.isHome());
    }

    private static boolean scoresChanged(List<ExistingParticipant> participants, ResolvedFixture fixture) {
        Match match = fixture.match();
        if (match.fullTime() == null || match.fullTime().home() == null || match.fullTime().away() == null) return false;
        return !equalScore(participants.get(0).finalScore(), match.fullTime().home())
                || !equalScore(participants.get(1).finalScore(), match.fullTime().away())
                || !java.util.Objects.equals(participants.get(0).isWinner(), winner(match, true))
                || !java.util.Objects.equals(participants.get(1).isWinner(), winner(match, false));
    }

    private static boolean equalScore(BigDecimal existing, Integer expected) {
        return existing != null && existing.compareTo(BigDecimal.valueOf(expected)) == 0;
    }

    private static BigDecimal score(Match match, boolean home) {
        if (match.fullTime() == null) return null;
        Integer value = home ? match.fullTime().home() : match.fullTime().away();
        return value == null ? null : BigDecimal.valueOf(value);
    }

    private static Boolean winner(Match match, boolean home) {
        if (match.fullTime() == null || match.fullTime().home() == null || match.fullTime().away() == null) return null;
        return home ? match.fullTime().home() > match.fullTime().away()
                : match.fullTime().away() > match.fullTime().home();
    }

    private static LocalDate max(LocalDate first, LocalDate second) { return first.isAfter(second) ? first : second; }
    private static LocalDate min(LocalDate first, LocalDate second) { return first.isBefore(second) ? first : second; }

    public record ImportScope(UUID providerId, UUID sportId, UUID competitionId, String competitionExternalId,
            UUID seasonId, String seasonExternalId, LocalDate seasonStart, LocalDate seasonEnd,
            LocalDate dateFrom, LocalDate dateTo, String competitionCode) { }
    public record ResolvedFixture(ImportScope scope, Match match, UUID homeEntityId, UUID awayEntityId) { }
    public record Assessment(Outcome outcome, UUID eventId) { }
    public enum Outcome { INSERTED, UPDATED, UNCHANGED, CONFLICT }

    private record ExistingEvent(UUID eventRefId, UUID eventId, String externalStatus, UUID sportId,
            UUID competitionId, UUID seasonId, OffsetDateTime scheduledAt, String status,
            String roundName, Integer matchday, OffsetDateTime lastUpdatedAt) { }
    private record ExistingParticipant(UUID entityId, String entityType, Integer participantOrder,
            Boolean isHome, BigDecimal finalScore, Boolean isWinner) { }

    public static class ImportValidationException extends IllegalArgumentException {
        public ImportValidationException(String message) { super(message); }
    }
    public static class UnresolvedReferenceException extends IllegalStateException {
        public UnresolvedReferenceException(String message) { super(message); }
    }
}
