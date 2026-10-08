package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionActionCategory;
import com.example.myserver.domain.mission.MissionKind;
import java.math.BigDecimal;

/** Server-authored action; the model may select its code, never rewrite its dose or evidence. */
public record MissionActionCandidate(MissionKind kind, MissionActionCategory category,
        String actionCode, BigDecimal targetValue, String targetUnit, String title,
        String description, String reason) {}
