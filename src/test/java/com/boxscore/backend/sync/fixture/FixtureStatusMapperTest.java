package com.boxscore.backend.sync.fixture;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FixtureStatusMapperTest {
    @Test
    void mapsKnownProviderStatusesToV4AndPreservesUnknownStatusAsUnknown() {
        assertThat(FixtureStatusMapper.toCanonical("TIMED")).isEqualTo("SCHEDULED");
        assertThat(FixtureStatusMapper.toCanonical("IN_PLAY")).isEqualTo("LIVE");
        assertThat(FixtureStatusMapper.toCanonical("PAUSED")).isEqualTo("PAUSED");
        assertThat(FixtureStatusMapper.toCanonical("FINISHED")).isEqualTo("FINISHED");
        assertThat(FixtureStatusMapper.toCanonical("POSTPONED")).isEqualTo("POSTPONED");
        assertThat(FixtureStatusMapper.toCanonical("CANCELLED")).isEqualTo("CANCELLED");
        assertThat(FixtureStatusMapper.toCanonical("SUSPENDED")).isEqualTo("SUSPENDED");
        assertThat(FixtureStatusMapper.toCanonical("ABANDONED")).isEqualTo("ABANDONED");
        assertThat(FixtureStatusMapper.toCanonical("AWARDED")).isEqualTo("UNKNOWN");
        assertThat(FixtureStatusMapper.toCanonical("NEW_PROVIDER_STATUS")).isEqualTo("UNKNOWN");
    }
}
