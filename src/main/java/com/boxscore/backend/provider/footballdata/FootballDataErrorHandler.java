package com.boxscore.backend.provider.footballdata;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps internal provider error classes to safe, stable proxy errors. */
@RestControllerAdvice
public class FootballDataErrorHandler {
    @ExceptionHandler(FootballDataError.class)
    public ResponseEntity<Map<String, String>> handle(FootballDataError error) {
        HttpStatus status = switch (error.kind()) {
            case AUTHENTICATION -> error.statusCode() == 503 ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
            case ENTITLEMENT -> HttpStatus.FORBIDDEN;
            case RATE_LIMIT, APPLICATION_RATE_LIMIT -> HttpStatus.TOO_MANY_REQUESTS;
            case LIMITER_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case NETWORK -> HttpStatus.BAD_GATEWAY;
            case MALFORMED_RESPONSE, UPSTREAM -> HttpStatus.BAD_GATEWAY;
        };
        var response = ResponseEntity.status(status);
        if (error.retryAfterSeconds() != null) {
            response.header("Retry-After", Long.toString(error.retryAfterSeconds()));
        }
        return response.body(Map.of("error", error.kind().name(), "message", error.getMessage()));
    }
}
