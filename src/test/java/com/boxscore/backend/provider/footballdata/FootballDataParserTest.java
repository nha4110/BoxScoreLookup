package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

class FootballDataParserTest {
    private FootballDataParser parser;

    @BeforeEach void setUp() { parser = new FootballDataParser(new ObjectMapper().findAndRegisterModules()); }

    @Test void parsesAllSixProviderResourcesToTypedAndNormalizedValues() throws Exception {
        var standings = parser.parseStandings(fixture("standings.json"));
        assertThat((java.util.List<?>) standings.normalized()).hasSize(1);
        assertThat(((java.util.List<?>) standings.normalized()).get(0).toString()).contains("providerId=57");
        assertThat(parser.parseCompetitionMatches(fixture("competition-matches.json")).normalized().toString())
                .contains("providerId=12345");
        var match = parser.parseMatch(fixture("match.json"));
        assertThat(match.normalized().providerId()).isEqualTo(12345L);
        assertThat(match.normalized().fullTime().home()).isEqualTo(2);
        assertThat(parser.parseTeam(fixture("team.json")).normalized().providerId()).isEqualTo(57L);
        assertThat((java.util.List<?>) parser.parseTeamMatches(fixture("team-matches.json")).normalized()).isEmpty();
        assertThat(parser.parseTeamSearch(fixture("team-search.json")).normalized().toString()).contains("providerId=57");
    }

    @Test void preservesNullAndZeroAsDifferentValues() throws Exception {
        var envelope = parser.parseCompetitionMatches(fixture("competition-matches.json"));
        assertThat(envelope.normalized().toString()).contains("fullTime=Score[home=null, away=null]");
        var standing = parser.parseStandings(fixture("standings.json"));
        assertThat(standing.normalized().toString()).contains("played=0").contains("points=0");
    }

    @Test void acceptsUnknownOptionalFieldsButRejectsMalformedRequiredIdentities() throws Exception {
        assertThat(parser.parseTeam(fixture("team.json").replace("\"id\":57", "\"id\":999999"))
                .normalized().providerId()).isEqualTo(999999L);
        assertThatThrownBy(() -> parser.parseMatch("{not-json"))
                .isInstanceOf(FootballDataError.class)
                .extracting(error -> ((FootballDataError) error).kind())
                .isEqualTo(FootballDataError.Kind.MALFORMED_RESPONSE);
        assertThatThrownBy(() -> parser.parseMatch("{\"id\":1}"))
                .isInstanceOf(FootballDataError.class);
        assertThat(parser.parseTeam("{\"id\":57,\"name\":\"Arsenal\"}").normalized().venue()).isNull();
        assertThat(parser.parseTeamSearch("{\"teams\":[]}").normalized()).isEqualTo(java.util.List.of());
    }

    @Test void rejectsMatchEntriesWithMissingProviderOrParticipantIds() {
        assertThatThrownBy(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"homeTeam\":{\"id\":57},\"awayTeam\":{\"id\":65}}]}"))
                .isInstanceOf(FootballDataError.class)
                .extracting(error -> ((FootballDataError) error).kind())
                .isEqualTo(FootballDataError.Kind.MALFORMED_RESPONSE);
        assertThatThrownBy(() -> parser.parseMatch(
                "{\"id\":1,\"homeTeam\":{},\"awayTeam\":{\"id\":65}}"))
                .isInstanceOf(FootballDataError.class)
                .extracting(error -> ((FootballDataError) error).kind())
                .isEqualTo(FootballDataError.Kind.MALFORMED_RESPONSE);
    }

    @Test void rejectsNullAndIncompleteTeamDetails() {
        assertMalformed(() -> parser.parseTeam("null"));
        assertMalformed(() -> parser.parseTeam("{\"name\":\"Team\"}"));
        assertMalformed(() -> parser.parseTeam("{\"id\":2}"));
        assertMalformed(() -> parser.parseTeam("{\"id\":2,\"name\":\"  \"}"));
    }

    @Test void validatesTeamSearchCollectionAndEntriesButAllowsEmptyCollection() {
        assertMalformed(() -> parser.parseTeamSearch("{}"));
        assertThat(parser.parseTeamSearch("{\"teams\":[]}").normalized()).isEqualTo(java.util.List.of());
        assertMalformed(() -> parser.parseTeamSearch("{\"teams\":[null]}"));
        assertMalformed(() -> parser.parseTeamSearch("{\"teams\":[{\"name\":\"Team\"}]}"));
        assertMalformed(() -> parser.parseTeamSearch("{\"teams\":[{\"id\":2}]}"));
    }

    @Test void validatesStandingsStructureAndRowsButAllowsNullTables() {
        assertMalformed(() -> parser.parseStandings("{\"standings\":[]}"));
        assertMalformed(() -> parser.parseStandings("{\"competition\":{},\"standings\":[]}"));
        assertMalformed(() -> parser.parseStandings("{\"competition\":{\"id\":2021}}"));
        assertMalformed(() -> parser.parseStandings("{\"competition\":{\"id\":2021},\"standings\":[null]}"));
        assertMalformed(() -> parser.parseStandings(
                "{\"competition\":{\"id\":2021},\"standings\":[{\"table\":[null]}]}"));
        assertMalformed(() -> parser.parseStandings(
                "{\"competition\":{\"id\":2021},\"standings\":[{\"table\":[{}]}]}"));

        var result = parser.parseStandings(
                "{\"competition\":{\"id\":2021},\"standings\":[{\"table\":null}]} ");
        assertThat(result.normalized()).isEqualTo(java.util.List.of());
    }

    @Test void rejectsNullOrIncompleteMatchesAndParticipants() {
        assertMalformed(() -> parser.parseCompetitionMatches("{\"matches\":[null]}"));
        assertMalformed(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"homeTeam\":{\"id\":57},\"awayTeam\":{\"id\":65}}]}"));
        assertMalformed(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"id\":1,\"homeTeam\":null,\"awayTeam\":{\"id\":65}}]}"));
        assertMalformed(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"id\":1,\"homeTeam\":{},\"awayTeam\":{\"id\":65}}]}"));
        assertMalformed(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"id\":1,\"homeTeam\":{\"id\":57},\"awayTeam\":null}]}"));
        assertMalformed(() -> parser.parseCompetitionMatches(
                "{\"matches\":[{\"id\":1,\"homeTeam\":{\"id\":57},\"awayTeam\":{}}]}"));
    }

    private static void assertMalformed(Runnable parse) {
        assertThatThrownBy(parse::run)
                .isInstanceOf(FootballDataError.class)
                .extracting(error -> ((FootballDataError) error).kind())
                .isEqualTo(FootballDataError.Kind.MALFORMED_RESPONSE);
    }

    private static String fixture(String name) throws IOException {
        return new String(new ClassPathResource("provider/footballdata/" + name).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
    }
}
