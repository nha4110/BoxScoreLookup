package com.boxscore.backend.provider.footballdata;

public class FootballDataError extends RuntimeException {
    private final Kind kind;
    private final int statusCode;

    public FootballDataError(Kind kind, int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.statusCode = statusCode;
    }

    public Kind kind() { return kind; }
    public int statusCode() { return statusCode; }

    public enum Kind { AUTHENTICATION, ENTITLEMENT, RATE_LIMIT, NETWORK, MALFORMED_RESPONSE, UPSTREAM }
}
