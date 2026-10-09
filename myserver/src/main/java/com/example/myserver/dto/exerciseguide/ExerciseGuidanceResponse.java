package com.example.myserver.dto.exerciseguide;

import java.util.List;

/** Optional public references, never a replacement for the persisted coach answer. */
public record ExerciseGuidanceResponse(
        Status status, String source, String sourceUrl, String message,
        List<ExerciseGuideVideo> exercises) {
    public enum Status { READY, NO_MATCH, NOT_CONFIGURED, UNAVAILABLE }
    public ExerciseGuidanceResponse {
        exercises = List.copyOf(exercises);
    }
}
