package com.example.myserver.service.chatguard;

import com.example.myserver.service.ChatPresentationAssembler;
import com.example.myserver.service.ExerciseMasterService;
import com.example.myserver.service.WorkoutRecommendationPolicy;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
                    + "keywords에 1~3개 검색어를 한 번에 넣으세요. 일반 추천은 주 운동과 필요한 보완 운동을 각각 검색하고, "
                    + "특정 운동 요청은 그 운동만 검색해도 됩니다. 같은 운동의 속도·장비 변형으로 검색어를 채우지 마세요. "
                    + "전체 검색어 예산은 3개이며 최대 15개 실제 후보를 반환합니다. "
                    + "movementFamily 또는 workoutRole이 같은 후보는 대안이므로 하나만 선택하세요. "
                    + "CARDIO는 유산소, STRENGTH는 근력, MOBILITY는 스트레칭·가동성입니다. OTHER는 역할 미분류이며 "
                    + "근력·스트레칭을 보완한다고 단정하지 마세요. 개인 기록을 읽거나 저장하지 않습니다.",
                    """
                    {"type":"object","properties":{"keywords":{"type":"array","minItems":1,"maxItems":3,"items":{"type":"string","minLength":1,"maxLength":60}}},"required":["keywords"],"additionalProperties":false}
                    """, input -> {
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1) return List.of();
                List<String> raw = new ArrayList<>();
                if (node.path("keywords").isArray()) {
                    if (node.path("keywords").isEmpty() || node.path("keywords").size() > 3) return List.of();
                    for (var keyword : node.path("keywords")) {
                        if (!keyword.isTextual()) return List.of();
                        raw.add(keyword.textValue());
                    }
                } else if (node.path("keyword").isTextual()) {
                    // Backward-compatible single-keyword tool output, not part of the new schema.
                    raw.add(node.path("keyword").textValue());
                } else return List.of();
                var keywords = new LinkedHashMap<String, String>();
                for (String value : raw) {
                    String keyword = value.strip();
                    if (keyword.isEmpty() || keyword.length() > 60) return List.of();
                    keywords.putIfAbsent(ExerciseMasterService.normalizeKeyword(keyword), keyword);
                }
                if (searches.addAndGet(keywords.size()) > 3) return List.of();
                var candidates = new LinkedHashMap<Long, WorkoutCandidate>();
                for (String keyword : keywords.values())
                    for (var source : attempt.searchWorkoutCandidates(keyword))
                        candidates.putIfAbsent(source.id(), WorkoutCandidate.of(source));
                return List.copyOf(candidates.values());
            }, mapper),
            callback("showWorkoutOptions", "검색 결과에서 선택한 운동 ID, 수행 시간(분), 추천 이유로 운동 계획 후보를 표시합니다. "
                    + "한 번만 호출하며 최대 5개, 각 1~180분, 합계 240분 이내입니다. "
                    + "대안 목록이 아니라 함께 수행할 하나의 계획입니다. 같은 movementFamily와 같은 workoutRole은 각각 한 개만 선택하고, "
                    + "걷기와 자전거는 둘 다 CARDIO이므로 하나만 선택하세요. 반환된 목록이 최종 계획이며 제외된 항목은 답변에 넣지 마세요. "
                    + "적합한 운동이 한 개면 한 개만 제시하세요. 개수를 채우기 위해 비슷한 운동을 추가하지 마세요. "
                    + "추가 운동 대신 회복이나 선호 확인이 적절하면 workouts를 빈 배열로 보내세요. 이 경우 계획 카드를 만들지 않습니다. "
                    + "계획 생성과 완료 기록은 사용자가 앱에서 선택합니다. 이 도구는 DB를 변경하지 않습니다.",
                    """
                    {"type":"object","properties":{"workouts":{"type":"array","minItems":0,"maxItems":5,"items":{"type":"object","properties":{"exerciseMasterId":{"type":"integer","minimum":1},"durationMinutes":{"type":"integer","minimum":1,"maximum":180},"reason":{"type":"string","minLength":1,"maxLength":240}},"required":["exerciseMasterId","durationMinutes","reason"],"additionalProperties":false}}},"required":["workouts"],"additionalProperties":false}
                    """, input -> {
                if (selections.incrementAndGet() > 1) return List.of();
                var node = mapper.readTree(input);
                if (!node.isObject() || node.size() != 1 || !node.path("workouts").isArray()
                        || node.path("workouts").size() > 5) return List.of();
                // Deliberate no-exercise choice is distinct from malformed/failed selection.
                if (node.path("workouts").isEmpty()) return Map.of("status", "NO_WORKOUT_NEEDED", "workouts", List.of());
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

    private record WorkoutCandidate(Long id, String name, ExerciseCategory category, BigDecimal met,
            ExerciseInputType inputType, String movementFamily, WorkoutRecommendationPolicy.WorkoutRole workoutRole) {
        static WorkoutCandidate of(ExerciseMasterSearchResponse source) {
            return new WorkoutCandidate(source.id(), source.name(), source.category(), source.met(), source.inputType(),
                    WorkoutRecommendationPolicy.movementFamily(source.name()),
                    WorkoutRecommendationPolicy.workoutRole(source.name(), source.category()));
        }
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
