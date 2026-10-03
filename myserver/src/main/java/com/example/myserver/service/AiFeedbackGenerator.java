package com.example.myserver.service;

import com.example.myserver.dto.ai.AiFeedbackResponse;

public interface AiFeedbackGenerator {
    AiFeedbackResponse generate(String healthContext);
}
