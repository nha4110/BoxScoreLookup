package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.web.client.RestClient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;

class FootballDataClientTest {
    @Test void usesConfiguredBaseUrlAuthHeaderAndOptionalQueryParameters() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var limiter = mock(FootballDataRateLimiter.class);
        var client = new FootballDataClient(builder.baseUrl("http://localhost/provider/v4").build(), "test-secret-never-logged", limiter);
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
        org.mockito.Mockito.verify(limiter).acquire();
    }

    @Test void mapsAuthenticationEntitlementRateLimitAndUpstreamErrorsSeparately() {
        assertError(401, FootballDataError.Kind.AUTHENTICATION);
        assertError(403, FootballDataError.Kind.ENTITLEMENT);
        assertError(429, FootballDataError.Kind.RATE_LIMIT);
        assertError(503, FootballDataError.Kind.UPSTREAM);
    }

    @Test void reportsMissingCredentialWithoutEchoingAnythingSensitive() {
        var client = client(RestClient.builder().build(), "");
        assertThatThrownBy(() -> client.getTeam(57))
                .isInstanceOf(FootballDataError.class)
                .hasMessageContaining("not configured")
                .hasMessageNotContaining("secret");
    }

    @Test void classifiesNetworkErrorsWithoutLoggingRequestCredentials() {
        var client = client(RestClient.builder().baseUrl("http://127.0.0.1:1").build(), "sample-secret");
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
        var client = client(builder.baseUrl("http://localhost/v4").build(), "sample-secret");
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

    @Test void localQuotaRejectionNeverReachesHttpClient() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var limiter = mock(FootballDataRateLimiter.class);
        doThrow(new FootballDataError(FootballDataError.Kind.APPLICATION_RATE_LIMIT, 429,
                "budget exhausted", null, 12L)).when(limiter).acquire();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-secret", limiter);

        assertThatThrownBy(() -> client.getTeam(1))
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> assertThat(((FootballDataError) error).kind())
                        .isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT));
        server.verify();
    }

    @Test void provider429ExposesDocumentedResetAndIsNotRetried() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-secret",
                mock(FootballDataRateLimiter.class));
        server.expect(org.springframework.test.web.client.ExpectedCount.once(), request -> { })
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withStatus(HttpStatus.TOO_MANY_REQUESTS)
                        .header("X-RequestCounter-Reset", "23")
                        .body("private provider body"));

        assertThatThrownBy(() -> client.getTeam(1))
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> {
                    var providerError = (FootballDataError) error;
                    assertThat(providerError.kind()).isEqualTo(FootballDataError.Kind.RATE_LIMIT);
                    assertThat(providerError.retryAfterSeconds()).isEqualTo(23L);
                    assertThat(providerError.getMessage()).doesNotContain("private provider body", "test-secret");
                });
        server.verify();
    }

    @Test void limiterInfrastructureFailureIsAControlledUnavailableError() {
        var dataSource = new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/unavailable", "test", "test");
        var limiter = new FootballDataRateLimiter(new org.springframework.jdbc.core.JdbcTemplate(dataSource),
                new DataSourceTransactionManager(dataSource));
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-secret", limiter);

        FootballDataError error = org.junit.jupiter.api.Assertions.assertThrows(FootballDataError.class,
                () -> client.getTeam(1));
        var response = new FootballDataErrorHandler().handle(error);
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        var body = java.util.Objects.requireNonNull(response.getBody());
        assertThat(body.get("error")).isEqualTo("LIMITER_UNAVAILABLE");
        assertThat(body.get("message")).doesNotContain("127.0.0.1", "test-secret");
        server.verify();
    }

    private static FootballDataClient client(RestClient client, String key) {
        return new FootballDataClient(client, key, mock(FootballDataRateLimiter.class));
    }
}
