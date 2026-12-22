package com.boxscore.backend.catalog;

import java.time.LocalDate;
import java.util.Locale;

/** Creates a display label from verified season dates; it is not a provider identity. */
public final class SeasonLabelGenerator {
    private SeasonLabelGenerator() { }

    public static String fromDates(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null) {
            throw new IllegalArgumentException("Season start and end dates are required to generate a display label.");
        }
        if (endDate.isBefore(startDate)) {
            throw new IllegalArgumentException("Season end date must not be before its start date.");
        }
        return String.format(Locale.ROOT, "%04d/%02d", startDate.getYear(), Math.floorMod(endDate.getYear(), 100));
    }
}
