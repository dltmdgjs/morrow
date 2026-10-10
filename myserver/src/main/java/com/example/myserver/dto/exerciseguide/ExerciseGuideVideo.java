package com.example.myserver.dto.exerciseguide;

/** Provider-owned training metadata. Missing optional metadata is deliberately not invented. */
public record ExerciseGuideVideo(
        String exerciseName,
        String title,
        String description,
        String videoUrl,
        String imageUrl,
        String duration,
        String bodyPart,
        String equipment,
        String sets,
        String repetitions,
        String source,
        String sourceUrl) {
}
