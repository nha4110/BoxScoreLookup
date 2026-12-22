package com.boxscore.backend.catalog;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

class CatalogBootstrapTest {
    private final CatalogBootstrapRepository repository = mock(CatalogBootstrapRepository.class);
    private final CatalogBootstrap bootstrap = new CatalogBootstrap(repository);

    @Test
    void rejectsWrongProviderCodeBeforeWrites() {
        assertInvalid("test-only-provider", input("PL", "2021", "Premier League", "fixture-season"));
    }

    @Test
    void rejectsUnsupportedCompetitionBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                input("INTL", "101", "International Friendlies", "fixture-season"));
    }

    @Test
    void rejectsMismatchedProviderCompetitionIdBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                input("PL", "999", "Premier League", "fixture-season"));
    }

    @Test
    void rejectsMismatchedCompetitionNameBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                input("PL", "2021", "English League", "fixture-season"));
    }

    @Test
    void rejectsMissingSeasonExternalIdBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", null,
                        LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{}"));
    }

    @Test
    void rejectsMissingSeasonDatesBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "fixture-season",
                        null, LocalDate.of(2026, 5, 31), "{}"));
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "fixture-season",
                        LocalDate.of(2025, 8, 1), null, "{}"));
    }

    @Test
    void rejectsReversedSeasonDatesBeforeWrites() {
        assertInvalid(CatalogBootstrap.PROVIDER_CODE,
                new CatalogBootstrap.CompetitionInput("PL", "2021", "Premier League", "fixture-season",
                        LocalDate.of(2026, 5, 31), LocalDate.of(2025, 8, 1), "{}"));
    }

    private void assertInvalid(String providerCode, CatalogBootstrap.CompetitionInput input) {
        assertThatThrownBy(() -> bootstrap.bootstrap(providerCode, List.of(input)));
        verify(repository, never()).lockBootstrap();
        verify(repository, never()).ensureProvider(anyString(), anyString(), anyString(), anyString());
    }

    private static CatalogBootstrap.CompetitionInput input(String code, String externalId, String name,
            String seasonId) {
        return new CatalogBootstrap.CompetitionInput(code, externalId, name, seasonId,
                LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{}");
    }
}
