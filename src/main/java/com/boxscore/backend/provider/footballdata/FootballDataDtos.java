package com.boxscore.backend.provider.footballdata;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Provider-shaped transport DTOs for the six existing v4 proxy resources. */
public final class FootballDataDtos {
    private FootballDataDtos() { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CompetitionEnvelope(Competition competition, Season season, List<Standing> standings,
            ResultSet resultSet, List<Match> matches) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Competition(Long id, String name, String code, String type, String emblem) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Season(Long id, LocalDate startDate, LocalDate endDate, Integer currentMatchday, Winner winner) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Winner(Long id, String name, String shortName, String crest) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResultSet(Integer count, String first, String last, Integer played) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Standing(String stage, String type, String group, List<StandingRow> table) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StandingRow(Integer position, Team team, Integer playedGames, Integer won, Integer draw,
            Integer lost, Integer points, Integer goalsFor, Integer goalsAgainst, Integer goalDifference,
            String form, String status) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MatchEnvelope(ResultSet resultSet, List<Match> matches) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TeamSearchEnvelope(List<Team> teams) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Match(Long id, OffsetDateTime utcDate, String status, String stage, String group,
            Integer matchday, Competition competition, Season season, Team homeTeam, Team awayTeam,
            Score score, List<Referee> referees, OffsetDateTime lastUpdated) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Team(Long id, String name, String shortName, String tla, String crest, Area area,
            Integer founded, String venue, String website, String clubColors, String address,
            String phone, String email, String coach, List<SquadMember> squad, OffsetDateTime lastUpdated) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Area(Long id, String name, String code, String flag) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SquadMember(Long id, String name, String position, String dateOfBirth, String nationality) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Score(String winner, String duration, ScorePeriod fullTime, ScorePeriod halfTime,
            ScorePeriod regularTime, ScorePeriod extraTime, ScorePeriod penalties) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScorePeriod(Integer home, Integer away) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Referee(Long id, String name, String type, String nationality) { }
}
