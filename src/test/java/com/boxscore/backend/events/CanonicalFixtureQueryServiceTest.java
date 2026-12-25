package com.boxscore.backend.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.boxscore.backend.events.CanonicalFixtureReadRepository.FixtureSummary;
import com.boxscore.backend.events.CanonicalFixtureReadRepository.TeamSummary;
import com.boxscore.backend.sync.fixture.FixtureImportService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class CanonicalFixtureQueryServiceTest {

    private static FixtureSummary fixtureWithStatus(String status, OffsetDateTime scheduledAt) {
        return new FixtureSummary(
                UUID.randomUUID(), scheduledAt, status, null, 1,
                "PL", "Premier League", "2026/27",
                new TeamSummary(UUID.randomUUID(), "Arsenal FC", "Arsenal", "ARS", null),
                new TeamSummary(UUID.randomUUID(), "Chelsea FC", "Chelsea", "CHE", null));
    }

    @Test
    void returnsSupabaseDataWithoutCallingProviderWhenFinished() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        when(repo.findFixtures("PL", "2502"))
                .thenReturn(List.of(fixtureWithStatus("FINISHED", OffsetDateTime.now().minusDays(1))));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        List<FixtureSummary> result = service.getFixtures("PL", "2502");

        assertThat(result).hasSize(1);
        verify(importer, never()).execute(any());
    }

    @Test
    void doesNotCallProviderWhenFallbackDisabled() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        when(repo.findFixtures("PL", "2502")).thenReturn(List.of());

        var service = new CanonicalFixtureQueryService(repo, importer, false);
        List<FixtureSummary> result = service.getFixtures("PL", "2502");

        assertThat(result).isEmpty();
        verify(importer, never()).execute(any());
    }

    @Test
    void refreshesWhenScheduledFixtureIsStale() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        FixtureSummary stale = fixtureWithStatus("SCHEDULED", OffsetDateTime.now().minusHours(4));
        FixtureSummary fresh = fixtureWithStatus("FINISHED", OffsetDateTime.now().minusHours(4));
        when(repo.findFixtures("PL", "2502"))
                .thenReturn(List.of(stale))
                .thenReturn(List.of(stale))
                .thenReturn(List.of(fresh));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        List<FixtureSummary> result = service.getFixtures("PL", "2502");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).status()).isEqualTo("FINISHED");
        verify(importer, times(1)).execute(any());
    }

    @Test
    void throwsServiceUnavailableWhenEmptyCacheAndProviderFails() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        when(repo.findFixtures("PL", "2502")).thenReturn(List.of());
        when(importer.execute(any())).thenThrow(new RuntimeException("simulated provider outage"));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        assertThatThrownBy(() -> service.getFixtures("PL", "2502"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void returnsStaleDataWhenRefreshFails() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        FixtureSummary stale = fixtureWithStatus("SCHEDULED", OffsetDateTime.now().minusHours(4));
        when(repo.findFixtures("PL", "2502")).thenReturn(List.of(stale));
        when(importer.execute(any())).thenThrow(new RuntimeException("simulated provider outage"));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        List<FixtureSummary> result = service.getFixtures("PL", "2502");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).status()).isEqualTo("SCHEDULED");
    }

    @Test
    void returnsStaleDataWhenImporterThrows5xxResponseStatusException() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        FixtureSummary stale = fixtureWithStatus("SCHEDULED", OffsetDateTime.now().minusHours(4));
        when(repo.findFixtures("PL", "2502")).thenReturn(List.of(stale));
        when(importer.execute(any())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_GATEWAY, "upstream error"));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        List<FixtureSummary> result = service.getFixtures("PL", "2502");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).status()).isEqualTo("SCHEDULED");
    }

    @Test
    void rethrowsResponseStatusExceptionWhenCacheIsEmpty() {
        CanonicalFixtureReadRepository repo = mock(CanonicalFixtureReadRepository.class);
        FixtureImportService importer = mock(FixtureImportService.class);
        when(repo.findFixtures("PL", "2502")).thenReturn(List.of());
        when(importer.execute(any())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "invalid scope"));

        var service = new CanonicalFixtureQueryService(repo, importer, true);
        assertThatThrownBy(() -> service.getFixtures("PL", "2502"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
