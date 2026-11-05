package com.taskboard.model.dto.request;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Parsing of the date strings the frontend sends for card due dates.
 *
 * <p>Shared by {@link CreateCardRequest} and {@link UpdateCardRequest}, which accept the value as a
 * {@code String} because the client sends a date-only value ({@code "yyyy-MM-dd"}) for a column
 * typed as a timestamp.
 */
final class DueDates {

    private DueDates() {}

    /**
     * Convert a due-date string to a {@link LocalDateTime}.
     *
     * @param value {@code "yyyy-MM-dd"} or {@code "yyyy-MM-ddTHH:mm:ss"}; blank and {@code null} both
     *              mean "no due date"
     * @return the parsed value, or {@code null} when none was supplied
     */
    static LocalDateTime parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.contains("T")
                ? LocalDateTime.parse(value)
                : LocalDate.parse(value).atStartOfDay();
    }
}
