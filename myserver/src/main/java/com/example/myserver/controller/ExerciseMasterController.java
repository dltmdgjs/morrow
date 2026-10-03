package com.example.myserver.controller;

import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.service.ExerciseMasterService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/exercises")
public class ExerciseMasterController {
    private final ExerciseMasterService exercises;

    public ExerciseMasterController(ExerciseMasterService exercises) {
        this.exercises = exercises;
    }

    @GetMapping("/search")
    public List<ExerciseMasterSearchResponse> search(@RequestParam String keyword) {
        return exercises.search(keyword);
    }
}
