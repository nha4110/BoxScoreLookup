package com.boxscore.backend.provider.footballdata.normalized;

import java.time.OffsetDateTime;
import java.util.List;

/** Transport-independent values consumed by later persistence work. */
public final class FootballDataNormalized {
    private FootballDataNormalized() { }
    public record Team(long providerId, String name, String shortName, String tla, String crest,
            String areaName, String venue, Integer founded, String website) { }
    public record Score(Integer home, Integer away) { }
    public record Match(long providerId, OffsetDateTime utcDate, String providerStatus,
            String stage, String group, Integer matchday, Long competitionId, Long seasonId,
            Team homeTeam, Team awayTeam, Score fullTime, Score halfTime, String winner,
            List<String> officials, OffsetDateTime lastUpdated) { }
    public record StandingRow(Integer position, Team team, Integer played, Integer won, Integer drawn,
            Integer lost, Integer points, Integer goalsFor, Integer goalsAgainst, Integer goalDifference, String form) { }
}
