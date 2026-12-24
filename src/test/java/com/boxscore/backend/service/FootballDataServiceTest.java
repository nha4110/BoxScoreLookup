package com.boxscore.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Objects;

import com.boxscore.backend.provider.footballdata.FootballDataClient;
import com.boxscore.backend.provider.footballdata.FootballDataParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FootballDataServiceTest {
    private FootballDataClient client;
    private FootballDataService service;

    @BeforeEach void setUp() {
        client = mock(FootballDataClient.class);
        service = new FootballDataService(client, new FootballDataParser(new ObjectMapper().findAndRegisterModules()), new ObjectMapper());
    }

    @Test void preservesProviderShapedSuccessBodiesForAllSixResources() throws Exception {
        when(client.getCompetitionStandings("PL")).thenReturn("{\"competition\":{\"id\":2021},\"standings\":[]}");
        when(client.getCompetitionMatches("PL", null, null)).thenReturn("{\"matches\":[]}");
        when(client.getMatch(1)).thenReturn("{\"id\":1,\"homeTeam\":{\"id\":2},\"awayTeam\":{\"id\":3}}");
        when(client.getTeam(2)).thenReturn("{\"id\":2,\"name\":\"Team\"}");
        when(client.getTeamMatches(2)).thenReturn("{\"matches\":[]}");
        when(client.getTeams("Team")).thenReturn("{\"teams\":[{\"id\":2,\"name\":\"Team\"}]}");

        assertThat(Objects.requireNonNull(service.getCompetitionStandings("PL").getBody()).path("competition").path("id").asLong()).isEqualTo(2021L);
        assertThat(Objects.requireNonNull(service.getCompetitionMatches("PL", null, null).getBody()).path("matches").isArray()).isTrue();
        assertThat(Objects.requireNonNull(service.getMatch(1).getBody()).path("id").asLong()).isEqualTo(1L);
        assertThat(Objects.requireNonNull(service.getTeam(2).getBody()).path("name").asText()).isEqualTo("Team");
        assertThat(Objects.requireNonNull(service.getTeamMatches(2).getBody()).path("matches").isArray()).isTrue();
        assertThat(Objects.requireNonNull(service.getTeams("Team").getBody()).path("teams").get(0).path("id").asLong()).isEqualTo(2L);
    }

    @Test void preservesUnknownProviderFieldsInSuccessfulProxyBody() throws Exception {
        when(client.getTeam(2)).thenReturn("{\"id\":2,\"name\":\"Team\",\"providerExtension\":{\"value\":\"kept\"}}");

        assertThat(Objects.requireNonNull(service.getTeam(2).getBody()).path("providerExtension").path("value").asText())
                .isEqualTo("kept");
    }
}
