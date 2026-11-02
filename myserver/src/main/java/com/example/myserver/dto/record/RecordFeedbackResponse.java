package com.example.myserver.dto.record;

import java.time.LocalDate;

/** Transient, server-confirmed mutation feedback; never part of a persisted health record. */
public record RecordFeedbackResponse(String eventKey, Kind kind, LocalDate recordDate, LocalDate today,
        int currentStreak, boolean firstEver) {
    public enum Kind { FIRST_DAILY, SAVED, UPDATED }
}
