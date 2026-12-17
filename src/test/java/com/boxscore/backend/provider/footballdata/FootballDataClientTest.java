package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class FootballDataClientTest {
    @Test void usesConfiguredBaseUrlAuthHeaderAndOptionalQueryParameters() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/provider/v4").build(), "test-secret-never-logged");
        AtomicReference<String> uri = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        server.expect(request -> {
            uri.set(request.getURI().toString());
            auth.set(request.getHeaders().getFirst("X-Auth-Token"));
            assertThat(request.getURI().getPath()).isEqualTo("/provider/v4/competitions/PL/matches");
            assertThat(request.getURI().getQuery()).contains("dateFrom=2025-08-01").contains("dateTo=2026-05-31");
        }).andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess("{}",
                org.springframework.http.MediaType.APPLICATION_JSON));

        assertThat(client.getCompetitionMatches("PL", "2025-08-01", "2026-05-31")).isEqualTo("{}");
        server.verify();
        assertThat(uri.get()).contains("/provider/v4/");
        assertThat(auth.get()).isEqualTo("test-secret-never-logged");
    }

    @Test void mapsAuthenticationEntitlementRateLimitAndUpstreamErrorsSeparately() {
        assertError(401, FootballDataError.Kind.AUTHENTICATION);
        assertError(403, FootballDataError.Kind.ENTITLEMENT);
        assertError(429, FootballDataError.Kind.RATE_LIMIT);
        assertError(503, FootballDataError.Kind.UPSTREAM);
    }

    @Test void reportsMissingCredentialWithoutEchoingAnythingSensitive() {
        var client = new FootballDataClient(RestClient.builder().build(), "");
        assertThatThrownBy(() -> client.getTeam(57))
                .isInstanceOf(FootballDataError.class)
                .hasMessageContaining("not configured")
                .hasMessageNotContaining("secret");
    }

    @Test void classifiesNetworkErrorsWithoutLoggingRequestCredentials() {
        var client = new FootballDataClient(RestClient.builder().baseUrl("http://127.0.0.1:1").build(), "sample-secret");
        assertThatThrownBy(() -> client.getTeam(1))
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> {
                    assertThat(((FootballDataError) error).kind()).isEqualTo(FootballDataError.Kind.NETWORK);
                    assertThat(error.getMessage()).doesNotContain("sample-secret");
                });
    }

    private static void assertError(int status, FootballDataError.Kind kind) {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "sample-secret");
        server.expect(request -> { }).andRespond(org.springframework.test.web.client.response.MockRestResponseCreators
                .withStatus(HttpStatus.valueOf(status)).body("provider body containing sample-secret"));
        assertThatThrownBy(() -> client.getTeam(1))
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> {
                    var providerError = (FootballDataError) error;
                    assertThat(providerError.kind()).isEqualTo(kind);
                    assertThat(providerError.statusCode()).isEqualTo(status);
                    assertThat(providerError.getMessage()).doesNotContain("sample-secret", "provider body");
                });
        server.verify();
    }
}
