package com.boxscore.backend.provider.footballdata;

public class FootballDataError extends RuntimeException {
    private final Kind kind;
    private final int statusCode;
    private final Long retryAfterSeconds;

    public FootballDataError(Kind kind, int statusCode, String message, Throwable cause) {
        this(kind, statusCode, message, cause, null);
    }

    public FootballDataError(Kind kind, int statusCode, String message, Throwable cause, Long retryAfterSeconds) {
        super(message, cause);
        this.kind = kind;
        this.statusCode = statusCode;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Kind kind() { return kind; }
    public int statusCode() { return statusCode; }
    public Long retryAfterSeconds() { return retryAfterSeconds; }

    public enum Kind {
        AUTHENTICATION, ENTITLEMENT, RATE_LIMIT, APPLICATION_RATE_LIMIT, LIMITER_UNAVAILABLE,
        NETWORK, MALFORMED_RESPONSE, UPSTREAM
    }
}
