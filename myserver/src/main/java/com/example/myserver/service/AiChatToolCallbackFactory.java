package com.example.myserver.service;

import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.AiChatToolDateRequest;
import com.example.myserver.exception.AiChatGenerationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** Creates only member-bound, read-only health tools with one shared attempt budget. */
@Component
public class AiChatToolCallbackFactory {
    static final int MAX_TOOL_INVOCATIONS = 5;

    private final AiHealthDataToolService healthData;
    private final ObjectMapper results;

    public AiChatToolCallbackFactory(AiHealthDataToolService healthData) {
        this(healthData, new ObjectMapper().registerModule(new JavaTimeModule()));
    }

    @Autowired
    public AiChatToolCallbackFactory(AiHealthDataToolService healthData, ObjectMapper mapper) {
        this.healthData = Objects.requireNonNull(healthData);
        // Spring AI's default result converter has its own mapper and serializes LocalDate
        // as [year,month,day]. Keep every member-bound record date ISO-8601, as the app,
        // factual registry and fresh-date verification expect; do not mutate the app mapper.
        this.results = mapper.copy().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public List<ToolCallback> create(Long memberId) {
        Objects.requireNonNull(memberId, "memberId가 필요합니다.");
        InvocationBudget budget = new InvocationBudget(MAX_TOOL_INVOCATIONS);

        return List.of(
                callback(
                        "getWeightHistory",
                        "포함 범위의 체중 기록을 날짜순으로 조회합니다. "
                                + "startDate와 endDate는 YYYY-MM-DD이며 최대 366일, 반환은 최대 366건입니다.",
                        AiChatToolDateRangeRequest.class,
                        request -> healthData.getWeightHistory(memberId, request),
                        budget),
                callback(
                        "getFoodRecords",
                        "포함 범위의 식단 기록을 날짜순으로 조회합니다. "
                                + "startDate와 endDate는 YYYY-MM-DD이며 최대 90일, 반환은 최대 200건입니다.",
                        AiChatToolDateRangeRequest.class,
                        request -> healthData.getFoodRecords(memberId, request),
                        budget),
                callback(
                        "getExerciseRecords",
                        "포함 범위의 운동 기록을 날짜순으로 조회합니다. "
                                + "startDate와 endDate는 YYYY-MM-DD이며 최대 90일, 반환은 최대 200건입니다.",
                        AiChatToolDateRangeRequest.class,
                        request -> healthData.getExerciseRecords(memberId, request),
                        budget),
                callback(
                        "getDailyRecord",
                        "지정한 하루의 체중, 영양, 식단, 운동 기록을 조회합니다. "
                                + "date는 YYYY-MM-DD이며 식단과 운동 목록은 각각 최대 200건입니다. "
                                + "recordCount, returnedCount, truncated로 일부 반환 여부를 확인합니다.",
                        AiChatToolDateRequest.class,
                        request -> healthData.getDailyRecord(memberId, request),
                        budget),
                callback(
                        "getHealthSummary",
                        "포함 범위의 체중, 영양, 운동, 기록률 요약을 조회합니다. "
                                + "startDate와 endDate는 YYYY-MM-DD이며 최대 366일입니다.",
                        AiChatToolDateRangeRequest.class,
                        request -> healthData.getHealthSummary(memberId, request),
                        budget));
    }

    private <I> ToolCallback callback(
            String name,
            String description,
            Class<I> inputType,
            Function<I, Object> function,
            InvocationBudget budget) {
        ToolCallback delegate = FunctionToolCallback
                .<I, Object>builder(name, function)
                .description(description)
                .inputType(inputType)
                .toolCallResultConverter((value, type) -> {
                    try { return results.writeValueAsString(value); }
                    catch (JsonProcessingException invalid) { throw new AiChatGenerationException(); }
                })
                .build();
        return new BudgetedToolCallback(delegate, budget);
    }

    private static final class InvocationBudget {
        private final int maximum;
        private final AtomicInteger invocations = new AtomicInteger();

        private InvocationBudget(int maximum) {
            this.maximum = maximum;
        }

        private void consume() {
            if (invocations.incrementAndGet() > maximum) {
                throw new AiChatGenerationException();
            }
        }
    }

    private record BudgetedToolCallback(
            ToolCallback delegate,
            InvocationBudget budget) implements ToolCallback {

        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            budget.consume();
            return delegate.call(toolInput);
        }

        @Override
        public String call(String toolInput, @Nullable ToolContext toolContext) {
            budget.consume();
            return delegate.call(toolInput, toolContext);
        }
    }
}
