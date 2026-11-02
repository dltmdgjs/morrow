package com.example.myserver.service;

import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.AiChatToolDateRequest;
import com.example.myserver.dto.chat.tool.DailyRecordToolResult;
import com.example.myserver.dto.chat.tool.ExerciseRecordsToolResult;
import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiChatToolCallbackFactoryTest {
    private final AiHealthDataToolService healthData = mock(AiHealthDataToolService.class);
    private final AiChatToolCallbackFactory factory = new AiChatToolCallbackFactory(healthData);

    @Test
    void exposesOnlyFiveReadOnlyHealthToolsWithoutMemberIdInSchemas() {
        List<ToolCallback> callbacks = factory.create(41L);

        assertThat(callbacks)
                .extracting(callback -> callback.getToolDefinition().name())
                .containsExactly(
                        "getWeightHistory",
                        "getFoodRecords",
                        "getExerciseRecords",
                        "getDailyRecord",
                        "getHealthSummary");
        assertThat(callbacks)
                .allSatisfy(callback -> assertThat(
                                callback.getToolDefinition().inputSchema())
                        .doesNotContainIgnoringCase("memberId"));
        assertThat(schema(callbacks, "getDailyRecord"))
                .contains("date")
                .doesNotContain("startDate", "endDate");
        assertThat(schema(callbacks, "getWeightHistory"))
                .contains("startDate", "endDate")
                .doesNotContainIgnoringCase("memberId");
    }

    @Test
    void ignoresInjectedMemberIdAndUsesThePrivateCapturedMember() {
        ToolCallback callback = callback(factory.create(41L), "getWeightHistory");

        callback.call("""
                {"startDate":"2026-08-01","endDate":"2026-08-23","memberId":999}
                """);

        verify(healthData).getWeightHistory(
                eq(41L),
                eq(new AiChatToolDateRangeRequest("2026-08-01", "2026-08-23")));
    }

    @Test
    void sharesOneFiveInvocationBudgetAcrossAllToolsInARequest() {
        List<ToolCallback> callbacks = factory.create(41L);

        callback(callbacks, "getWeightHistory").call(rangeInput());
        callback(callbacks, "getFoodRecords").call(rangeInput());
        callback(callbacks, "getExerciseRecords").call(rangeInput());
        callback(callbacks, "getDailyRecord").call("{\"date\":\"2026-08-23\"}");
        callback(callbacks, "getHealthSummary").call(rangeInput());

        assertThatThrownBy(() -> callback(callbacks, "getDailyRecord")
                .call("{\"date\":\"2026-08-23\"}"))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @Test
    void eachFactoryCallGetsAnIndependentInvocationBudget() {
        List<ToolCallback> first = factory.create(41L);
        List<ToolCallback> second = factory.create(41L);

        for (int invocation = 0;
                invocation < AiChatToolCallbackFactory.MAX_TOOL_INVOCATIONS;
                invocation++) {
            callback(first, "getDailyRecord").call("{\"date\":\"2026-08-23\"}");
        }

        assertThat(callback(second, "getDailyRecord")
                .call("{\"date\":\"2026-08-23\"}"))
                .isEqualTo("null");
    }

    @Test
    void actualDailyAndRangeDtosExposeIsoDateStringsRatherThanJacksonTimestampArrays() throws Exception {
        LocalDate date = LocalDate.of(2026, 8, 23), start = LocalDate.of(2026, 8, 1);
        var daily = new DailyRecordToolResult(date, new BigDecimal("70"),
                new DailyRecordToolResult.NutritionFact(0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO),
                new DailyRecordToolResult.ExerciseSummaryFact(82, 20), 0, 0, false, List.of(), 1, 1, false,
                List.of(new DailyRecordToolResult.ExerciseFact("걷기", 20, 82)));
        when(healthData.getDailyRecord(41L, new AiChatToolDateRequest("2026-08-23"))).thenReturn(daily);
        when(healthData.getExerciseRecords(41L, new AiChatToolDateRangeRequest("2026-08-01", "2026-08-23")))
                .thenReturn(new ExerciseRecordsToolResult(start, date, 1, 1, false,
                        List.of(new ExerciseRecordsToolResult.ExerciseFact(date, "걷기", 20, 82))));
        List<ToolCallback> callbacks = factory.create(41L);
        var mapper = new ObjectMapper();
        var dailyJson = mapper.readTree(callback(callbacks, "getDailyRecord").call("{\"date\":\"2026-08-23\"}"));
        assertThat(dailyJson.path("date").isTextual()).isTrue();
        assertThat(dailyJson.path("date").asText()).isEqualTo("2026-08-23");
        assertThat(dailyJson.path("exerciseRecordCount").asInt()).isOne();
        assertThat(dailyJson.path("exerciseReturnedCount").asInt()).isOne();
        assertThat(dailyJson.path("exerciseTruncated").isBoolean()).isTrue();
        assertThat(dailyJson.path("exerciseTruncated").asBoolean()).isFalse();
        assertThat(dailyJson.path("exercises").get(0).path("exerciseName").asText()).isEqualTo("걷기");
        var rangeJson = mapper.readTree(callback(callbacks, "getExerciseRecords").call(rangeInput()));
        assertThat(rangeJson.path("startDate").isTextual()).isTrue();
        assertThat(rangeJson.path("endDate").isTextual()).isTrue();
        assertThat(rangeJson.path("records").get(0).path("date").isTextual()).isTrue();
        assertThat(rangeJson.path("startDate").asText()).isEqualTo("2026-08-01");
        assertThat(rangeJson.path("endDate").asText()).isEqualTo("2026-08-23");
        assertThat(rangeJson.path("records").get(0).path("date").asText()).isEqualTo("2026-08-23");
        verify(healthData).getDailyRecord(41L, new AiChatToolDateRequest("2026-08-23"));
        verify(healthData).getExerciseRecords(41L, new AiChatToolDateRangeRequest("2026-08-01", "2026-08-23"));
    }

    @Test
    void creatingToolsNeverSearchesKnowledgeOrQueriesMemberRecords() {
        factory.create(41L);
        verifyNoInteractions(healthData);
    }

    @Test
    void constructorAndToolSurfaceHaveNoKnowledgeDependency() {
        var callbacks = factory.create(41L);
        assertThat(callbacks).extracting(item -> item.getToolDefinition().name())
                .doesNotContain("searchHealthKnowledge");
        callbacks.forEach(item -> assertThat(item.getToolDefinition().inputSchema())
                .doesNotContain("sourceId", "population", "topK", "query"));
        for (var constructor : AiChatToolCallbackFactory.class.getConstructors())
            assertThat(constructor.getParameterTypes()).doesNotContain(HealthKnowledgeRetriever.class);
        verifyNoInteractions(healthData);
    }

    @Test
    void contextAwareInvocationsShareTheHealthOnlyBudget() {
        var callbacks = factory.create(41L);
        for (int count = 0; count < AiChatToolCallbackFactory.MAX_TOOL_INVOCATIONS; count++)
            callback(callbacks, "getDailyRecord").call("{\"date\":\"2026-08-23\"}", new ToolContext(Map.of()));
        assertThatThrownBy(() -> callback(callbacks, "getDailyRecord")
                .call("{\"date\":\"2026-08-23\"}", new ToolContext(Map.of())))
                .isInstanceOf(AiChatGenerationException.class);
        verify(healthData, times(AiChatToolCallbackFactory.MAX_TOOL_INVOCATIONS))
                .getDailyRecord(41L, new AiChatToolDateRequest("2026-08-23"));
    }

    private static String rangeInput() {
        return "{\"startDate\":\"2026-08-01\",\"endDate\":\"2026-08-23\"}";
    }

    private static String schema(List<ToolCallback> callbacks, String name) {
        return callback(callbacks, name).getToolDefinition().inputSchema();
    }

    private static ToolCallback callback(List<ToolCallback> callbacks, String name) {
        return callbacks.stream()
                .filter(callback -> callback.getToolDefinition().name().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
