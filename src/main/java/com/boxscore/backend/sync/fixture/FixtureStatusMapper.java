package com.boxscore.backend.sync.fixture;

import java.util.Locale;

/** Explicit Football-Data.org to V4 event status mapping. Unknown values remain UNKNOWN. */
final class FixtureStatusMapper {
    private FixtureStatusMapper() { }

    static String toCanonical(String providerStatus) {
        if (providerStatus == null || providerStatus.isBlank()) return "UNKNOWN";
        return switch (providerStatus.trim().toUpperCase(Locale.ROOT)) {
            case "SCHEDULED", "TIMED" -> "SCHEDULED";
            case "IN_PLAY", "EXTRA_TIME", "PENALTY_SHOOTOUT", "LIVE" -> "LIVE";
            case "PAUSED" -> "PAUSED";
            case "FINISHED" -> "FINISHED";
            case "POSTPONED" -> "POSTPONED";
            case "CANCELLED" -> "CANCELLED";
            case "SUSPENDED" -> "SUSPENDED";
            case "ABANDONED" -> "ABANDONED";
            default -> "UNKNOWN";
        };
    }
}
