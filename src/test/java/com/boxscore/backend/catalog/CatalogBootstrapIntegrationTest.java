package com.boxscore.backend.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "spring.main.web-application-type=none",
        "BACKEND_SECRET=test-only-backend-secret"
})
class CatalogBootstrapIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("catalog_test").withUsername("test_owner").withPassword("test_owner_password");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired CatalogBootstrap bootstrap;
    @Autowired CatalogBootstrapRepository repository;
    @Autowired JdbcTemplate jdbc;

    @Test
    void bootstrapsOnlySuppliedApprovedCatalogAndIsIdempotent() {
        var input = new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "777001",
                "2025/26", LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{\"currentSeason\":true}");
        var first = bootstrap.bootstrap("fixture-approved-provider-code", List.of(input));
        var second = bootstrap.bootstrap("fixture-approved-provider-code", List.of(input));

        assertThat(second.providerId()).isEqualTo(first.providerId());
        assertThat(second.sportId()).isEqualTo(first.sportId());
        assertThat(second.competitions()).containsExactlyElementsOf(first.competitions());
        assertThat(count("integration.providers")).isEqualTo(1);
        assertThat(count("catalog.sports")).isEqualTo(1);
        assertThat(count("catalog.competitions")).isEqualTo(1);
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(count("integration.competition_refs")).isEqualTo(1);
        assertThat(count("integration.season_refs")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.competition_refs", String.class)).isEqualTo("2021");
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("777001");
        assertThat(repository.resolveCompetition(first.providerId(), "2021"))
                .isEqualTo(first.competitions().get(0).competitionId());
        assertThat(repository.resolveSeason(first.providerId(), "777001"))
                .isEqualTo(first.competitions().get(0).seasonId());
        assertThatThrownBy(() -> repository.resolveCompetition(first.providerId(), "unknown"))
                .isInstanceOf(CatalogBootstrapRepository.UnknownProviderIdentityException.class);
        assertThatThrownBy(() -> repository.resolveSeason(first.providerId(), "unknown"))
                .isInstanceOf(CatalogBootstrapRepository.UnknownProviderIdentityException.class);
    }

    @Test
    void refusesProviderExternalIdReassignmentWithoutOverwritingReference() {
        var first = input("PL", "2021", "Premier League", "777001", "2025/26");
        bootstrap.bootstrap("fixture-approved-provider-code", List.of(first));
        var conflict = input("PL", "2021", "Premier League", "777002", "2025/26");

        assertThatThrownBy(() -> bootstrap.bootstrap("fixture-approved-provider-code", List.of(conflict)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.season_refs", String.class)).isEqualTo("777001");
        assertThat(count("integration.season_refs")).isEqualTo(1);
    }

    @Test
    void refusesReusedSeasonExternalIdBeforeCreatingAnotherCanonicalSeason() {
        bootstrap.bootstrap("fixture-approved-provider-code", List.of(input("PL", "2021", "Premier League", "777001", "2025/26")));
        var nextSeason = input("PL", "2021", "Premier League", "777001", "2026/27");
        assertThatThrownBy(() -> bootstrap.bootstrap("fixture-approved-provider-code", List.of(nextSeason)))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        assertThat(count("catalog.seasons")).isEqualTo(1);
        assertThat(count("integration.season_refs")).isEqualTo(1);
    }

    @Test
    void rejectsUnknownCompetitionBeforeWritingAnything() {
        var unknown = input("INTL", "9999", "International Friendlies", "777001", "2025/26");
        assertThatThrownBy(() -> bootstrap.bootstrap("fixture-approved-provider-code", List.of(unknown)))
                .isInstanceOf(CatalogBootstrap.UnsupportedProviderIdentifierException.class);
        assertThat(count("integration.providers")).isZero();
        assertThat(count("catalog.sports")).isZero();
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private static CatalogBootstrap.CompetitionInput input(String code, String externalId, String name,
            String seasonId, String seasonName) {
        return new CatalogBootstrap.CompetitionInput(code, externalId, name, seasonId, seasonName,
                LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{}");
    }
}
