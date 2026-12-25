package com.boxscore.backend.controller;

import java.util.List;

import com.boxscore.backend.catalog.CatalogBootstrap;
import com.boxscore.backend.events.CanonicalFixtureQueryService;
import com.boxscore.backend.events.CanonicalFixtureReadRepository.FixtureSummary;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile({"api", "default"})
@RequestMapping("/api/v1/fixtures")
public class CanonicalFixtureController {

    public record FixturesResponse(String competition, String season, int count, List<FixtureSummary> fixtures) {}

    private final CanonicalFixtureQueryService queryService;

    public CanonicalFixtureController(CanonicalFixtureQueryService queryService) {
        this.queryService = queryService;
    }

    @GetMapping
    public ResponseEntity<FixturesResponse> getFixtures(
            @RequestParam(name = "competition", defaultValue = "PL") String competition,
            @RequestParam(name = "season", required = false) String season) {
        if (CatalogBootstrap.approvedProviderCompetitionId(competition) == null) {
            return ResponseEntity.badRequest().build();
        }
        String normalizedSeason = (season == null || season.isBlank()) ? null : season.trim();
        List<FixtureSummary> fixtures = queryService.getFixtures(competition, normalizedSeason);
        return ResponseEntity.ok(new FixturesResponse(competition, normalizedSeason, fixtures.size(), fixtures));
    }
}
