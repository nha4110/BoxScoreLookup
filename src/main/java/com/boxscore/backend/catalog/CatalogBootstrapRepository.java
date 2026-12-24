package com.boxscore.backend.catalog;

import java.util.Objects;
import java.util.UUID;

import com.boxscore.backend.catalog.CatalogBootstrap.CompetitionInput;
import com.boxscore.backend.catalog.CatalogBootstrap.IdentityConflictException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogBootstrapRepository {
    private final JdbcTemplate jdbc;

    public CatalogBootstrapRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Serializes catalogue identity creation and season transitions across application processes. */
    public void lockBootstrap() {
        jdbc.execute("SELECT pg_advisory_xact_lock(hashtext('boxscore.catalog.bootstrap.v1'))");
    }

    public UUID resolveCompetition(UUID providerId, String externalId) {
        return resolveReference("SELECT competition_id FROM integration.competition_refs WHERE provider_id = ? AND external_id = ?",
                providerId, externalId, "competition");
    }

    public UUID resolveSeason(UUID providerId, String externalId) {
        return resolveReference("SELECT season_id FROM integration.season_refs WHERE provider_id = ? AND external_id = ?",
                providerId, externalId, "season");
    }

    public UUID ensureProvider(String name, String code, String baseUrl, String description) {
        UUID byCode = findId("SELECT id FROM integration.providers WHERE code = ?", code);
        UUID byName = findId("SELECT id FROM integration.providers WHERE name = ?", name);
        if (byCode != null || byName != null) {
            if (byCode == null || !byCode.equals(byName)) {
                throw new IdentityConflictException("Existing provider name/code identity conflicts with the approved provider.");
            }
            String existingBaseUrl = jdbc.queryForObject(
                    "SELECT base_url FROM integration.providers WHERE id = ?", String.class, byCode);
            if (existingBaseUrl != null && !existingBaseUrl.equals(baseUrl)) {
                throw new IdentityConflictException("Existing provider base URL conflicts with the approved provider.");
            }
            jdbc.update("UPDATE integration.providers SET base_url = COALESCE(base_url, ?), "
                    + "description = COALESCE(description, ?), is_active = TRUE WHERE id = ?",
                    baseUrl, description, byCode);
            return byCode;
        }
        return jdbc.queryForObject("INSERT INTO integration.providers (name, code, base_url, description) "
                + "VALUES (?, ?, ?, ?) RETURNING id", UUID.class, name, code, baseUrl, description);
    }

    public UUID ensureSport(String name, String slug, String description) {
        UUID byName = findId("SELECT id FROM catalog.sports WHERE name = ?", name);
        UUID bySlug = findId("SELECT id FROM catalog.sports WHERE slug = ?", slug);
        if (byName != null || bySlug != null) {
            if (byName == null || !byName.equals(bySlug)) {
                throw new IdentityConflictException("Existing sport name/slug identity conflicts with approved football identity.");
            }
            jdbc.update("UPDATE catalog.sports SET is_active = TRUE, description = COALESCE(description, ?) WHERE id = ?",
                    description, byName);
            return byName;
        }
        return jdbc.queryForObject("INSERT INTO catalog.sports (name, slug, description) VALUES (?, ?, ?) RETURNING id",
                UUID.class, name, slug, description);
    }

    public void assertSeasonExternalIdAvailable(UUID providerId, UUID competitionId, CompetitionInput input) {
        UUID referencedSeason = findId("SELECT season_id FROM integration.season_refs "
                + "WHERE provider_id = ? AND external_id = ?", providerId, input.seasonExternalId());
        if (referencedSeason == null) return;
        UUID requestedSeason = findId("SELECT id FROM catalog.seasons WHERE competition_id = ? AND name = ?",
                competitionId, input.seasonDisplayLabel());
        if (!referencedSeason.equals(requestedSeason)) {
            throw new IdentityConflictException("Season provider external ID " + input.seasonExternalId()
                    + " is already mapped to a different canonical season.");
        }
    }

    UUID ensureCompetition(UUID sportId, CompetitionInput input, String shortName, String countryName, String countryCode) {
        UUID byCode = findId("SELECT id FROM catalog.competitions WHERE sport_id = ? AND code = ?", sportId, input.code());
        UUID byName = findId("SELECT id FROM catalog.competitions WHERE sport_id = ? AND name = ?", sportId, input.name());
        if (byCode != null || byName != null) {
            if (byCode == null || !byCode.equals(byName)) {
                throw new IdentityConflictException("Existing competition code/name identity conflicts for " + input.code() + ".");
            }
            CompetitionMetadata existing = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT short_name, country_name, country_code FROM catalog.competitions WHERE id = ?",
                    (rs, row) -> new CompetitionMetadata(rs.getString("short_name"),
                            rs.getString("country_name"), rs.getString("country_code")), byCode),
                    "Resolved competition must have metadata.");
            if (conflicts(existing.shortName(), shortName)
                    || conflicts(existing.countryName(), countryName)
                    || conflicts(existing.countryCode(), countryCode)) {
                throw new CatalogBootstrap.IdentityConflictException(
                        "Existing competition metadata conflicts with the approved mapping for " + input.code() + ".");
            }
            jdbc.update("UPDATE catalog.competitions SET is_active = TRUE, short_name = COALESCE(short_name, ?), "
                    + "country_name = COALESCE(country_name, ?), country_code = COALESCE(country_code, ?) WHERE id = ?",
                    shortName, countryName, countryCode, byCode);
            return byCode;
        }
        return jdbc.queryForObject("INSERT INTO catalog.competitions "
                + "(sport_id, name, short_name, code, competition_type, country_name, country_code) "
                + "VALUES (?, ?, ?, ?, 'LEAGUE', ?, ?) RETURNING id", UUID.class, sportId, input.name(),
                shortName, input.code(), countryName, countryCode);
    }

    UUID ensureCurrentSeason(UUID sportId, UUID competitionId, CompetitionInput input) {
        // The enclosing bootstrap transaction holds the advisory lock before this transition.
        findId("SELECT id FROM catalog.competitions WHERE id = ? FOR UPDATE", competitionId);
        UUID seasonId = findId("SELECT id FROM catalog.seasons WHERE competition_id = ? AND name = ?",
                competitionId, input.seasonDisplayLabel());
        if (seasonId == null) {
            seasonId = jdbc.queryForObject("INSERT INTO catalog.seasons "
                    + "(sport_id, competition_id, name, start_date, end_date, is_current) "
                    + "VALUES (?, ?, ?, ?, ?, FALSE) RETURNING id", UUID.class, sportId, competitionId,
                    input.seasonDisplayLabel(), input.startDate(), input.endDate());
        }
        SeasonIdentity existing = Objects.requireNonNull(jdbc.queryForObject("SELECT sport_id, start_date, end_date FROM catalog.seasons WHERE id = ? FOR UPDATE",
                (rs, row) -> new SeasonIdentity(rs.getObject("sport_id", UUID.class),
                        rs.getObject("start_date", java.time.LocalDate.class),
                        rs.getObject("end_date", java.time.LocalDate.class)), seasonId),
                "Resolved season must exist while locked.");
        if (!sportId.equals(existing.sportId())
                || (existing.startDate() != null && !existing.startDate().equals(input.startDate()))
                || (existing.endDate() != null && !existing.endDate().equals(input.endDate()))) {
            throw new IdentityConflictException("Existing season identity conflicts with provider dates/sport for " + input.code() + ".");
        }
        jdbc.update("UPDATE catalog.seasons SET is_current = FALSE WHERE competition_id = ? AND id <> ? AND is_current",
                competitionId, seasonId);
        jdbc.update("UPDATE catalog.seasons SET is_current = TRUE, start_date = COALESCE(start_date, ?), "
                + "end_date = COALESCE(end_date, ?) WHERE id = ?", input.startDate(), input.endDate(), seasonId);
        return seasonId;
    }

    void ensureCompetitionReference(UUID providerId, UUID competitionId, CompetitionInput input) {
        UUID byExternal = findId("SELECT competition_id FROM integration.competition_refs "
                + "WHERE provider_id = ? AND external_id = ?", providerId, input.externalId());
        UUID byCompetition = findId("SELECT competition_id FROM integration.competition_refs "
                + "WHERE provider_id = ? AND competition_id = ?", providerId, competitionId);
        if (byExternal != null || byCompetition != null) {
            if (!competitionId.equals(byExternal) || !competitionId.equals(byCompetition)) {
                throw new IdentityConflictException("Competition provider reference conflicts for external ID " + input.externalId() + ".");
            }
            String existingExternalCode = jdbc.queryForObject("SELECT external_code FROM integration.competition_refs "
                    + "WHERE provider_id = ? AND external_id = ?", String.class, providerId, input.externalId());
            if (existingExternalCode != null && !existingExternalCode.equals(input.code())) {
                throw new IdentityConflictException("Competition provider external code conflicts for external ID "
                        + input.externalId() + ".");
            }
            jdbc.update("UPDATE integration.competition_refs SET external_code = COALESCE(external_code, ?), "
                    + "raw_data = COALESCE(raw_data, ?::jsonb) WHERE provider_id = ? AND external_id = ?",
                    input.code(), input.rawDataJson(), providerId, input.externalId());
            return;
        }
        jdbc.update("INSERT INTO integration.competition_refs "
                + "(provider_id, competition_id, external_id, external_code, raw_data) VALUES (?, ?, ?, ?, ?::jsonb)",
                providerId, competitionId, input.externalId(), input.code(), input.rawDataJson());
    }

    void ensureSeasonReference(UUID providerId, UUID seasonId, CompetitionInput input) {
        UUID byExternal = findId("SELECT season_id FROM integration.season_refs "
                + "WHERE provider_id = ? AND external_id = ?", providerId, input.seasonExternalId());
        UUID bySeason = findId("SELECT season_id FROM integration.season_refs "
                + "WHERE provider_id = ? AND season_id = ?", providerId, seasonId);
        if (byExternal != null || bySeason != null) {
            if (!seasonId.equals(byExternal) || !seasonId.equals(bySeason)) {
                throw new IdentityConflictException("Season provider reference conflicts for external ID " + input.seasonExternalId() + ".");
            }
            jdbc.update("UPDATE integration.season_refs SET raw_data = COALESCE(raw_data, ?::jsonb) "
                    + "WHERE provider_id = ? AND external_id = ?", input.rawDataJson(), providerId, input.seasonExternalId());
            return;
        }
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id, raw_data) "
                + "VALUES (?, ?, ?, ?::jsonb)", providerId, seasonId, input.seasonExternalId(), input.rawDataJson());
    }

    @Nullable
    private UUID findId(String sql, Object... args) {
        try { return jdbc.queryForObject(Objects.requireNonNull(sql, "sql"), UUID.class, args); }
        catch (EmptyResultDataAccessException exception) { return null; }
    }

    private static boolean conflicts(String existing, String approved) {
        return existing != null && !existing.equals(approved);
    }

    private record CompetitionMetadata(String shortName, String countryName, String countryCode) { }

    private UUID resolveReference(String sql, UUID providerId, String externalId, String resourceType) {
        if (providerId == null || externalId == null || externalId.isBlank()) {
            throw new IllegalArgumentException("Provider ID and external " + resourceType + " ID are required.");
        }
        UUID resolved = findId(sql, providerId, externalId);
        if (resolved == null) {
            throw new UnknownProviderIdentityException("No mapped " + resourceType + " for provider external ID " + externalId + ".");
        }
        return resolved;
    }

    public static class UnknownProviderIdentityException extends IllegalArgumentException {
        public UnknownProviderIdentityException(String message) { super(message); }
    }

    private record SeasonIdentity(UUID sportId, java.time.LocalDate startDate, java.time.LocalDate endDate) { }
}
