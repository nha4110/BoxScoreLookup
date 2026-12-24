package com.boxscore.backend.provider.footballdata;

import java.net.URI;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

/** Provider transport only: path/query/header handling and safe error classification. */
@Component
public class FootballDataClient {
    private static final Logger log = LoggerFactory.getLogger(FootballDataClient.class);
    private final RestClient client;
    private final String apiKey;
    private final FootballDataRateLimiter rateLimiter;

    @Autowired
    public FootballDataClient(RestClient.Builder builder,
            @Value("${football.api-url:https://api.football-data.org/v4}") String baseUrl,
            @Value("${football.connect-timeout:PT3S}") java.time.Duration connectTimeout,
            @Value("${football.response-timeout:PT8S}") java.time.Duration responseTimeout,
            @Value("${FOOTBALL_API_KEY:}") String apiKey,
            FootballDataRateLimiter rateLimiter) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Objects.requireNonNull(connectTimeout, "connectTimeout"));
        requestFactory.setReadTimeout(Objects.requireNonNull(responseTimeout, "responseTimeout"));
        this.client = builder.baseUrl(Objects.requireNonNull(baseUrl, "baseUrl")).requestFactory(requestFactory).build();
        this.apiKey = apiKey;
        this.rateLimiter = rateLimiter;
        log.info("STARTUP_STAGE=football_api_initialized baseUrl={} apiKeyConfigured={}", baseUrl,
                apiKey != null && !apiKey.isBlank());
    }

    FootballDataClient(RestClient client, String apiKey, FootballDataRateLimiter rateLimiter) {
        this.client = client;
        this.apiKey = apiKey;
        this.rateLimiter = rateLimiter;
    }

    public String getCompetitionStandings(String code) { return get("/competitions/{code}/standings", Map.of(), code); }
    public String getCompetitionMatches(String code, String dateFrom, String dateTo) {
        return getCompetitionMatches(code, dateFrom, dateTo, () -> { });
    }
    /** Invokes {@code onUpstreamAttempt} after quota admission and immediately before each transport attempt. */
    public String getCompetitionMatches(String code, String dateFrom, String dateTo, Runnable onUpstreamAttempt) {
        var query = new java.util.LinkedHashMap<String, String>();
        add(query, "dateFrom", dateFrom); add(query, "dateTo", dateTo);
        return get("/competitions/{code}/matches", query, onUpstreamAttempt, code);
    }
    public String getMatch(long id) { return get("/matches/{id}", Map.of(), id); }
    public String getTeam(long id) { return get("/teams/{id}", Map.of(), id); }
    public String getTeamMatches(long id) { return get("/teams/{id}/matches", Map.of(), id); }
    public String getTeams(String name) {
        var query = new java.util.LinkedHashMap<String, String>(); add(query, "name", name);
        return get("/teams", query);
    }

    private String get(String path, Map<String, String> query, Object... variables) {
        return get(path, query, () -> { }, variables);
    }

    private String get(String path, Map<String, String> query, Runnable onUpstreamAttempt, Object... variables) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new FootballDataError(FootballDataError.Kind.AUTHENTICATION, 503,
                    "Football-Data.org credentials are not configured.", null);
        }
        try {
            var requestSpec = client.get()
                    .uri(builder -> buildUri(builder, path, query, variables))
                    .header("X-Auth-Token", apiKey)
                    .accept(MediaType.APPLICATION_JSON);
            rateLimiter.acquire();
            onUpstreamAttempt.run();
            return requestSpec
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, response) -> {
                        int status = response.getStatusCode().value();
                        FootballDataError.Kind kind = classify(status);
                        // Do not read or log upstream body; providers may echo sensitive request context.
                        throw new FootballDataError(kind, status, Objects.requireNonNull(safeMessage(kind)), null,
                                status == 429 ? retryAfterSeconds(response.getHeaders()) : null);
                    })
                    .body(String.class);
        } catch (FootballDataError error) {
            throw error;
        } catch (ResourceAccessException exception) {
            throw new FootballDataError(FootballDataError.Kind.NETWORK, 0,
                    "Football-Data.org could not be reached.", exception);
        } catch (org.springframework.web.client.RestClientException exception) {
            throw new FootballDataError(FootballDataError.Kind.NETWORK, 0,
                    "Football-Data.org request failed.", exception);
        }
    }

    private static URI buildUri(UriBuilder builder, String path, Map<String, String> query, Object... variables) {
        UriBuilder uri = Objects.requireNonNull(builder, "builder")
                .path(Objects.requireNonNull(path, "path"));
        Objects.requireNonNull(query, "query").forEach(uri::queryParam);
        return uri.build(Objects.requireNonNull(variables, "variables"));
    }

    private static void add(Map<String, String> query, String key, String value) {
        if (value != null && !value.isBlank()) query.put(key, value);
    }

    private static FootballDataError.Kind classify(int status) {
        if (status == 401) return FootballDataError.Kind.AUTHENTICATION;
        if (status == 403) return FootballDataError.Kind.ENTITLEMENT;
        if (status == 429) return FootballDataError.Kind.RATE_LIMIT;
        if (status >= 500) return FootballDataError.Kind.UPSTREAM;
        return FootballDataError.Kind.UPSTREAM;
    }

    private static String safeMessage(FootballDataError.Kind kind) {
        return switch (kind) {
            case AUTHENTICATION -> "Football-Data.org rejected authentication.";
            case ENTITLEMENT -> "Football-Data.org denied access to this resource.";
            case RATE_LIMIT -> "Football-Data.org rate limit was reached.";
            default -> "Football-Data.org returned an upstream error.";
        };
    }

    private static Long retryAfterSeconds(HttpHeaders headers) {
        String reset = headers.getFirst("X-RequestCounter-Reset");
        if (reset == null) reset = headers.getFirst("Retry-After");
        if (reset == null) return null;
        try {
            long seconds = Long.parseLong(reset.trim());
            return seconds >= 0 && seconds <= 86_400 ? seconds : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
