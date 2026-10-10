package com.example.myserver.service.chatguard;

import com.example.myserver.service.ChatPresentationAssembler;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

/** Public catalog selection only. Explicit app confirmation, not the model, saves a plan. */
final class ChatWorkoutPresentationTools {
    private ChatWorkoutPresentationTools() {}

    static List<ToolCallback> callbacks(ChatPresentationAssembler.Attempt attempt, ObjectMapper mapper) {
        AtomicInteger searches = new AtomicInteger(), selections = new AtomicInteger();
        return List.of(
            callback("searchWorkoutCatalog", "추천 운동의 이름으로 실제 운동 카탈로그를 검색합니다. "
                    + "반환된 운동 ID와 이름만 선택하세요. 최대 5회이며 개인 기록을 읽거나 저장하지 않습니다.",
                    """
                    {"type":"object","properties":{"keyword":{"type":"string"}},"required":["keyword"],"additionalProperties":false}
                    """, input -> {
                if (searches.incrementAndGet() > 5) return List.of();
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1 || !node.path("keyword").isTextual()) return List.of();
                String keyword = node.path("keyword").asText().strip();
                if (keyword.isEmpty() || keyword.length() > 60) return List.of();
                return attempt.searchWorkoutCandidates(keyword);
            }, mapper),
            callback("showWorkoutOptions", "검색 결과에서 선택한 운동 ID, 수행 시간(분), 추천 이유로 운동 계획 후보를 표시합니다. "
                    + "한 번만 호출하며 1~5개, 각 1~180분, 합계 240분 이내입니다. "
                    + "계획 생성과 완료 기록은 사용자가 앱에서 선택합니다. 이 도구는 DB를 변경하지 않습니다.",
                    """
                    {"type":"object","properties":{"workouts":{"type":"array","minItems":1,"maxItems":5,"items":{"type":"object","properties":{"exerciseMasterId":{"type":"integer","minimum":1},"durationMinutes":{"type":"integer","minimum":1,"maximum":180},"reason":{"type":"string","minLength":1,"maxLength":240}},"required":["exerciseMasterId","durationMinutes","reason"],"additionalProperties":false}}},"required":["workouts"],"additionalProperties":false}
                    """, input -> {
                if (selections.incrementAndGet() > 1) return List.of();
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1 || !node.path("workouts").isArray()
                        || node.path("workouts").size() < 1 || node.path("workouts").size() > 5) return List.of();
                var selected = new ArrayList<ChatPresentationAssembler.WorkoutSelection>();
                for (var workout : node.path("workouts")) {
                    if (!workout.isObject() || workout.size() != 3 || !workout.path("exerciseMasterId").isIntegralNumber()
                            || !workout.path("exerciseMasterId").canConvertToLong()
                            || !workout.path("durationMinutes").isIntegralNumber() || !workout.path("durationMinutes").canConvertToInt()
                            || !workout.path("reason").isTextual()) return List.of();
                    selected.add(new ChatPresentationAssembler.WorkoutSelection(workout.path("exerciseMasterId").longValue(),
                            workout.path("durationMinutes").intValue(), workout.path("reason").textValue()));
                }
                return attempt.selectWorkouts(selected);
            }, mapper));
    }

    private static ToolCallback callback(String name, String description, String schema,
            CheckedFunction operation, ObjectMapper mapper) {
        var definition = ToolDefinition.builder().name(name).description(description).inputSchema(schema).build();
        return new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() { return definition; }
            @Override public String call(String input) {
                if (input == null || input.length() > 4096) return "{\"items\":[],\"status\":\"INVALID_SELECTION\"}";
                try { return mapper.writeValueAsString(operation.apply(input)); }
                catch (Exception unavailable) { return "{\"items\":[],\"status\":\"UNAVAILABLE\"}"; }
            }
        };
    }
    @FunctionalInterface private interface CheckedFunction { Object apply(String input) throws Exception; }
}
