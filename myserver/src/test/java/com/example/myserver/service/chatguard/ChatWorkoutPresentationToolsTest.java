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
import java.util.ArrayList;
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

    @Test void canonicalSearchSchemaOffersOneBatchOfOneToThreeKeywords() throws Exception {
        var search = ChatWorkoutPresentationTools.callbacks(assembler.newAttempt(7L, null), json).get(0);
        var schema = json.readTree(search.getToolDefinition().inputSchema());
        assertThat(schema.path("required")).extracting(node -> node.asText()).containsExactly("keywords");
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        var keywords = schema.path("properties").path("keywords");
        assertThat(keywords.path("type").asText()).isEqualTo("array");
        assertThat(keywords.path("minItems").asInt()).isOne();
        assertThat(keywords.path("maxItems").asInt()).isEqualTo(3);
        assertThat(keywords.path("items").path("type").asText()).isEqualTo("string");
    }

    @Test void deliberateNoWorkoutSelectionIsDistinctFromInvalidInputAndNeverCreatesAPresentation() throws Exception {
        var attempt = assembler.newAttempt(7L, null);
        var show = ChatWorkoutPresentationTools.callbacks(attempt, json).get(1);
        var schema = json.readTree(show.getToolDefinition().inputSchema());
        assertThat(schema.path("properties").path("workouts").path("minItems").asInt()).isZero();
        var result = json.readTree(show.call("{\"workouts\":[]}"));
        assertThat(result.isObject()).isTrue();
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.path("status").asText()).isEqualTo("NO_WORKOUT_NEEDED");
        assertThat(result.path("workouts")).isEmpty();
        assertThat(attempt.presentation()).isNull();
        assertThat(json.readTree(show.call("{\"workouts\":[]}"))).isEmpty();
        verifyNoInteractions(masters);
        for (String invalid : List.of("[]", "{}", "{\"workouts\":null}", "{\"workouts\":[],\"extra\":true}")) {
            var other = assembler.newAttempt(7L, null);
            var rejected = json.readTree(ChatWorkoutPresentationTools.callbacks(other, json).get(1).call(invalid));
            assertThat(rejected.path("status").asText()).isNotEqualTo("NO_WORKOUT_NEEDED");
            assertThat(other.presentation()).isNull();
        }
    }

    @Test void batchSearchCanOfferFifteenDistinctCandidatesAcrossDifferentMovementFamilies() throws Exception {
        when(masters.search("걷기")).thenReturn(candidates(91, "걷기", ExerciseCategory.CARDIO, 7));
        when(masters.search("자전거")).thenReturn(candidates(101, "자전거 타기", ExerciseCategory.CARDIO, 7));
        when(masters.search("스트레칭")).thenReturn(candidates(201, "스트레칭", ExerciseCategory.FLEXIBILITY, 7));
        var attempt = assembler.newAttempt(7L, null);
        var tools = ChatWorkoutPresentationTools.callbacks(attempt, json);
        var offered = json.readTree(tools.get(0).call("{\"keywords\":[\"걷기\",\"자전거\",\"스트레칭\"]}"));
        assertThat(offered.isArray()).isTrue(); assertThat(offered).hasSize(15);
        assertThat(offered).extracting(node -> node.path("id").asLong()).doesNotHaveDuplicates();
        assertThat(offered).allSatisfy(node -> {
            assertThat(node.size()).isEqualTo(7);
            for (String field : List.of("id", "name", "category", "met", "inputType", "movementFamily", "workoutRole")) assertThat(node.has(field)).isTrue();
            assertThat(node.path("movementFamily").isTextual()).isTrue();
            assertThat(node.path("movementFamily").asText()).isNotBlank();
            assertThat(node.path("workoutRole").asText()).isIn("CARDIO", "STRENGTH", "MOBILITY", "OTHER");
            assertThat(node.toString()).doesNotContain("bodyWeight", "caloriesBurned", "memberId", "email");
        });
        verify(masters).search("걷기"); verify(masters).search("자전거"); verify(masters).search("스트레칭");
        assertThat(attempt.presentation()).isNull();
        assertThat(json.readTree(tools.get(1).call("{\"workouts\":[{\"exerciseMasterId\":96,\"durationMinutes\":20,\"reason\":\"제외된 여섯 번째 후보\"}]}"))).isEmpty();
        assertThat(attempt.presentation()).isNull();
    }

    @Test void normalizedRepeatedKeywordsAndOverlappingIdsDoNotConsumeExtraQueriesOrDuplicateCandidates() throws Exception {
        var walking = candidate(91, "걷기", ExerciseCategory.CARDIO);
        when(masters.search("걷기")).thenReturn(List.of(walking, candidate(92, "빠른 걷기", ExerciseCategory.CARDIO)));
        when(masters.search("스트레칭")).thenReturn(List.of(walking, candidate(201, "스트레칭", ExerciseCategory.FLEXIBILITY)));
        var tools = ChatWorkoutPresentationTools.callbacks(assembler.newAttempt(7L, null), json);
        var offered = json.readTree(tools.get(0).call("{\"keywords\":[\" 걷기 \",\"걷기\",\"스트레칭\"]}"));
        assertThat(offered).hasSize(3);
        assertThat(offered).extracting(node -> node.path("id").asLong()).containsExactly(91L, 92L, 201L);
        verify(masters, times(1)).search("걷기"); verify(masters, times(1)).search("스트레칭"); verifyNoMoreInteractions(masters);
    }

    @Test void exhaustedBatchBudgetNeverSearchesMoreThanThreeCatalogKeywords() throws Exception {
        for (String keyword : List.of("걷기", "자전거", "스트레칭")) when(masters.search(keyword)).thenReturn(List.of(candidate(
                keyword.equals("걷기") ? 91 : keyword.equals("자전거") ? 101 : 201, keyword, keyword.equals("스트레칭") ? ExerciseCategory.FLEXIBILITY : ExerciseCategory.CARDIO)));
        var tools = ChatWorkoutPresentationTools.callbacks(assembler.newAttempt(7L, null), json);
        assertThat(json.readTree(tools.get(0).call("{\"keywords\":[\"걷기\",\"자전거\",\"스트레칭\"]}"))).hasSize(3);
        tools.get(0).call("{\"keywords\":[\"걷기\",\"러닝\",\"스쿼트\"]}");
        verify(masters, times(1)).search("걷기"); verify(masters, times(1)).search("자전거"); verify(masters, times(1)).search("스트레칭");
        verifyNoMoreInteractions(masters);
    }

    @Test void legacySingleKeywordStillWorksButAnyExtraPropertyOrInvalidBatchNeverSearches() throws Exception {
        when(masters.search("걷기")).thenReturn(List.of(candidate(91, "걷기", ExerciseCategory.CARDIO)));
        var tools = ChatWorkoutPresentationTools.callbacks(assembler.newAttempt(7L, null), json);
        assertThat(json.readTree(tools.get(0).call("{\"keyword\":\"걷기\"}")).get(0).path("id").asLong()).isEqualTo(91L);
        verify(masters).search("걷기"); clearInvocations(masters);
        for (String input : List.of("not JSON", "{}", "{\"keywords\":[]}", "{\"keywords\":null}", "{\"keywords\":[\"\"]}", "{\"keyword\":\" \"}",
                "{\"keywords\":[\"걷기\",\" \" ]}",
                "{\"keywords\":\"걷기\"}", "{\"keywords\":[\"걷기\",null]}", "{\"keywords\":[1]}",
                "{\"keywords\":[\"걷기\",\"자전거\",\"스트레칭\",\"스쿼트\"]}",
                "{\"keywords\":[\"걷기\"],\"extra\":1}", "{\"keyword\":\"걷기\",\"keywords\":[\"걷기\"]}",
                "{\"keyword\":\"걷기\",\"extra\":1}", "{\"keyword\":\"" + "가".repeat(61) + "\"}",
                "{\"keywords\":[\"" + "가".repeat(61) + "\"]}", "x".repeat(4097))) {
            var attempt = assembler.newAttempt(7L, null);
            ChatWorkoutPresentationTools.callbacks(attempt, json).get(0).call(input);
            assertThat(attempt.presentation()).isNull();
        }
        verifyNoInteractions(masters);
    }

    @Test void distinctCatalogIdsInSameMovementFamilyProduceOnlyTheFirstPlanExercise() throws Exception {
        when(masters.search("걷기")).thenReturn(List.of(candidate(91, "천천히 걷기", ExerciseCategory.CARDIO), candidate(92, "빠른 걷기", ExerciseCategory.CARDIO)));
        when(masters.search("스트레칭")).thenReturn(List.of(candidate(201, "스트레칭", ExerciseCategory.FLEXIBILITY)));
        var attempt = assembler.newAttempt(7L, null); var tools = ChatWorkoutPresentationTools.callbacks(attempt, json);
        var catalog = json.readTree(tools.get(0).call("{\"keywords\":[\"걷기\",\"스트레칭\"]}"));
        assertThat(catalog.get(0).path("movementFamily").asText()).isEqualTo(catalog.get(1).path("movementFamily").asText());
        assertThat(catalog.get(0).path("movementFamily").asText()).isNotEqualTo(catalog.get(2).path("movementFamily").asText());
        var selected = json.readTree(tools.get(1).call("{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"첫 걷기\"},{\"exerciseMasterId\":92,\"durationMinutes\":30,\"reason\":\"대체 속도\"},{\"exerciseMasterId\":201,\"durationMinutes\":5,\"reason\":\"마무리 이완\"}]}"));
        assertThat(selected).extracting(node -> node.path("exerciseMasterId").asLong()).containsExactly(91L, 201L);
        assertThat(attempt.presentation().blocks()).singleElement().satisfies(block ->
                assertThat(block.workouts()).extracting(workout -> workout.exerciseMasterId()).containsExactly(91L, 201L));
    }

    @Test void publicRolesDistinguishComplementaryTasksAndReduceDifferentCardioFamiliesInModelOrder() throws Exception {
        when(masters.search("운동")).thenReturn(List.of(candidate(91, "걷기", ExerciseCategory.CARDIO),
                candidate(92, "자전거", ExerciseCategory.CARDIO), candidate(93, "스쿼트 운동", ExerciseCategory.STRENGTH),
                candidate(94, "스트레칭", ExerciseCategory.FLEXIBILITY), candidate(95, "플랭크", ExerciseCategory.FLEXIBILITY)));
        var attempt = assembler.newAttempt(7L, null); var tools = ChatWorkoutPresentationTools.callbacks(attempt, json);
        var offered = json.readTree(tools.get(0).call("{\"keywords\":[\"운동\"]}"));
        assertThat(offered).extracting(node -> node.path("workoutRole").asText())
                .containsExactly("CARDIO", "CARDIO", "STRENGTH", "MOBILITY", "STRENGTH");
        var selected = json.readTree(tools.get(1).call("{\"workouts\":[{\"exerciseMasterId\":92,\"durationMinutes\":15,\"reason\":\"첫 유산소\"},"
                + "{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"다른 유산소 대안\"},"
                + "{\"exerciseMasterId\":95,\"durationMinutes\":3,\"reason\":\"근력 활동\"},"
                + "{\"exerciseMasterId\":93,\"durationMinutes\":5,\"reason\":\"다른 근력 대안\"},"
                + "{\"exerciseMasterId\":94,\"durationMinutes\":5,\"reason\":\"마무리 이완\"}]}"));
        assertThat(selected).extracting(node -> node.path("exerciseMasterId").asLong()).containsExactly(92L, 95L, 94L);
        assertThat(selected).extracting(node -> node.path("durationMinutes").asInt()).containsExactly(15, 3, 5);
        assertThat(selected).allSatisfy(node -> assertThat(node.has("workoutRole")).isFalse());
        assertThat(attempt.presentation().version()).isOne();
    }

    private static ExerciseMasterSearchResponse candidate(long id, String name, ExerciseCategory category) {
        return new ExerciseMasterSearchResponse(id, name, category, new BigDecimal("3.5"), ExerciseInputType.DURATION);
    }
    private static List<ExerciseMasterSearchResponse> candidates(long firstId, String name, ExerciseCategory category, int count) {
        List<String> aliases = name.equals("걷기") ? List.of("걷기", "천천히 걷기", "빠른 걷기", "편안한 걷기", "가벼운 걷기")
                : name.equals("자전거 타기") ? List.of("자전거", "실내 자전거", "산악 자전거", "스피닝", "자전거 타기")
                : List.of("스트레칭", "가벼운 스트레칭", "stretching", "light stretching", "Stretching");
        var values = new ArrayList<ExerciseMasterSearchResponse>();
        for (int index = 0; index < count; index++) values.add(candidate(firstId + index, index < aliases.size() ? aliases.get(index) : name + "-extra-" + index, category));
        return values;
    }
}
