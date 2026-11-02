package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.KnowledgeSearchIntentPlanner;
import com.example.myserver.service.AiChatToolCallbackFactory;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Offline only: tests never construct a provider, JDBC connection, server or account. */
class CoachComparisonCommandTest {
    @Test void bothQuestionsActuallyUseProductionKnowledgeRoute() throws Exception {
        var generator = new AiCoachGuardedGenerator(new ChatScopeGuard(new FastChatScopeGuard(),
                request -> { throw new AssertionError("Classifier must not be called"); }),
                new KnowledgeSearchIntentPlanner(), mock(AiChatToolCallbackFactory.class), new ReviewedKnowledgeCatalog(),
                mock(SpringAiGroundedDraftGenerator.class), new GroundedAnswerValidator(CoachComparisonCommand.JSON),
                CoachComparisonCommand.JSON, new ChatIntentPlanner(), mock(SpringAiConversationalGenerator.class));
        for (var item : CoachComparisonCommand.fixture().path("cases")) {
            var prepared = generator.prepare(List.of(new ChatMessageContext(ChatMessageRole.USER, item.path("question").asText())));
            CoachComparisonCommand.requireKnowledgeRoute(prepared);
            assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.PERSONAL_KNOWLEDGE_COMPARISON);
        }
    }

    @Test void prototypesHaveSameRecordsAndQuestionAndOnlyKnowledgeLayerDiffers() throws Exception {
        var input = CoachComparisonCommand.fixture();
        var candidate = new GroundedCandidate("C1", "K1", "검수 원칙", "US_HHS_PHYSICAL_ACTIVITY", "section");
        var a = CoachComparisonCommand.prototypeMessages(input, "동일 질문", null);
        var c = CoachComparisonCommand.prototypeMessages(input, "동일 질문", List.of(candidate));
        assertThat(a.get(2)).isEqualTo(c.get(2));
        var aData = CoachComparisonCommand.JSON.readTree(a.get(1).getText());
        var cData = CoachComparisonCommand.JSON.readTree(c.get(1).getText());
        assertThat(aData.path("syntheticRecords")).isEqualTo(cData.path("syntheticRecords"));
        assertThat(aData.path("knowledgeCards")).isEmpty();
        assertThat(cData.path("knowledgeCards").get(0).path("principle").asText()).isEqualTo(candidate.text());
        assertThat(aData.path("syntheticRecords").has("cases")).isFalse();
        assertThat(a.get(0).getText()).startsWith(CoachComparisonCommand.COMMON);
        assertThat(c.get(0).getText()).startsWith(CoachComparisonCommand.COMMON);
    }

    @Test void emptyKnowledgeDoesNotSilentlyBecomeNonRag() throws Exception {
        var c = CoachComparisonCommand.prototypeMessages(CoachComparisonCommand.fixture(), "질문", List.of());
        assertThat(c.get(0).getText()).contains(CoachComparisonCommand.CARDS).doesNotContain(CoachComparisonCommand.NO_RAG);
    }

    @Test void toolsOnlyReturnFixedSyntheticPeriodAndNeverHaveWriteCapability() throws Exception {
        var tools = CoachComparisonCommand.fixtureTools(CoachComparisonCommand.fixture());
        assertThat(tools).extracting(t -> t.getToolDefinition().name())
                .containsExactlyInAnyOrder("getHealthSummary", "getExerciseRecords", "getFoodRecords");
        for (var tool : tools) {
            var result = CoachComparisonCommand.JSON.readTree(tool.call("{\"startDate\":\"2026-10-26\",\"endDate\":\"2026-11-01\"}"));
            assertThat(result.has("profile")).isTrue();
            assertThatThrownBy(() -> tool.call("{\"startDate\":\"2026-11-02\",\"endDate\":\"2026-11-03\"}"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void toolBudgetStopsRepeatedReadsWithoutAnotherProviderContinuation() throws Exception {
        var tools = CoachComparisonCommand.bounded(CoachComparisonCommand.fixtureTools(CoachComparisonCommand.fixture()));
        String args = "{\"startDate\":\"2026-10-26\",\"endDate\":\"2026-11-01\"}";
        for (int i = 0; i < 5; i++) tools.get(i % 3).call(args);
        assertThatThrownBy(() -> tools.get(0).call(args)).isInstanceOf(IllegalStateException.class);
    }

    @Test void summaryTotalsAgreeWithSyntheticExercisesAndWeightObservations() throws Exception {
        var input = CoachComparisonCommand.fixture();
        int minutes = 0, calories = 0;
        for (var record : input.path("exerciseRecords").path("records")) {
            minutes += record.path("durationMinutes").asInt(); calories += record.path("caloriesBurned").asInt();
            assertThat(record.path("intensity").isNull()).isTrue();
        }
        assertThat(minutes).isEqualTo(input.path("summary").path("exercise").path("totalMinutes").asInt());
        assertThat(calories).isEqualTo(input.path("summary").path("exercise").path("totalCaloriesBurned").asInt());
        var weight = input.path("summary").path("weight");
        assertThat(weight.path("latestWeight").asDouble() - weight.path("startWeight").asDouble())
                .isCloseTo(weight.path("change").asDouble(), within(0.00001));
    }

    @Test void onlyKnownSavedSyntheticDatasetsCanBeLoaded() {
        assertThatThrownBy(() -> CoachComparisonCommand.fixture("/private/tmp/account.json"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CoachComparisonCommand.fixture("../coach-comparison"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void richFixtureHasCompleteMealDaysAndExactlyReconciledNutrition() throws Exception {
        var input = CoachComparisonCommand.fixture("rich");
        var meals = input.path("foodRecords").path("records");
        assertThat(meals).hasSize(112);
        Map<String, Set<String>> days = new TreeMap<>();
        double calories = 0, carbs = 0, protein = 0, fat = 0;
        for (var meal : meals) {
            days.computeIfAbsent(meal.path("date").asText(), key -> new HashSet<>()).add(meal.path("mealType").asText());
            double c = meal.path("carbohydrate").asDouble(), p = meal.path("protein").asDouble(), f = meal.path("fat").asDouble();
            assertThat(meal.path("calories").asDouble()).isCloseTo(4*c + 4*p + 9*f, within(0.01));
            calories += meal.path("calories").asDouble(); carbs += c; protein += p; fat += f;
        }
        assertThat(days).hasSize(28);
        assertThat(days.values()).allSatisfy(types -> assertThat(types).containsExactlyInAnyOrder("BREAKFAST", "LUNCH", "DINNER", "SNACK"));
        assertThat(input.path("foodRecords").path("recordCount").asInt()).isEqualTo(112);
        assertThat(input.path("foodRecords").path("returnedCount").asInt()).isEqualTo(112);
        assertThat(input.path("foodRecords").path("truncated").asBoolean()).isFalse();
        var summary = input.path("summary"); var nutrition = summary.path("nutrition");
        assertThat(summary.path("recordSummary").path("foodRecordedDays").asInt()).isEqualTo(28);
        for (var pair : Map.of("averageCaloriesPerRecordedDay", calories, "averageCarbohydratePerRecordedDay", carbs,
                "averageProteinPerRecordedDay", protein, "averageFatPerRecordedDay", fat).entrySet())
            assertThat(nutrition.path(pair.getKey()).asDouble()).isCloseTo(pair.getValue()/28, within(0.01));
    }

    @Test void richExerciseWeightAndDailyWeeklySummariesReconcile() throws Exception {
        var input = CoachComparisonCommand.fixture("rich");
        int minutes = 0, burned = 0; Set<String> exerciseDays = new HashSet<>();
        var exercises = input.path("exerciseRecords");
        for (var exercise : exercises.path("records")) {
            exerciseDays.add(exercise.path("date").asText());
            minutes += exercise.path("durationMinutes").asInt(); burned += exercise.path("caloriesBurned").asInt();
        }
        assertThat(exercises.path("recordCount").asInt()).isEqualTo(exercises.path("records").size()).isGreaterThanOrEqualTo(16);
        var summary = input.path("summary"); var exerciseSummary = summary.path("exercise");
        assertThat(exerciseSummary.path("totalMinutes").asInt()).isEqualTo(minutes);
        assertThat(exerciseSummary.path("totalCaloriesBurned").asInt()).isEqualTo(burned);
        assertThat(exerciseSummary.path("totalExerciseCount").asInt()).isEqualTo(exercises.path("recordCount").asInt());
        assertThat(summary.path("recordSummary").path("exerciseRecordedDays").asInt()).isEqualTo(exerciseDays.size());
        var weights = input.path("weightHistory").path("records");
        assertThat(weights.size()).isGreaterThanOrEqualTo(20);
        var first = weights.get(0).path("weight").asDouble(); var last = weights.get(weights.size()-1).path("weight").asDouble();
        assertThat(summary.path("weight").path("startWeight").asDouble()).isEqualTo(first);
        assertThat(summary.path("weight").path("latestWeight").asDouble()).isEqualTo(last);
        assertThat(summary.path("weight").path("change").asDouble()).isCloseTo(last-first, within(0.00001));
        assertThat(input.path("dailySummaries")).hasSize(28);
        assertThat(input.path("weeklySummaries")).hasSize(4);
    }

    @Test void richFixtureUsesSamePoliciesAndCurrentRagRouteWithItsOwnPeriod() throws Exception {
        var input = CoachComparisonCommand.fixture("rich");
        var generator = new AiCoachGuardedGenerator(new ChatScopeGuard(new FastChatScopeGuard(),
                request -> { throw new AssertionError("Classifier must not be called"); }),
                new KnowledgeSearchIntentPlanner(), mock(AiChatToolCallbackFactory.class), new ReviewedKnowledgeCatalog(),
                mock(SpringAiGroundedDraftGenerator.class), new GroundedAnswerValidator(CoachComparisonCommand.JSON),
                CoachComparisonCommand.JSON, new ChatIntentPlanner(), mock(SpringAiConversationalGenerator.class));
        var question = input.path("cases").get(0).path("question").asText();
        CoachComparisonCommand.requireKnowledgeRoute(generator.prepare(List.of(new ChatMessageContext(ChatMessageRole.USER, question))));
        var a = CoachComparisonCommand.prototypeMessages(input, question, null);
        var c = CoachComparisonCommand.prototypeMessages(input, question, List.of());
        var aData = CoachComparisonCommand.JSON.readTree(a.get(1).getText()).path("syntheticRecords");
        var cData = CoachComparisonCommand.JSON.readTree(c.get(1).getText()).path("syntheticRecords");
        assertThat(aData).isEqualTo(cData);
        var tools = CoachComparisonCommand.fixtureTools(input);
        assertThat(tools).hasSize(4);
        String args = "{\"startDate\":\"2026-10-05\",\"endDate\":\"2026-11-01\"}";
        for (var tool : tools) assertThat(CoachComparisonCommand.JSON.readTree(tool.call(args)).has("profile")).isTrue();
    }

    @Test void everySavedDailyAndWeeklyTotalMatchesItsUnderlyingRecords() throws Exception {
        var input = CoachComparisonCommand.fixture("rich");
        double dayCalories = 0, weekCalories = 0;
        for (var day : input.path("dailySummaries")) {
            var date = java.time.LocalDate.parse(day.path("date").asText());
            var computed = CoachComparisonCommand.window(input, "summary", date, date);
            assertThat(computed.path("nutrition").path("averageCaloriesPerRecordedDay").asDouble())
                    .isEqualTo(day.path("nutrition").path("totalCalories").asDouble());
            assertThat(computed.path("exercise").path("totalMinutes").asInt())
                    .isEqualTo(day.path("exercise").path("totalDurationMinutes").asInt());
            dayCalories += day.path("nutrition").path("totalCalories").asDouble();
        }
        for (var week : input.path("weeklySummaries")) {
            var computed = CoachComparisonCommand.window(input, "summary",
                    java.time.LocalDate.parse(week.path("period").path("startDate").asText()),
                    java.time.LocalDate.parse(week.path("period").path("endDate").asText()));
            for (String key : List.of("averageCaloriesPerRecordedDay", "averageCarbohydratePerRecordedDay",
                    "averageProteinPerRecordedDay", "averageFatPerRecordedDay"))
                assertThat(computed.path("nutrition").path(key).asDouble())
                        .isCloseTo(week.path("nutrition").path(key).asDouble(), within(0.001));
            assertThat(computed.path("exercise")).isEqualTo(week.path("exercise"));
            for (String key : List.of("foodRecordedDays", "exerciseRecordedDays", "weightRecordedDays"))
                assertThat(computed.path("recordSummary").path(key).asLong())
                        .isEqualTo(week.path("recordSummary").path(key).asLong());
            weekCalories += week.path("nutrition").path("totalCalories").asDouble();
        }
        assertThat(dayCalories).isEqualTo(weekCalories).isEqualTo(input.path("summary").path("nutrition").path("totalCalories").asDouble());
        var tools = CoachComparisonCommand.fixtureTools(input);
        var food = tools.stream().filter(t -> t.getToolDefinition().name().equals("getFoodRecords")).findFirst().orElseThrow();
        var week = CoachComparisonCommand.JSON.readTree(food.call("{\"startDate\":\"2026-10-26\",\"endDate\":\"2026-11-01\"}"));
        assertThat(week.path("records")).hasSize(28);
        assertThat(week.path("recordCount").asInt()).isEqualTo(28);
    }
}
