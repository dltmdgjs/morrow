package com.example.myserver.controller;

import com.example.myserver.dto.exerciseguide.ExerciseGuidanceResponse;
import com.example.myserver.service.exerciseguide.ChatExerciseGuidanceService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/members/{memberId}/chat/messages/{messageId}/exercise-guides")
public class ChatExerciseGuidanceController {
    private final ChatExerciseGuidanceService guidance;

    public ChatExerciseGuidanceController(ChatExerciseGuidanceService guidance) {
        this.guidance = guidance;
    }

    @GetMapping
    public ResponseEntity<ExerciseGuidanceResponse> guides(@PathVariable Long memberId, @PathVariable Long messageId) {
        // Public references are attached to an account-owned message; intermediaries must not cache it.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(guidance.guides(memberId, messageId));
    }
}
