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
}
