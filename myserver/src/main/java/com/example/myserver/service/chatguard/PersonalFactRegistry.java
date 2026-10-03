package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Per-attempt, bounded facts made exclusively from actual health-tool JSON.
 * Free text (including exercise/food names) is deliberately not rendered: it is
 * untrusted record data, not an instruction or an independently grounded claim.
 * NO_APP_RECORDS means missing entries in this app, never an absence of activity.
 */
public final class PersonalFactRegistry {
    private static final int PER_TOOL_LIMIT = 8;
    private static final int ATTEMPT_LIMIT = 20;
    private static final int MAX_JSON_LENGTH = 262_144;
    private final ObjectMapper mapper;
    private final Map<String, GroundedPersonalFact> factsByText = new LinkedHashMap<>();

    public PersonalFactRegistry(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    public synchronized List<GroundedPersonalFact> accept(String toolName, String resultJson) {
        if (toolName == null || resultJson == null || resultJson.length() > MAX_JSON_LENGTH) return List.of();
        final JsonNode root;
        try {
            root = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(resultJson);
        } catch (JsonProcessingException ex) {
            return List.of();
        }
        if (root == null || !root.isObject()) return List.of();
        List<String> rendered = switch (toolName) {
            case "getExerciseRecords" -> exerciseRecords(root);
            case "getFoodRecords" -> foodRecords(root);
            case "getWeightHistory" -> weightHistory(root);
            case "getDailyRecord" -> dailyRecord(root);
            case "getHealthSummary" -> healthSummary(root);
            default -> List.of();
        };
        List<GroundedPersonalFact> accepted = new ArrayList<>();
        for (String sentence : rendered.stream().limit(PER_TOOL_LIMIT).toList()) {
            GroundedPersonalFact fact = factsByText.get(sentence);
            if (fact == null && factsByText.size() < ATTEMPT_LIMIT) {
                fact = new GroundedPersonalFact("F" + (factsByText.size() + 1), sentence);
                factsByText.put(sentence, fact);
            }
            if (fact != null && !accepted.contains(fact)) accepted.add(fact);
        }
        return List.copyOf(accepted);
    }

    public synchronized List<GroundedPersonalFact> all() {
        return List.copyOf(factsByText.values());
    }

    private static List<String> exerciseRecords(JsonNode root) {
        List<String> result = new ArrayList<>();
        Long count = count(root, "recordCount");
        if (count == null) return result;
        String period = period(root);
        result.add(recordCount(period, "운동", count));
        if (count == 0) return result;
        addTruncation(result, root, "truncated", "returnedCount", "운동");
        int index = 0;
        for (JsonNode record : array(root, "records")) {
            if (++index > 6) break;
            List<String> values = new ArrayList<>();
            addNumber(values, record, "durationMinutes", "기록 시간 ", "분", false);
            addNumber(values, record, "caloriesBurned", "기록된 소모 열량 ", "kcal", false);
            if (!values.isEmpty()) result.add(entry(record, "운동", index) + String.join(", ", values) + "입니다.");
        }
        return result;
    }

    private static List<String> foodRecords(JsonNode root) {
        List<String> result = new ArrayList<>();
        Long count = count(root, "recordCount");
        if (count == null) return result;
        result.add(recordCount(period(root), "음식", count));
        if (count == 0) return result;
        addTruncation(result, root, "truncated", "returnedCount", "음식");
        int index = 0;
        for (JsonNode record : array(root, "records")) {
            if (++index > 6) break;
            List<String> values = new ArrayList<>();
            addNumber(values, record, "calories", "기록 열량 ", "kcal", false);
            addNumber(values, record, "carbohydrate", "탄수화물 ", "g", false);
            addNumber(values, record, "protein", "단백질 ", "g", false);
            addNumber(values, record, "fat", "지방 ", "g", false);
            if (!values.isEmpty()) result.add(entry(record, "음식", index) + String.join(", ", values) + "입니다.");
        }
        return result;
    }

    private static List<String> weightHistory(JsonNode root) {
        List<String> result = new ArrayList<>();
        Long count = count(root, "recordCount");
        if (count == null) return result;
        String period = period(root);
        result.add(recordCount(period, "체중", count));
        if (count == 0) return result;
        List<String> values = new ArrayList<>();
        addNumber(values, root, "firstWeight", "첫 기록 체중 ", "kg", false);
        addNumber(values, root, "latestWeight", "최근 기록 체중 ", "kg", false);
        addNumber(values, root, "change", "기록상 체중 변화 ", "kg", true);
        if (!values.isEmpty()) result.add(period + "의 " + String.join(", ", values) + "입니다.");
        addTruncation(result, root, "truncated", "returnedCount", "체중");
        int index = 0;
        for (JsonNode record : array(root, "records")) {
            if (++index > 5) break;
            String value = number(record, "weight", false);
            if (value != null) result.add(entry(record, "체중", index) + value + "kg입니다.");
        }
        return result;
    }

    private static List<String> dailyRecord(JsonNode root) {
        List<String> result = new ArrayList<>();
        String period = date(root.path("date"));
        period = period == null ? "조회 날짜" : period;
        Long foodCount = count(root, "foodRecordCount");
        Long exerciseCount = count(root, "exerciseRecordCount");
        if (foodCount != null) result.add(recordCount(period, "음식", foodCount));
        if (exerciseCount != null) result.add(recordCount(period, "운동", exerciseCount));
        String weight = number(root, "weight", false);
        if (weight != null) result.add(period + " 앱에 기록된 체중은 " + weight + "kg입니다.");
        else if (root.has("weight") && root.path("weight").isNull()) result.add(noRecords(period, "체중"));
        if (foodCount != null && foodCount > 0) {
            List<String> values = new ArrayList<>();
            addNumber(values, root.path("nutrition"), "totalCalories", "열량 ", "kcal", false);
            addNumber(values, root.path("nutrition"), "carbohydrate", "탄수화물 ", "g", false);
            addNumber(values, root.path("nutrition"), "protein", "단백질 ", "g", false);
            addNumber(values, root.path("nutrition"), "fat", "지방 ", "g", false);
            if (!values.isEmpty()) result.add(period + " 앱 음식 기록 합계는 " + String.join(", ", values) + "입니다.");
        }
        if (exerciseCount != null && exerciseCount > 0) {
            List<String> values = new ArrayList<>();
            addNumber(values, root.path("exercise"), "totalDurationMinutes", "기록 시간 ", "분", false);
            addNumber(values, root.path("exercise"), "totalCaloriesBurned", "기록된 소모 열량 ", "kcal", false);
            if (!values.isEmpty()) result.add(period + " 앱 운동 기록 합계는 " + String.join(", ", values) + "입니다.");
        }
        addTruncation(result, root, "foodTruncated", "foodReturnedCount", "음식");
        addTruncation(result, root, "exerciseTruncated", "exerciseReturnedCount", "운동");
        return result;
    }

    private static List<String> healthSummary(JsonNode root) {
        List<String> result = new ArrayList<>();
        String period = period(root.path("period"));
        JsonNode coverage = root.path("recordSummary");
        Long foodDays = count(coverage, "foodRecordedDays");
        Long weightDays = count(coverage, "weightRecordedDays");
        Long exerciseDays = count(coverage, "exerciseRecordedDays");
        addRecordedDays(result, period, "음식", foodDays);
        addRecordedDays(result, period, "체중", weightDays);
        addRecordedDays(result, period, "운동", exerciseDays);
        if (weightDays != null && weightDays > 0) {
            List<String> values = new ArrayList<>();
            addNumber(values, root.path("weight"), "startWeight", "첫 기록 체중 ", "kg", false);
            addNumber(values, root.path("weight"), "latestWeight", "최근 기록 체중 ", "kg", false);
            addNumber(values, root.path("weight"), "change", "기록상 체중 변화 ", "kg", true);
            if (!values.isEmpty()) result.add(period + "의 " + String.join(", ", values) + "입니다.");
        }
        // A saved goal is configuration, not an observed body measurement or a recommendation.
        String goal = number(root.path("weight"), "goalWeight", false);
        if (goal != null) result.add("앱에 설정된 목표 체중은 " + goal + "kg입니다.");
        if (foodDays != null && foodDays > 0) {
            List<String> values = new ArrayList<>();
            addNumber(values, root.path("nutrition"), "averageCaloriesPerRecordedDay", "음식 기록이 있는 날의 평균 기록 열량 ", "kcal", false);
            addNumber(values, root.path("nutrition"), "averageCarbohydratePerRecordedDay", "같은 기준의 평균 탄수화물 ", "g", false);
            addNumber(values, root.path("nutrition"), "averageProteinPerRecordedDay", "같은 기준의 평균 단백질 ", "g", false);
            addNumber(values, root.path("nutrition"), "averageFatPerRecordedDay", "같은 기준의 평균 지방 ", "g", false);
            if (!values.isEmpty()) result.add(period + "의 " + String.join(", ", values) + "입니다.");
        }
        if (exerciseDays != null && exerciseDays > 0) {
            List<String> values = new ArrayList<>();
            addNumber(values, root.path("exercise"), "totalExerciseCount", "기록 수 ", "건", false);
            addNumber(values, root.path("exercise"), "totalMinutes", "기록 시간 ", "분", false);
            addNumber(values, root.path("exercise"), "totalCaloriesBurned", "기록된 소모 열량 ", "kcal", false);
            if (!values.isEmpty()) result.add(period + " 앱 운동 기록 합계는 " + String.join(", ", values) + "입니다.");
        }
        String calorieGoal = number(root.path("nutrition"), "dailyCalorieGoal", false);
        if (calorieGoal != null) result.add("앱에 설정된 일일 목표 열량은 " + calorieGoal + "kcal입니다.");
        return result;
    }

    private static void addRecordedDays(List<String> target, String period, String kind, Long days) {
        if (days == null) return;
        target.add(days == 0 ? noRecords(period, kind) : period + " 앱에 " + kind + " 기록이 있는 날은 " + days + "일입니다.");
    }

    private static String recordCount(String period, String kind, long count) {
        return count == 0 ? noRecords(period, kind) : period + " 앱에 저장된 " + kind + " 기록은 " + count + "건입니다.";
    }

    private static String noRecords(String period, String kind) {
        return "[NO_APP_RECORDS] " + period + " 앱에 저장된 " + kind + " 기록이 없습니다. 실제 생활에서의 " + kind + " 여부나 양을 뜻하지는 않습니다.";
    }

    private static void addTruncation(List<String> target, JsonNode root, String flag, String returned, String kind) {
        if (root.path(flag).isBoolean() && root.path(flag).booleanValue()) {
            Long shown = count(root, returned);
            target.add("조회된 " + kind + " 상세 목록은 " + (shown == null ? "일부" : shown + "건")
                    + "으로 제한되어 있습니다. 상세 목록만으로 전체 합계를 추정하지 않습니다.");
        }
    }

    private static String period(JsonNode root) {
        String start = date(root.path("startDate"));
        String end = date(root.path("endDate"));
        return start == null || end == null ? "조회 기간" : start + "~" + end;
    }

    private static String entry(JsonNode row, String kind, int index) {
        String date = date(row.path("date"));
        return (date == null ? "조회된" : date + "에 저장된") + " 앱 " + kind + " 상세 기록 " + index + "번은 ";
    }

    private static String date(JsonNode node) {
        if (!node.isTextual() || node.textValue().length() != 10) return null;
        try { return LocalDate.parse(node.textValue()).toString(); }
        catch (DateTimeParseException ex) { return null; }
    }

    private static Iterable<JsonNode> array(JsonNode root, String field) {
        JsonNode value = root.path(field);
        return value.isArray() ? value : List.of();
    }

    private static Long count(JsonNode root, String field) {
        JsonNode value = root.path(field);
        return value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= 0 ? value.longValue() : null;
    }

    private static void addNumber(List<String> target, JsonNode root, String field, String label, String unit, boolean signed) {
        String value = number(root, field, signed);
        if (value != null) target.add(label + value + unit);
    }

    private static String number(JsonNode root, String field, boolean signed) {
        JsonNode value = root.path(field);
        if (!value.isNumber()) return null;
        BigDecimal decimal;
        try { decimal = value.decimalValue().stripTrailingZeros(); }
        catch (ArithmeticException | NumberFormatException ex) { return null; }
        if ((!signed && decimal.signum() < 0) || decimal.precision() > 18 || decimal.scale() > 6 || decimal.scale() < -12) return null;
        return decimal.toPlainString();
    }
}
