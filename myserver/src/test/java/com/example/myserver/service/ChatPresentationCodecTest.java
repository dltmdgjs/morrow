package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse.Block;
import com.example.myserver.dto.chat.ChatPresentationResponse.Nutrition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.example.myserver.support.ChatPresentationFixtures.daily;
import static com.example.myserver.support.ChatPresentationFixtures.missingAndZero;
import static org.assertj.core.api.Assertions.assertThat;

class ChatPresentationCodecTest {
    @Test void priorMealReferencesRetainOrderButDoNotReplayWholeGraphData() {
        var meal = new ChatPresentationResponse.MealOption(21L, "두부덮밥", 175.5, "g",
                new Nutrition(300d, 30d, 20d, 10d), "추천 이유", "음식 영양정보 데이터");
        var block = new Block("MEAL_OPTIONS", "식사 후보", "2026-10-09", "2026-10-09",
                null, null, List.of(), List.of(meal));
        String context = ChatPresentationCodec.historyContext(ChatPresentationCodec.encode(
                new ChatPresentationResponse(1, List.of(block))));
        assertThat(context).contains("두부덮밥", "175.5", "2026-10-09", "foodMasterId").doesNotContain("추천 이유");
        assertThat(ChatPresentationCodec.historyContext("corrupt")).isNull();
        assertThat(ChatPresentationCodec.historyContext(ChatPresentationCodec.encode(missingAndZero())))
                .contains("ENERGY_TREND").doesNotContain("consumedCalories", "burnedCalories");
    }
    @Test void roundTripKeepsVersionDatesTargetsAndUnknownNutrition() {
        var snapshot = daily(479.0);
        var restored = ChatPresentationCodec.decode(ChatPresentationCodec.encode(snapshot));
        assertThat(restored).isEqualTo(snapshot);
        assertThat(restored.blocks().get(0).consumed().fat()).isNull();
    }

    @Test void missingRecordAndRecordedZeroRemainDifferent() {
        var restored = ChatPresentationCodec.decode(ChatPresentationCodec.encode(missingAndZero()));
        assertThat(restored.blocks().get(0).points().get(0).foodRecorded()).isFalse();
        assertThat(restored.blocks().get(0).points().get(0).consumedCalories()).isNull();
        assertThat(restored.blocks().get(0).points().get(1).foodRecorded()).isTrue();
        assertThat(restored.blocks().get(0).points().get(1).consumedCalories()).isZero();
    }

    @Test void absentCorruptOrOversizedOptionalDataFallsBackToText() {
        assertThat(ChatPresentationCodec.encode(null)).isNull();
        assertThat(ChatPresentationCodec.decode(null)).isNull();
        assertThat(ChatPresentationCodec.decode(" ")).isNull();
        assertThat(ChatPresentationCodec.decode("not-json")).isNull();
        assertThat(ChatPresentationCodec.decode("null")).isNull();
        assertThat(ChatPresentationCodec.decode("[1,2,3]")).isNull();
        assertThat(ChatPresentationCodec.decode("x".repeat(ChatMessage.MAX_PRESENTATION_BYTES + 1))).isNull();
    }

    @Test void invalidVersionTypeDateAndNumbersAreNotPersisted() {
        var valid = daily(479.0);
        assertThat(ChatPresentationCodec.encode(new ChatPresentationResponse(2, valid.blocks()))).isNull();
        assertThat(ChatPresentationCodec.encode(daily(-1.0))).isNull();
        assertThat(ChatPresentationCodec.encode(daily(Double.NaN))).isNull();
        assertThat(ChatPresentationCodec.encode(daily(Double.POSITIVE_INFINITY))).isNull();
        var unsupported = new Block("UNKNOWN_BLOCK", "카드", "2026-10-09", "2026-10-09",
                new Nutrition(1.0, null, null, null), null, List.of(), List.of());
        assertThat(ChatPresentationCodec.encode(new ChatPresentationResponse(1, List.of(unsupported)))).isNull();
        var badDate = new Block("NUTRIENT_PROGRESS", "카드", "2026-02-30", "2026-03-01",
                new Nutrition(1.0, null, null, null), null, List.of(), List.of());
        assertThat(ChatPresentationCodec.encode(new ChatPresentationResponse(1, List.of(badDate)))).isNull();
    }

    @Test void forwardCompatiblePropertiesAreIgnoredButTrailingJsonIsRejected() {
        String encoded = ChatPresentationCodec.encode(daily(479.0));
        assertThat(ChatPresentationCodec.decode(encoded.substring(0, encoded.length() - 1)
                + ",\"futureOptionalField\":true}")).isEqualTo(daily(479.0));
        assertThat(ChatPresentationCodec.decode(encoded + " {} ")).isNull();
        assertThat(ChatPresentationCodec.decode(encoded.replace("\"version\":1", "\"version\":8"))).isNull();
    }

    @Test void wireSnapshotDoesNotExposeTheValidationMethodAsADataField() throws Exception {
        assertThat(new ObjectMapper().readTree(ChatPresentationCodec.encode(daily(479.0))).has("valid")).isFalse();
    }
}
