package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;

import org.junit.jupiter.api.Test;

class FootballDataErrorHandlerTest {
    private final FootballDataErrorHandler handler = new FootballDataErrorHandler();

    @Test
    void applicationQuotaExhaustionMapsTo429WithRetryAfter() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.APPLICATION_RATE_LIMIT,
                429, "quota exhausted", null, 17L));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("17");
        assertThat(response.getBody()).containsEntry("error", "APPLICATION_RATE_LIMIT");
    }

    @Test
    void providerRateLimitRemainsDistinctAndMapsTo429() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.RATE_LIMIT,
                429, "provider quota exhausted", null, 23L));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("23");
        assertThat(response.getBody()).containsEntry("error", "RATE_LIMIT");
    }

    @Test
    void sharedInfrastructureFailureMapsToSanitized503() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.LIMITER_UNAVAILABLE,
                503, "capacity unavailable", new IllegalStateException("database internals")));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        var body = Objects.requireNonNull(response.getBody(), "error response body");
        assertThat(body).containsEntry("error", "LIMITER_UNAVAILABLE");
        assertThat(body.get("message")).doesNotContain("database internals");
    }
}
