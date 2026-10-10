package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ChatWorkoutPresentationAssemblerTest {
    private final FoodMasterService foods = mock(FoodMasterService.class);
    private final AiHealthDataToolService health = mock(AiHealthDataToolService.class);
    private final ExerciseMasterService masters = mock(ExerciseMasterService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-10T03:00:00Z"), ZoneOffset.UTC);
    private final ChatPresentationAssembler assembler = new ChatPresentationAssembler(new ObjectMapper(), foods, health, masters, clock);

    @Test void publicProposalUsesOfferedExactNamesAndSeoulDateWithoutReadingOrWritingMemberData() {
        when(masters.search("걷기")).thenReturn(List.of(master(91L, "편안한 걷기")));
        var attempt = assembler.newAttempt(7L, null);
        assertThat(attempt.presentation()).isNull();
        attempt.searchWorkoutCandidates("걷기");
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 20)))).singleElement().satisfies(option -> {
            assertThat(option.name()).isEqualTo("편안한 걷기");
            assertThat(option.durationMinutes()).isEqualTo(20);
        });
        var snapshot = attempt.presentation();
        assertThat(snapshot.isValid()).isTrue();
        assertThat(snapshot.blocks()).singleElement().satisfies(block -> {
            assertThat(block.type()).isEqualTo("WORKOUT_OPTIONS");
            assertThat(block.startDate()).isEqualTo("2026-10-10");
            assertThat(block.consumed()).isNull();
            assertThat(block.targets()).isNull();
        });
        String encoded = ChatPresentationCodec.encode(snapshot);
        assertThat(ChatPresentationCodec.decode(encoded)).isEqualTo(snapshot);
        assertThat(ChatPresentationCodec.historyContext(encoded)).contains("편안한 걷기", "durationMinutes", "20");
        verifyNoInteractions(foods, health);
    }

    @Test void selectionIsAttemptLocalAndRejectsUnofferedIdsInsteadOfInventingExercises() {
        when(masters.search("걷기")).thenReturn(List.of(master(91L, "걷기")));
        var offered = assembler.newAttempt(7L, null);
        var other = assembler.newAttempt(8L, null);
        offered.searchWorkoutCandidates("걷기");
        assertThat(other.selectWorkouts(List.of(selection(91L, 20)))).isEmpty();
        assertThat(other.presentation()).isNull();
        assertThat(offered.selectWorkouts(List.of(selection(91L, 20), selection(999L, 30)))).isEmpty();
        assertThat(offered.presentation()).isNull();
    }

    @Test void invalidDurationsDuplicatesOrLargeTotalCannotProducePartialChecklist() {
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"), master(92L, "러닝")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
        for (var input : List.of(List.of(selection(91L, 0)), List.of(selection(91L, 181)),
                List.of(selection(91L, 20), selection(91L, 30)), List.of(selection(91L, 180), selection(92L, 61)))) {
            assertThat(attempt.selectWorkouts(input)).isEmpty();
            assertThat(attempt.presentation()).isNull();
        }
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 180), selection(92L, 60)))).hasSize(2);
    }

    @Test void proposalCannotForgeNutritionOrRecordDataAndLimitsCatalogSearches() {
        when(masters.search("걷기")).thenReturn(List.of(master(91L, "걷기")));
        var attempt = assembler.newAttempt(7L, null);
        for (int i = 0; i < 5; i++) assertThat(attempt.searchWorkoutCandidates("걷기")).hasSize(1);
        assertThat(attempt.searchWorkoutCandidates("걷기")).isEmpty();
        verify(masters, times(5)).search("걷기");
        attempt.selectWorkouts(List.of(selection(91L, 20)));
        assertThat(ChatPresentationCodec.encode(attempt.presentation())).doesNotContain("caloriesBurned", "exerciseRecordId", "bodyWeight");
        verifyNoInteractions(foods, health);
    }

    @Test void duplicateAndOverlongSnapshotWorkoutsAreRejectedByCodec() {
        var duplicate = new ChatPresentationResponse.WorkoutOption(91L, "걷기", 20, "편하게 시작");
        assertThat(snapshot(List.of(duplicate, duplicate)).isValid()).isFalse();
        assertThat(ChatPresentationCodec.encode(snapshot(List.of(duplicate, duplicate)))).isNull();
        assertThat(snapshot(List.of(new ChatPresentationResponse.WorkoutOption(91L, "걷기", 181, "편하게 시작"))).isValid()).isFalse();
    }

    private static ChatPresentationResponse snapshot(List<ChatPresentationResponse.WorkoutOption> workouts) {
        return new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("WORKOUT_OPTIONS", "추천 운동",
                "2026-10-10", "2026-10-10", null, null, List.of(), List.of(), List.of(), workouts)));
    }
    private static ChatPresentationAssembler.WorkoutSelection selection(long id, int minutes) {
        return new ChatPresentationAssembler.WorkoutSelection(id, minutes, "부담 없는 운동으로 시작해 보세요.");
    }
    private static ExerciseMasterSearchResponse master(long id, String name) {
        return new ExerciseMasterSearchResponse(id, name, ExerciseCategory.CARDIO, new BigDecimal("3.00"), ExerciseInputType.DURATION);
    }
}
