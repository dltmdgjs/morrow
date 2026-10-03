package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;

/** Server-approved app-record fact and its safe, user-facing explanation. */
public record MissionContextFact(String id, String text, String reason, MissionCategory category) {}
