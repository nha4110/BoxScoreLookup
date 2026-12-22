package com.boxscore.backend.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class SeasonLabelGeneratorTest {
    @Test
    void generatesLabelFromVerifiedSeasonDates() {
        assertThat(SeasonLabelGenerator.fromDates(LocalDate.of(2026, 8, 21), LocalDate.of(2027, 5, 30)))
                .isEqualTo("2026/27");
    }

    @Test
    void supportsSeasonWithinOneCalendarYear() {
        assertThat(SeasonLabelGenerator.fromDates(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)))
                .isEqualTo("2026/26");
    }

    @Test
    void supportsYearBoundaryAndYearEndingInZeroZero() {
        assertThat(SeasonLabelGenerator.fromDates(LocalDate.of(2099, 8, 1), LocalDate.of(2100, 5, 31)))
                .isEqualTo("2099/00");
        assertThat(SeasonLabelGenerator.fromDates(LocalDate.of(1999, 8, 1), LocalDate.of(2000, 5, 31)))
                .isEqualTo("1999/00");
    }

    @Test
    void rejectsNullStartDate() {
        assertThatThrownBy(() -> SeasonLabelGenerator.fromDates(null, LocalDate.of(2027, 5, 30)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNullEndDate() {
        assertThatThrownBy(() -> SeasonLabelGenerator.fromDates(LocalDate.of(2026, 8, 21), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsEndDateBeforeStartDate() {
        assertThatThrownBy(() -> SeasonLabelGenerator.fromDates(LocalDate.of(2027, 5, 30), LocalDate.of(2026, 8, 21)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
