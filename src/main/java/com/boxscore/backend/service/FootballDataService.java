package com.boxscore.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import com.boxscore.backend.provider.footballdata.FootballDataClient;
import com.boxscore.backend.provider.footballdata.FootballDataParser;

@Service
public class FootballDataService {

    private final FootballDataClient client;
    private final FootballDataParser parser;
    private final ObjectMapper objectMapper;

    public FootballDataService(
            FootballDataClient client,
            FootballDataParser parser,
            ObjectMapper objectMapper) {
        this.client = client;
        this.parser = parser;
        this.objectMapper = objectMapper;
    }

    public ResponseEntity<JsonNode> getCompetitionStandings(String code) {
        return proxy(client.getCompetitionStandings(code), parser::parseStandings);
    }

    public ResponseEntity<JsonNode> getCompetitionMatches(String code, String dateFrom, String dateTo) {
        return proxy(client.getCompetitionMatches(code, dateFrom, dateTo), parser::parseCompetitionMatches);
    }

    public ResponseEntity<JsonNode> getMatch(long matchId) {
        return proxy(client.getMatch(matchId), parser::parseMatch);
    }

    public ResponseEntity<JsonNode> getTeam(long teamId) {
        return proxy(client.getTeam(teamId), parser::parseTeam);
    }

    public ResponseEntity<JsonNode> getTeamMatches(long teamId) {
        return proxy(client.getTeamMatches(teamId), parser::parseTeamMatches);
    }

    public ResponseEntity<JsonNode> getTeams(String name) {
        return proxy(client.getTeams(name), parser::parseTeamSearch);
    }

    private ResponseEntity<JsonNode> proxy(String json, java.util.function.Function<String, Object> parse) {
        parse.apply(json);
        try {
            return ResponseEntity.ok(objectMapper.readTree(json));
        } catch (JsonProcessingException exception) {
            throw new com.boxscore.backend.provider.footballdata.FootballDataError(
                    com.boxscore.backend.provider.footballdata.FootballDataError.Kind.MALFORMED_RESPONSE,
                    502, "Provider response is not valid JSON.", exception);
        }
    }
}
