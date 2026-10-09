package com.example.myserver.service.exerciseguide;

import com.example.myserver.dto.exerciseguide.ExerciseGuideVideo;

import java.util.List;

public interface ExerciseVideoProvider {
    boolean isConfigured();
    List<ExerciseGuideVideo> search(String exerciseName);
}
