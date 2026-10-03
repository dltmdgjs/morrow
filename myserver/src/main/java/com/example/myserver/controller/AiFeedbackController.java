package com.example.myserver.controller;

import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.service.AiFeedbackService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/members/{memberId}/ai-feedback")
public class AiFeedbackController {
    private final AiFeedbackService service;

    public AiFeedbackController(AiFeedbackService service) {
        this.service = service;
    }

    @PostMapping
    public AiFeedbackResponse generate(@PathVariable Long memberId) {
        return service.generate(memberId);
    }
}
