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
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"), master(92L, "스쿼트 운동")));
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

    @Test void walkingSpeedAlternativesKeepTheFirstModelChoiceWithoutAddingTheirMinutes() {
        when(masters.search("걷기")).thenReturn(List.of(master(91L, "걷기"), master(92L, "천천히 걷기"), master(93L, "빠른 걷기")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("걷기");
        var selected = attempt.selectWorkouts(List.of(
                new ChatPresentationAssembler.WorkoutSelection(93L, 15, "모델이 먼저 고른 활동이에요."),
                selection(92L, 25), selection(91L, 20)));
        assertThat(selected).singleElement().satisfies(workout -> {
            assertThat(workout.exerciseMasterId()).isEqualTo(93L);
            assertThat(workout.name()).isEqualTo("빠른 걷기");
            assertThat(workout.durationMinutes()).isEqualTo(15);
            assertThat(workout.reason()).isEqualTo("모델이 먼저 고른 활동이에요.");
        });
        assertThat(attempt.presentation().blocks().get(0).workouts()).isEqualTo(selected);
        verifyNoInteractions(foods, health);
    }

    @Test void indoorOutdoorAndMountainCyclingAreAlternativesNotThreeChecklistItems() {
        when(masters.search("자전거")).thenReturn(List.of(master(91L, "실내 자전거"), master(92L, "자전거"), master(93L, "산악 자전거")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("자전거");
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 20), selection(92L, 25), selection(93L, 30))))
                .singleElement().satisfies(workout -> {
                    assertThat(workout.exerciseMasterId()).isEqualTo(91L);
                    assertThat(workout.durationMinutes()).isEqualTo(20);
                });
        verifyNoInteractions(foods, health);
    }

    @Test void runningJoggingStretchingAndGeneralStrengthVariantsReduceWithinTheirOwnFamilies() {
        for (List<String> names : List.of(List.of("러닝", "조깅", "가벼운 러닝"),
                List.of("스트레칭", "가벼운 스트레칭"),
                List.of("근력 운동 일반", "고강도 근력 운동", "웨이트 트레이닝"))) {
            when(masters.search("운동")).thenReturn(java.util.stream.IntStream.range(0, names.size())
                    .mapToObj(index -> master(91L + index, names.get(index))).toList());
            var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
            var selected = attempt.selectWorkouts(java.util.stream.IntStream.range(0, names.size())
                    .mapToObj(index -> selection(91L + index, 10 + index)).toList());
            assertThat(selected).singleElement().satisfies(workout -> {
                assertThat(workout.name()).isEqualTo(names.get(0));
                assertThat(workout.durationMinutes()).isEqualTo(10);
            });
        }
        verifyNoInteractions(foods, health);
    }

    @Test void walkingSquatsAndStretchingStayDistinctAndASingleWorkoutIsStillValid() {
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"), master(92L, "스쿼트 운동"), master(93L, "스트레칭")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 20), selection(92L, 5), selection(93L, 5))))
                .extracting(ChatPresentationResponse.WorkoutOption::name).containsExactly("걷기", "스쿼트 운동", "스트레칭");
        assertThat(attempt.presentation().isValid()).isTrue();
        var single = assembler.newAttempt(7L, null); single.searchWorkoutCandidates("운동");
        assertThat(single.selectWorkouts(List.of(selection(92L, 5)))).singleElement();
        assertThat(single.presentation().isValid()).isTrue();
        verifyNoInteractions(foods, health);
    }

    @Test void walkingAndCyclingShareOneCardioRoleWithoutCombiningTheirPlannedMinutes() {
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"), master(92L, "자전거"),
                master(93L, "스쿼트 운동"), master(94L, "스트레칭")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
        var selected = attempt.selectWorkouts(List.of(selection(92L, 15), selection(91L, 20),
                selection(93L, 5), selection(94L, 5)));
        assertThat(selected).extracting(ChatPresentationResponse.WorkoutOption::exerciseMasterId).containsExactly(92L, 93L, 94L);
        assertThat(selected).extracting(ChatPresentationResponse.WorkoutOption::durationMinutes).containsExactly(15, 5, 5);
        assertThat(attempt.presentation().isValid()).isTrue();
        verifyNoInteractions(foods, health);
    }

    @Test void plankIsStrengthRatherThanAnotherMobilityTaskEvenWhenItsCatalogCategoryIsFlexibility() {
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"),
                new ExerciseMasterSearchResponse(92L, "플랭크", ExerciseCategory.FLEXIBILITY, new BigDecimal("3.00"), ExerciseInputType.DURATION),
                master(93L, "스쿼트 운동"), master(94L, "스트레칭")));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 20), selection(92L, 3), selection(93L, 5), selection(94L, 5))))
                .extracting(ChatPresentationResponse.WorkoutOption::name).containsExactly("걷기", "플랭크", "스트레칭");
        verifyNoInteractions(foods, health);
    }

    @Test void oneAvailableExerciseRemainsValidAndUnknownNamesCannotBecomeInventedRoleTasks() {
        when(masters.search("운동")).thenReturn(List.of(new ExerciseMasterSearchResponse(91L, "합성 운동 하나", ExerciseCategory.OTHER,
                new BigDecimal("3.00"), ExerciseInputType.DURATION),
                new ExerciseMasterSearchResponse(92L, "합성 운동 둘", ExerciseCategory.SPORTS,
                        new BigDecimal("3.00"), ExerciseInputType.DURATION)));
        var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
        assertThat(attempt.selectWorkouts(List.of(selection(91L, 5), selection(92L, 10))))
                .singleElement().satisfies(workout -> {
                    assertThat(workout.exerciseMasterId()).isEqualTo(91L);
                    assertThat(workout.name()).isEqualTo("합성 운동 하나");
                    assertThat(workout.durationMinutes()).isEqualTo(5);
                });
        assertThat(attempt.presentation().isValid()).isTrue();
        verifyNoInteractions(foods, health);
    }

    @Test void familyReductionNeverHidesAnInvalidIdDurationReasonOrOriginalTotal() {
        when(masters.search("걷기")).thenReturn(List.of(master(91L, "걷기"), master(92L, "빠른 걷기")));
        for (var input : List.of(
                List.of(selection(91L, 20), selection(999L, 20)),
                List.of(selection(91L, 20), selection(92L, 0)),
                List.of(selection(91L, 20), selection(92L, 181)),
                List.of(selection(91L, 100), selection(92L, 180)),
                List.of(selection(91L, 20), new ChatPresentationAssembler.WorkoutSelection(92L, 20, " ")),
                List.of(selection(91L, 20), selection(91L, 25)))) {
            var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("걷기");
            assertThat(attempt.selectWorkouts(input)).isEmpty();
            assertThat(attempt.presentation()).isNull();
        }
        verifyNoInteractions(foods, health);
    }

    @Test void roleReductionAlsoRejectsInvalidAlternativesAndOriginalTotalsBeforeDroppingCycling() {
        when(masters.search("운동")).thenReturn(List.of(master(91L, "걷기"), master(92L, "자전거"), master(93L, "스쿼트 운동")));
        for (var input : List.of(List.of(selection(91L, 20), selection(92L, 0)),
                List.of(selection(91L, 20), selection(92L, 181)),
                List.of(selection(91L, 120), selection(92L, 120), selection(93L, 1)),
                List.of(selection(91L, 20), new ChatPresentationAssembler.WorkoutSelection(92L, 20, " ")))) {
            var attempt = assembler.newAttempt(7L, null); attempt.searchWorkoutCandidates("운동");
            assertThat(attempt.selectWorkouts(input)).isEmpty(); assertThat(attempt.presentation()).isNull();
        }
        verifyNoInteractions(foods, health);
    }

    @Test void storedLegacyVariantCardsStillDecodeUnchangedAfterNewRecommendationPolicy() {
        var old = snapshot(List.of(new ChatPresentationResponse.WorkoutOption(91L, "걷기", 20, "기존 추천"),
                new ChatPresentationResponse.WorkoutOption(92L, "천천히 걷기", 15, "기존 추천"),
                new ChatPresentationResponse.WorkoutOption(93L, "빠른 걷기", 10, "기존 추천")));
        assertThat(old.isValid()).isTrue();
        String encoded = ChatPresentationCodec.encode(old);
        assertThat(encoded).isNotNull();
        assertThat(ChatPresentationCodec.decode(encoded)).isEqualTo(old);
        assertThat(ChatPresentationCodec.historyContext(encoded)).contains("걷기", "천천히 걷기", "빠른 걷기");
        verifyNoInteractions(foods, health, masters);
    }

    private static ChatPresentationResponse snapshot(List<ChatPresentationResponse.WorkoutOption> workouts) {
        return new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("WORKOUT_OPTIONS", "추천 운동",
                "2026-10-10", "2026-10-10", null, null, List.of(), List.of(), List.of(), workouts)));
    }
    private static ChatPresentationAssembler.WorkoutSelection selection(long id, int minutes) {
        return new ChatPresentationAssembler.WorkoutSelection(id, minutes, "부담 없는 운동으로 시작해 보세요.");
    }
    private static ExerciseMasterSearchResponse master(long id, String name) {
        ExerciseCategory category = name.equals("스쿼트 운동") ? ExerciseCategory.STRENGTH : ExerciseCategory.CARDIO;
        return new ExerciseMasterSearchResponse(id, name, category, new BigDecimal("3.00"), ExerciseInputType.DURATION);
    }
}
