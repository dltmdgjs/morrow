package com.example.myserver.support;

import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse.Block;
import com.example.myserver.dto.chat.ChatPresentationResponse.EnergyPoint;
import com.example.myserver.dto.chat.ChatPresentationResponse.Nutrition;

import java.util.List;

/** Synthetic nutrition values used only by keyless, isolated tests. */
public final class ChatPresentationFixtures {
    private ChatPresentationFixtures() {}

    public static ChatPresentationResponse daily(double calories) {
        return new ChatPresentationResponse(1, List.of(new Block("NUTRIENT_PROGRESS", "오늘의 섭취량",
                "2026-10-09", "2026-10-09", new Nutrition(calories, 70.0, 25.0, null),
                new Nutrition(2000.0, 250.0, 100.0, 66.7), List.of(), List.of())));
    }

    public static ChatPresentationResponse missingAndZero() {
        return new ChatPresentationResponse(1, List.of(new Block("ENERGY_TREND", "섭취량과 소모량",
                "2026-10-08", "2026-10-09", null, new Nutrition(2000.0, 250.0, 100.0, 66.7),
                List.of(new EnergyPoint("2026-10-08", null, null, null, null, null, false, false),
                        new EnergyPoint("2026-10-09", 0.0, 0.0, 0.0, 0.0, 0.0, true, true)), List.of())));
    }
}
