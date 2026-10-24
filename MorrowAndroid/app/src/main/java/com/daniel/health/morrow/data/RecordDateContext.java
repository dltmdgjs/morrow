package com.daniel.health.morrow.data;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/** Resolve once on editor entry; an existing record owns its date, not the caller's selection. */
public final class RecordDateContext {
    private RecordDateContext() {}

    public static LocalDate resolve(String requestedDate, String existingDate, LocalDate today) {
        LocalDate original = parse(existingDate);
        if (original != null) return original;
        LocalDate requested = parse(requestedDate);
        return requested == null ? Objects.requireNonNull(today, "today") : requested;
    }

    private static LocalDate parse(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try { return LocalDate.parse(value.trim()); }
        catch (DateTimeParseException invalid) { return null; }
    }
}
