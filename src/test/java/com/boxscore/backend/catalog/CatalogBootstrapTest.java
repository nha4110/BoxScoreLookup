package com.boxscore.backend.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class CatalogBootstrapTest {
    private final CatalogBootstrapRepository repository = mock(CatalogBootstrapRepository.class);
    private final CatalogBootstrap bootstrap = new CatalogBootstrap(repository);

    @Test
    void acceptsOnlyApprovedCompetitionCodeAndExactName() {
        assertThatThrownBy(() -> bootstrap.bootstrap("test-approved-code", List.of(input("INTL", "101", "International Friendlies", "2026"))))
                .isInstanceOf(CatalogBootstrap.UnsupportedProviderIdentifierException.class);
        assertThatThrownBy(() -> bootstrap.bootstrap("test-approved-code", List.of(input("PL", "2021", "English League", "2026"))))
                .isInstanceOf(CatalogBootstrap.IdentityConflictException.class);
        verify(repository, never()).ensureProvider(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void rejectsMissingSeasonIdentifiersRatherThanInventingThem() {
        assertThatThrownBy(() -> bootstrap.bootstrap("test-approved-code", List.of(new CatalogBootstrap.CompetitionInput(
                "PL", "2021", "Premier League", null, null, null, null, null))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(repository, never()).ensureProvider(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void requiresProviderCodeAsExplicitApprovedInput() {
        assertThatThrownBy(() -> bootstrap.bootstrap(" ", List.of(input("PL", "2021", "Premier League", "2026"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not inferred");
        verify(repository, never()).ensureProvider(anyString(), anyString(), anyString(), anyString());
    }

    private static CatalogBootstrap.CompetitionInput input(String code, String externalId, String name, String seasonId) {
        return new CatalogBootstrap.CompetitionInput(code, externalId, name, seasonId,
                "verified-season-name", LocalDate.of(2025, 8, 1), LocalDate.of(2026, 5, 31), "{}");
    }
}
