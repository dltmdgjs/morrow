package com.example.myserver.service.chatguard;

import com.example.myserver.service.ChatPresentationAssembler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

/** Read-only, attempt-local UI selections. They never create a food record or accept model nutrition. */
final class ChatMealPresentationTools {
    private ChatMealPresentationTools() {}

    static List<ToolCallback> callbacks(ChatPresentationAssembler.Attempt attempt, ObjectMapper mapper) {
        AtomicInteger searches = new AtomicInteger();
        AtomicInteger selections = new AtomicInteger();
        return List.of(
            callback("searchMealCatalog", "추천하려는 음식의 이름으로 영양정보가 확인된 음식 카탈로그를 검색합니다. "
                    + "검색 결과의 ID와 기본분량만 사용하세요. 기록을 저장하지 않습니다. 최대 3회입니다.",
                    """
                    {"type":"object","properties":{"keyword":{"type":"string"}},"required":["keyword"],"additionalProperties":false}
                    """, input -> {
                if (searches.incrementAndGet() > 3) return List.of();
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1 || !node.path("keyword").isTextual()) return List.of();
                String keyword = node.path("keyword").asText().strip();
                if (keyword.isEmpty() || keyword.length() > 60) return List.of();
                return attempt.searchMealCandidates(keyword);
            }, mapper),
            callback("showMealOptions", "검색된 카탈로그의 ID, 제안 분량, 추천 이유로 최대 3개 식단 비교 카드를 표시합니다. "
                    + "영양 수치는 서버가 계산합니다. DB에 식사 기록을 저장하지 않으며 사용자가 기록 화면에서 확인해야 합니다. 한 번만 호출합니다.",
                    """
                    {"type":"object","properties":{"meals":{"type":"array","maxItems":3,"items":{"type":"object","properties":{"foodMasterId":{"type":"integer"},"amount":{"type":"number"},"reason":{"type":"string"}},"required":["foodMasterId","amount","reason"],"additionalProperties":false}}},"required":["meals"],"additionalProperties":false}
                    """, input -> {
                if (selections.incrementAndGet() > 1) return List.of();
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1 || !node.path("meals").isArray()
                        || node.path("meals").size() == 0 || node.path("meals").size() > 3) return List.of();
                var selected = new ArrayList<ChatPresentationAssembler.MealSelection>();
                for (var meal : node.path("meals")) {
                    if (!meal.isObject() || meal.size() != 3 || !meal.path("foodMasterId").isIntegralNumber()
                            || !meal.path("foodMasterId").canConvertToLong() || !meal.path("amount").isNumber()
                            || !meal.path("reason").isTextual()) return List.of();
                    double amount = meal.path("amount").asDouble();
                    String reason = meal.path("reason").asText().strip();
                    if (!Double.isFinite(amount) || amount <= 0 || amount > 2000 || reason.isEmpty()
                            || reason.length() > 240 || meal.path("foodMasterId").asLong() <= 0) return List.of();
                    selected.add(new ChatPresentationAssembler.MealSelection(meal.path("foodMasterId").asLong(), amount, reason));
                }
                return attempt.selectMeals(selected);
            }, mapper));
    }

    private static ToolCallback callback(String name, String description, String schema,
            CheckedFunction operation, ObjectMapper mapper) {
        ToolDefinition definition = ToolDefinition.builder().name(name).description(description).inputSchema(schema).build();
        return new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() { return definition; }
            @Override public String call(String input) {
                // A bad optional visual input must not turn an otherwise readable answer into an error.
                if (input == null || input.length() > 4096) return "{\"items\":[],\"status\":\"INVALID_SELECTION\"}";
                try { return mapper.writeValueAsString(operation.apply(input)); }
                catch (Exception invalid) { return "{\"items\":[],\"status\":\"UNAVAILABLE\"}"; }
            }
        };
    }

    @FunctionalInterface private interface CheckedFunction { Object apply(String input) throws Exception; }
}
