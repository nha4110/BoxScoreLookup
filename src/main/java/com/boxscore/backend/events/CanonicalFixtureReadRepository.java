package com.boxscore.backend.events;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Read-only query repository for canonical V4 fixtures and participants. */
@Repository
public class CanonicalFixtureReadRepository {

    public record TeamSummary(UUID id, String name, String shortName, String abbreviation, BigDecimal score) {}

    public record FixtureSummary(
            UUID id,
            OffsetDateTime scheduledAt,
            String status,
            String roundName,
            Integer matchday,
            String competitionCode,
            String competitionName,
            String seasonName,
            TeamSummary homeTeam,
            TeamSummary awayTeam) {}

    private final JdbcTemplate jdbc;

    public CanonicalFixtureReadRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<FixtureSummary> findFixtures(String competitionCode, String seasonFilter) {
        String sql = """
                SELECT fixture_id, scheduled_at, status, round_name, matchday,
                       competition_code, competition_name, season_name,
                       home_team_id, home_team_name, home_team_short_name,
                       home_team_abbreviation, home_score,
                       away_team_id, away_team_name, away_team_short_name,
                       away_team_abbreviation, away_score
                FROM events.v_fixtures f
                WHERE f.competition_code = ?
                  AND (
                      (CAST(? AS TEXT) IS NULL AND EXISTS (
                          SELECT 1 FROM catalog.seasons s
                          WHERE s.id = f.season_id AND s.is_current IS TRUE
                      ))
                      OR (CAST(? AS TEXT) IS NOT NULL AND (
                          f.season_name = ?
                          OR EXISTS (
                              SELECT 1 FROM integration.season_refs sr
                              WHERE sr.season_id = f.season_id
                                AND sr.external_id = ?
                          )
                      ))
                  )
                ORDER BY f.scheduled_at ASC NULLS LAST, f.fixture_id ASC
                """;
        return jdbc.query(sql, (rs, rowNum) -> new FixtureSummary(
                rs.getObject("fixture_id", UUID.class),
                rs.getObject("scheduled_at", OffsetDateTime.class),
                rs.getString("status"),
                rs.getString("round_name"),
                rs.getObject("matchday", Integer.class),
                rs.getString("competition_code"),
                rs.getString("competition_name"),
                rs.getString("season_name"),
                new TeamSummary(
                        rs.getObject("home_team_id", UUID.class),
                        rs.getString("home_team_name"),
                        rs.getString("home_team_short_name"),
                        rs.getString("home_team_abbreviation"),
                        rs.getBigDecimal("home_score")),
                new TeamSummary(
                        rs.getObject("away_team_id", UUID.class),
                        rs.getString("away_team_name"),
                        rs.getString("away_team_short_name"),
                        rs.getString("away_team_abbreviation"),
                        rs.getBigDecimal("away_score"))),
                competitionCode, seasonFilter, seasonFilter, seasonFilter, seasonFilter);
    }
}
