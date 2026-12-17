package com.boxscore.backend.domain.catalog;

import java.time.OffsetDateTime;
import java.util.UUID;

public record Sport(
        UUID id,
        String name,
        String slug,
        String description,
        boolean active,
        OffsetDateTime createdAt) {
}
