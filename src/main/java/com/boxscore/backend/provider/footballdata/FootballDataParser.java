package com.boxscore.backend.provider.footballdata;

import java.io.IOException;
import java.util.List;

import com.boxscore.backend.provider.footballdata.FootballDataDtos.CompetitionEnvelope;
import com.boxscore.backend.provider.footballdata.FootballDataDtos.Match;
import com.boxscore.backend.provider.footballdata.FootballDataDtos.MatchEnvelope;
import com.boxscore.backend.provider.footballdata.FootballDataDtos.Team;
import com.boxscore.backend.provider.footballdata.FootballDataDtos.TeamSearchEnvelope;
import com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class FootballDataParser {
    private final ObjectMapper mapper;

    public FootballDataParser(ObjectMapper mapper) { this.mapper = mapper; }

    public JsonResult parseStandings(String json) {
        CompetitionEnvelope envelope = read(json, CompetitionEnvelope.class);
        if (envelope.competition() == null || envelope.competition().id() == null || envelope.standings() == null) {
            throw malformed("Standings response is missing required competition or standings data.");
        }
        var rows = envelope.standings().stream()
                .filter(standing -> standing.table() != null)
                .flatMap(standing -> standing.table().stream())
                .map(row -> new FootballDataNormalized.StandingRow(row.position(), normalize(row.team()),
                        row.playedGames(), row.won(), row.draw(), row.lost(), row.points(), row.goalsFor(),
                        row.goalsAgainst(), row.goalDifference(), row.form()))
                .toList();
        return new JsonResult(envelope, List.copyOf(rows));
    }

    public JsonResult parseCompetitionMatches(String json) {
        MatchEnvelope envelope = read(json, MatchEnvelope.class);
        if (envelope.matches() == null) throw malformed("Competition matches response is missing matches.");
        return new JsonResult(envelope, normalizeMatches(envelope.matches()));
    }

    public MatchResult parseMatch(String json) {
        Match match = read(json, Match.class);
        if (match.id() == null || match.homeTeam() == null || match.awayTeam() == null) {
            throw malformed("Match response is missing its provider ID or participants.");
        }
        return new MatchResult(match, normalize(match));
    }

    public TeamResult parseTeam(String json) {
        Team team = read(json, Team.class);
        if (team.id() == null || team.name() == null || team.name().isBlank()) {
            throw malformed("Team response is missing its provider ID or name.");
        }
        return new TeamResult(team, normalize(team));
    }

    public JsonResult parseTeamMatches(String json) {
        MatchEnvelope envelope = read(json, MatchEnvelope.class);
        if (envelope.matches() == null) throw malformed("Team matches response is missing matches.");
        return new JsonResult(envelope, normalizeMatches(envelope.matches()));
    }

    public JsonResult parseTeamSearch(String json) {
        TeamSearchEnvelope envelope = read(json, TeamSearchEnvelope.class);
        if (envelope.teams() == null) throw malformed("Team search response is missing teams.");
        for (Team team : envelope.teams()) {
            if (team.id() == null || team.name() == null || team.name().isBlank()) {
                throw malformed("Team search contains an invalid team identity.");
            }
        }
        return new JsonResult(envelope, envelope.teams().stream().map(FootballDataParser::normalize).toList());
    }

    private List<FootballDataNormalized.Match> normalizeMatches(List<Match> matches) {
        return matches.stream().filter(match -> match.id() != null).map(FootballDataParser::normalize).toList();
    }

    private <T> T read(String json, Class<T> type) {
        try { return mapper.readValue(json, type); }
        catch (IOException exception) { throw malformed("Provider response is not valid JSON for the expected resource.", exception); }
    }

    private static FootballDataNormalized.Match normalize(Match match) {
        var score = match.score();
        return new FootballDataNormalized.Match(match.id(), match.utcDate(), match.status(), match.stage(), match.group(),
                match.matchday(), match.competition() == null ? null : match.competition().id(),
                match.season() == null ? null : match.season().id(), normalize(match.homeTeam()),
                normalize(match.awayTeam()), score == null || score.fullTime() == null ? null
                        : new FootballDataNormalized.Score(score.fullTime().home(), score.fullTime().away()),
                score == null || score.halfTime() == null ? null
                        : new FootballDataNormalized.Score(score.halfTime().home(), score.halfTime().away()),
                score == null ? null : score.winner(),
                match.referees() == null ? List.of() : match.referees().stream().map(FootballDataDtos.Referee::name).toList(),
                match.lastUpdated());
    }

    private static FootballDataNormalized.Team normalize(Team team) {
        if (team == null || team.id() == null) throw malformed("Provider team identity is missing.");
        return new FootballDataNormalized.Team(team.id(), team.name(), team.shortName(), team.tla(), team.crest(),
                team.area() == null ? null : team.area().name(), team.venue(), team.founded(), team.website());
    }

    private static FootballDataError malformed(String message) { return malformed(message, null); }
    private static FootballDataError malformed(String message, Throwable cause) {
        return new FootballDataError(FootballDataError.Kind.MALFORMED_RESPONSE, 502, message, cause);
    }

    public record JsonResult(Object providerPayload, Object normalized) { }
    public record MatchResult(Match providerPayload, FootballDataNormalized.Match normalized) { }
    public record TeamResult(Team providerPayload, FootballDataNormalized.Team normalized) { }
}
