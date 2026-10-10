package com.example.myserver.dto.chat;

import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ChatPresentationResponseTest {
    @Test
    void nullableFieldsAreValidAndValidatorIsNotAddedToJsonPayload() throws Exception {
        var response = new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("NUTRIENT_PROGRESS", "기록된 섭취량",
                "2026-10-09", "2026-10-09", new ChatPresentationResponse.Nutrition(null, null, null, null), null, null, null)));
        assertThat(response.isValid()).isTrue();
        assertThat(JsonMapper.builder().build().writeValueAsString(response)).doesNotContain("\"valid\"");
    }

    @Test
    void unsupportedVersionUnknownTypeAndNonFiniteValuesAreRejected() {
        var block = new ChatPresentationResponse.Block("NUTRIENT_PROGRESS", "영양", "2026-10-09", "2026-10-09",
                new ChatPresentationResponse.Nutrition(Double.NaN, null, null, null), null, null, null);
        assertThat(new ChatPresentationResponse(1, List.of(block)).isValid()).isFalse();
        assertThat(new ChatPresentationResponse(2, List.of(block)).isValid()).isFalse();
        var unknown = new ChatPresentationResponse.Block("UNSUPPORTED", "영양", "2026-10-09", "2026-10-09", null, null, null, null);
        assertThat(new ChatPresentationResponse(1, List.of(unknown)).isValid()).isFalse();
        var missingType = new ChatPresentationResponse.Block(null, "영양", "2026-10-09", "2026-10-09", null, null, null, null);
        assertThat(new ChatPresentationResponse(1, List.of(missingType)).isValid()).isFalse();
    }

    @Test
    void duplicateDatesAndMissingRecordZeroAreRejectedButRecordedZeroIsValid() {
        var zero = new ChatPresentationResponse.EnergyPoint("2026-10-09", 0d, null, 0d, 0d, 0d, true, false);
        var missingZero = new ChatPresentationResponse.EnergyPoint("2026-10-09", 0d, null, null, null, null, false, false);
        assertThat(trend(List.of(zero)).isValid()).isTrue();
        assertThat(trend(List.of(missingZero)).isValid()).isFalse();
        assertThat(trend(List.of(zero, zero)).isValid()).isFalse();
    }

    @Test
    void ReversedDateRangeAndInvalidMealUnitAreRejected() {
        var reversed = new ChatPresentationResponse.Block("ENERGY_TREND", "기록", "2026-10-10", "2026-10-09", null, null, List.of(), null);
        assertThat(new ChatPresentationResponse(1, List.of(reversed)).isValid()).isFalse();
        var meal = new ChatPresentationResponse.MealOption(5L, "음식", 100d, "kg", null, "한 끼 후보", "출처");
        var block = new ChatPresentationResponse.Block("MEAL_OPTIONS", "메뉴", "2026-10-09", "2026-10-09", null, null, null, List.of(meal));
        assertThat(new ChatPresentationResponse(1, List.of(block)).isValid()).isFalse();
    }

    private static ChatPresentationResponse trend(List<ChatPresentationResponse.EnergyPoint> points) {
        return new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("ENERGY_TREND", "섭취·운동 기록",
                "2026-10-09", "2026-10-09", null, null, points, null)));
    }
}
