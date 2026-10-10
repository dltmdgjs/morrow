package com.example.myserver.service.chatguard;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ChatWorkoutPresentationToolsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ExerciseMasterService masters = mock(ExerciseMasterService.class);
    private final ChatPresentationAssembler assembler = new ChatPresentationAssembler(json, mock(FoodMasterService.class),
            mock(AiHealthDataToolService.class), masters, Clock.fixed(Instant.parse("2026-10-10T03:00:00Z"), ZoneOffset.UTC));

    @Test void publicReadAndSelectionProduceOnlyVerifiedProposalAndNeverRecordWrites() throws Exception {
        when(masters.search("걷기")).thenReturn(List.of(new ExerciseMasterSearchResponse(91L, "걷기", ExerciseCategory.CARDIO,
                new BigDecimal("3.00"), ExerciseInputType.DURATION)));
        var attempt = assembler.newAttempt(7L, null);
        var tools = ChatWorkoutPresentationTools.callbacks(attempt, json);
        assertThat(tools).extracting(tool -> tool.getToolDefinition().name()).containsExactly("searchWorkoutCatalog", "showWorkoutOptions");
        assertThat(json.readTree(tools.get(0).call("{\"keyword\":\"걷기\"}")).get(0).path("id").asLong()).isEqualTo(91L);
        String selected = tools.get(1).call("{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가벼운 활동\"}]}");
        assertThat(json.readTree(selected).get(0).path("name").asText()).isEqualTo("걷기");
        assertThat(attempt.presentation().isValid()).isTrue();
        assertThat(json.readTree(tools.get(1).call("{}"))).isEmpty();
    }

    @Test void extraModelCaloriePropertiesMalformedAndDecimalMinutesNeverGenerateAPlan() {
        for (String input : List.of("not JSON", "{\"workouts\":[]}",
                "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20.5,\"reason\":\"가벼운 활동\"}]}",
                "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가벼운 활동\",\"caloriesBurned\":999}]}",
                "x".repeat(4097))) {
            var attempt = assembler.newAttempt(7L, null);
            ChatWorkoutPresentationTools.callbacks(attempt, json).get(1).call(input);
            assertThat(attempt.presentation()).isNull();
        }
        verifyNoInteractions(masters);
    }
}
