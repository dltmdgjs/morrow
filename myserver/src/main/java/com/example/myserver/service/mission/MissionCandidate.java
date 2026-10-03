package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import java.util.List;

/** Untrusted structured provider output, never exposed before server validation. */
public record MissionCandidate(MissionCategory category, String title, String description,
        String reason, List<String> usedFactIds) {}
