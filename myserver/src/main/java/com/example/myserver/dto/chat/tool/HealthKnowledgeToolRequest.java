package com.example.myserver.dto.chat.tool;

import org.springframework.ai.tool.annotation.ToolParam;

/** Only generalized health concepts; never send private member facts to knowledge embedding. */
public record HealthKnowledgeToolRequest(
        @ToolParam(description = "개인 정보나 기록 수치를 제외한 일반 성인 건강 질문, 최대 600자") String query,
        @ToolParam(required = false, description = "선택: PHYSICAL_ACTIVITY, NUTRITION, WEIGHT_MANAGEMENT, SEDENTARY_BEHAVIOR")
        String category) {}
