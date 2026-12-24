package com.boxscore.backend.catalog;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Controlled bootstrap for explicitly approved Football-Data.org catalogue input. */
@Service
public class CatalogBootstrap {

    public static final String PROVIDER_NAME = "Football-Data.org";
    public static final String PROVIDER_CODE = "FOOTBALL_DATA_ORG";
    public static final String PROVIDER_BASE_URL = "https://api.football-data.org/v4";
    public static final String SPORT_NAME = "Football";
    public static final String SPORT_SLUG = "football";

    private static final Map<String, ApprovedCompetition> APPROVED = Map.of(
            "PL", new ApprovedCompetition("2021", "Premier League", "Premier League", "England", "GB"),
            "PD", new ApprovedCompetition("2014", "Primera Division", "La Liga", "Spain", "ES"),
            "BL1", new ApprovedCompetition("2002", "Bundesliga", "Bundesliga", "Germany", "DE"),
            "SA", new ApprovedCompetition("2019", "Serie A", "Serie A", "Italy", "IT"),
            "FL1", new ApprovedCompetition("2015", "Ligue 1", "Ligue 1", "France", "FR"));

    /** Returns the approved provider ID for a competition code, or {@code null} when unsupported. */
    public static String approvedProviderCompetitionId(String code) {
        ApprovedCompetition approved = APPROVED.get(code);
        return approved == null ? null : approved.externalId();
    }

    private final CatalogBootstrapRepository repository;

    public CatalogBootstrap(CatalogBootstrapRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public BootstrapResult bootstrap(String approvedProviderCode, List<CompetitionInput> inputs) {
        if (!PROVIDER_CODE.equals(approvedProviderCode)) {
            throw new IllegalArgumentException("Provider code must match the approved identity FOOTBALL_DATA_ORG.");
        }
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("At least one verified competition catalogue record is required.");
        }
        var seenCodes = new java.util.HashSet<String>();
        for (CompetitionInput input : inputs) {
            validate(input);
            if (!seenCodes.add(input.code())) {
                throw new IllegalArgumentException("Duplicate competition code in bootstrap input: " + input.code());
            }
            ApprovedCompetition approved = APPROVED.get(input.code());
            if (approved == null) {
                throw new UnsupportedProviderIdentifierException(input.code());
            }
            if (!approved.externalId().equals(input.externalId())) {
                throw new IdentityConflictException("Provider competition ID for " + input.code()
                        + " must be " + approved.externalId() + ".");
            }
            if (!approved.name().equals(input.name())) {
                throw new IdentityConflictException("Provider code " + input.code()
                        + " is approved for " + approved.name() + ", not " + input.name() + ".");
            }
        }

        repository.lockBootstrap();
        UUID providerId = repository.ensureProvider(PROVIDER_NAME, PROVIDER_CODE, PROVIDER_BASE_URL,
                "Approved Football-Data.org v4 provider identity.");
        UUID sportId = repository.ensureSport(SPORT_NAME, SPORT_SLUG, "Association football.");
        var results = new java.util.ArrayList<CompetitionResult>();
        for (CompetitionInput input : inputs.stream().sorted(java.util.Comparator.comparing(input -> input.code())).toList()) {
            ApprovedCompetition approved = APPROVED.get(input.code());
            UUID competitionId = repository.ensureCompetition(sportId, input, approved.shortName(),
                    approved.countryName(), approved.countryCode());
            repository.assertSeasonExternalIdAvailable(providerId, competitionId, input);
            UUID seasonId = repository.ensureCurrentSeason(sportId, competitionId, input);
            repository.ensureCompetitionReference(providerId, competitionId, input);
            repository.ensureSeasonReference(providerId, seasonId, input);
            results.add(new CompetitionResult(input.code(), competitionId, seasonId,
                    input.externalId(), input.seasonExternalId()));
        }
        return new BootstrapResult(providerId, sportId, List.copyOf(results));
    }

    private static void validate(CompetitionInput input) {
        if (input == null || blank(input.code()) || blank(input.externalId()) || blank(input.name())
                || blank(input.seasonExternalId()) || input.startDate() == null || input.endDate() == null) {
            throw new IllegalArgumentException("Competition and provider season identifiers, plus season dates, are required.");
        }
        if (input.startDate().isAfter(input.endDate())) {
            throw new IllegalArgumentException("Season start date must not be after its end date.");
        }
        SeasonLabelGenerator.fromDates(input.startDate(), input.endDate());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private record ApprovedCompetition(String externalId, String name, String shortName, String countryName,
            String countryCode) { }

    public record CompetitionInput(String code, String externalId, String name, String seasonExternalId,
            LocalDate startDate, LocalDate endDate, String rawDataJson) {
        /** Application-generated display value; never use this label as the provider season ID. */
        public String seasonDisplayLabel() {
            return SeasonLabelGenerator.fromDates(startDate, endDate);
        }
    }

    public record CompetitionResult(String code, UUID competitionId, UUID seasonId,
            String externalId, String seasonExternalId) { }

    public record BootstrapResult(UUID providerId, UUID sportId, List<CompetitionResult> competitions) { }

    public static class UnsupportedProviderIdentifierException extends IllegalArgumentException {
        public UnsupportedProviderIdentifierException(String identifier) {
            super("Provider competition identifier is not in the approved bootstrap scope: " + identifier);
        }
    }

    public static class IdentityConflictException extends IllegalStateException {
        public IdentityConflictException(String message) { super(message); }
    }
}
