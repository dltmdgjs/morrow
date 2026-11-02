package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.assertTrue;

/** Pure synthetic checks. No gateway, account, DB, AI, Google, app navigation or GPS is used. */
@RunWith(AndroidJUnit4.class)
public final class LiveDiningPersonalizationEvidenceTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 22);

    @Test public void exactServerOwnedReasonsProveClosedGoalFoodAndExerciseEvidence() {
        LiveDiningPersonalizationEvidence evidence = completeCapture();
        JsonObject report = evidence.observe(result(completePersonalization(),
                "저장한 하루 목표는 2000 kcal예요. 끼니별 허용량은 아니에요. "
                        + "최근 기록한 음식: synthetic-two · synthetic-one. 일부 기록만 참고하며 실제 섭취 전체를 뜻하지 않아요. "
                        + "오늘 기록한 운동: synthetic-run 30분. 기록 소모량은 추정치이며 추가 섭취 허용량이 아니에요.",
                List.of("최근 기록한 음식과 확인된 메뉴명을 함께 살펴본 선택지예요. 영양 수치를 비교한 결과는 아니에요.",
                        "synthetic option fact",
                        "저장한 하루 목표는 2000 kcal예요. 한 끼의 섭취 제한은 아니에요.",
                        "최근 기록한 음식: synthetic-two · synthetic-one. 기록되지 않은 식사는 포함하지 않아요.",
                        "오늘 기록한 운동: synthetic-run 30분. 소모량은 추정치이며 추가 섭취 허용량이 아니에요.")));
        assertTrue("Synthetic context must match without exposing its values",
                report.get("savedGoalAndAggregatesMatch").getAsBoolean());
        assertTrue("Goal evidence must be exactly reconstructed", selected(report, "goalEvidence"));
        assertTrue("Food evidence must be exactly reconstructed", selected(report, "foodEvidence"));
        assertTrue("Exercise evidence must be exactly reconstructed", selected(report, "exerciseEvidence"));
        assertTrue("Only the closed exact-match proof level is reportable",
                "EXACT_SELECTED_EVIDENCE_MATCH".equals(report.get("proofLevel").getAsString()));
        LiveDiningPersonalizationEvidence.assertSafe(report);
    }

    @Test public void incompleteFoodValuesRemainAbsentInsteadOfBecomingZero() {
        JsonArray foods = new JsonArray(); foods.add(food(1, DAY, "synthetic-partial", null, 20, 10, 5));
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.from(DAY,
                profile(2000, 70, 65, true), foods, new JsonArray());
        JsonObject personalization = basePersonalization("READY", 2000, 70, 65);
        personalization.add("today", today(true, 1, null, 20, 10, 5, false, null));
        personalization.add("recent", recent(1, null, 20, 10, 5, 0, 0));
        JsonObject report = evidence.observe(result(personalization, "오늘 음식 1건이 기록되어 있어요. 열량은 확인되지 않았어요. 실제 섭취 전체를 뜻하지는 않아요.", List.of()));
        assertTrue("Incomplete calories must match as absent, not zero",
                report.get("todayFoodAggregateMatches").getAsBoolean()
                        && report.get("recentFoodAggregateMatches").getAsBoolean());
        assertTrue("Food calculation remains a valid matched calculation",
                "MATCHED".equals(report.getAsJsonObject("foodEvidence").get("calculation").getAsString()));
    }

    @Test public void noRecordsAreReportedAsNotApplicableRatherThanForcedCalculations() {
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.from(DAY,
                profile(null, null, null, false), new JsonArray(), new JsonArray());
        JsonObject personalization = basePersonalization("NO_GOAL", null, null, null);
        personalization.add("today", today(false, 0, null, null, null, null, false, null));
        personalization.add("recent", recent(0, null, null, null, null, 0, 0));
        JsonObject report = evidence.observe(result(personalization, "", List.of()));
        assertTrue("An absent goal must be explicitly not applicable",
                "NOT_APPLICABLE_NO_SAVED_GOAL".equals(report.getAsJsonObject("goalEvidence").get("calculation").getAsString()));
        assertTrue("No food records must be explicitly not applicable",
                "NOT_APPLICABLE_NO_RECORDS".equals(report.getAsJsonObject("foodEvidence").get("calculation").getAsString()));
        assertTrue("No exercise records must be explicitly not applicable",
                "NOT_APPLICABLE_NO_RECORDS".equals(report.getAsJsonObject("exerciseEvidence").get("calculation").getAsString()));
    }

    @Test public void aContextMismatchSuppressesAllSelectionClaims() {
        JsonObject personalization = completePersonalization(); personalization.addProperty("dailyCalorieGoal", 1999);
        JsonObject report = completeCapture().observe(result(personalization,
                "저장한 하루 목표는 2000 kcal예요. 끼니별 허용량은 아니에요.",
                List.of("저장한 하루 목표는 2000 kcal예요. 한 끼의 섭취 제한은 아니에요.")));
        assertTrue("Mismatched context must never become evidence proof",
                "CONTEXT_MISMATCH".equals(report.get("proofLevel").getAsString()));
        assertTrue("Mismatched goal selection must be suppressed", !selected(report, "goalEvidence"));
        assertTrue("Mismatched food selection must be suppressed", !selected(report, "foodEvidence"));
        assertTrue("Mismatched exercise selection must be suppressed", !selected(report, "exerciseEvidence"));
    }

    @Test public void reportSafetyRejectsAnyAdditionalRawField() {
        JsonObject report = completeCapture().observe(result(completePersonalization(), "", List.of()));
        report.addProperty("rawHealthValue", "synthetic"); boolean rejected = false;
        try { LiveDiningPersonalizationEvidence.assertSafe(report); } catch (AssertionError expected) { rejected = true; }
        assertTrue("The report allowlist must reject raw or free-text fields", rejected);
        JsonObject nested = completeCapture().observe(result(completePersonalization(), "", List.of()));
        nested.getAsJsonObject("goalEvidence").addProperty("selectedByMenuComparison", "synthetic-private-text");
        rejected = false;
        try { LiveDiningPersonalizationEvidence.assertSafe(nested); } catch (AssertionError expected) { rejected = true; }
        assertTrue("Expected boolean fields must never carry free text", rejected);
        JsonObject wrongType = completeCapture().observe(result(completePersonalization(), "", List.of()));
        wrongType.add("readOnlyRequestCount", new JsonObject()); rejected = false;
        try { LiveDiningPersonalizationEvidence.assertSafe(wrongType); } catch (AssertionError expected) { rejected = true; }
        assertTrue("Malformed report values must fail with a safe assertion", rejected);
    }

    @Test public void anEmptyMenuSelectionNeverCountsAsConcreteExplanationSuccess() {
        JsonObject report = completeCapture().observeGroundedReasons(result(completePersonalization(), "", List.of()));
        assertTrue("Own aggregates may match even if no useful menu was selected",
                report.get("ownGoalAndRecordAggregatesMatch").getAsBoolean());
        assertTrue("No selected relation must not be reported as a concrete explanation pass",
                !report.get("allSelectedExplanationsMatchOwnRecords").getAsBoolean()
                        && report.get("verifiedGoalFoodRelationshipCount").getAsInt() == 0);
        LiveDiningPersonalizationEvidence.assertGroundedSafe(report);
    }

    @Test public void legacyFactsAreNotMistakenForNewExplanationsAndRawReportFieldsAreRejected() {
        JsonObject report = completeCapture().observeGroundedReasons(result(completePersonalization(), "",
                List.of("저장한 하루 목표는 2000 kcal예요. 한 끼의 섭취 제한은 아니에요.")));
        assertTrue("A raw goal fact alone is not a concrete record-to-menu explanation",
                report.get("legacyFactsOnlyCount").getAsInt() == 1
                        && report.get("verifiedExplanationCount").getAsInt() == 0
                        && !report.get("allSelectedExplanationsMatchOwnRecords").getAsBoolean());
        String closed = report.toString();
        assertTrue("The closed result must not contain synthetic private names or raw numeric goals",
                !closed.contains("synthetic-one") && !closed.contains("synthetic-run") && !closed.contains("2000"));
        report.addProperty("rawMenuName", "synthetic-private");
        boolean rejected = false;
        try { LiveDiningPersonalizationEvidence.assertGroundedSafe(report); } catch (AssertionError expected) { rejected = true; }
        assertTrue("The new report allowlist must reject even one raw field", rejected);
    }

    private static boolean selected(JsonObject report, String key) {
        return report.getAsJsonObject(key).get("selectedTypeCount").getAsInt() > 0;
    }
    private static LiveDiningPersonalizationEvidence completeCapture() {
        JsonArray foods = new JsonArray();
        foods.add(food(1, DAY.minusDays(1), "synthetic-one", 600, 60, 30, 20));
        foods.add(food(2, DAY, "synthetic-two", 400, 40, 20, 10));
        JsonArray exercises = new JsonArray(); exercises.add(exercise(1, DAY, "synthetic-run", 30));
        return LiveDiningPersonalizationEvidence.from(DAY, profile(2000, 70, 65, true), foods, exercises);
    }
    private static JsonObject completePersonalization() {
        JsonObject value = basePersonalization("READY", 2000, 70, 65);
        value.add("today", today(true, 1, 400, 40, 20, 10, true, 30));
        value.add("recent", recent(2, 500, 50, 25, 15, 1, 30)); return value;
    }
    private static NearbyRestaurantsActivity.PlacesResult result(JsonObject personalization,
            String mealReason, List<String> menuReasons) {
        NearbyRestaurantsActivity.Personalization context = new NearbyRestaurantsActivity.Personalization(personalization);
        NearbyRestaurantsActivity.MealGuidance guidance = mealReason.isEmpty()
                ? new NearbyRestaurantsActivity.MealGuidance("INSUFFICIENT_RECORDS", "", List.of())
                : new NearbyRestaurantsActivity.MealGuidance("READY", "", List.of(
                        new NearbyRestaurantsActivity.MealDirection("BALANCED_MEAL", "synthetic", mealReason)));
        NearbyRestaurantsActivity.MenuComparisonResult menu = menuReasons.isEmpty()
                ? NearbyRestaurantsActivity.MenuComparisonResult.empty()
                : new NearbyRestaurantsActivity.MenuComparisonResult("COMPARED", 1, 1, List.of(
                        new NearbyRestaurantsActivity.MenuComparisonRanking("synthetic", 1, "MENU_NAME", menuReasons, List.of())));
        return new NearbyRestaurantsActivity.PlacesResult("", "DISTANCE", context, null, List.of(), guidance, menu);
    }
    private static JsonObject profile(Integer goal, Integer current, Integer target, boolean completed) {
        JsonObject value = new JsonObject(); value.addProperty("profileCompleted", completed);
        put(value, "dailyCalorieGoal", goal); put(value, "age", completed ? 30 : null);
        put(value, "currentWeight", current); put(value, "goalWeight", target); return value;
    }
    private static JsonObject food(long id, LocalDate date, String name, Integer calories,
            Integer carb, Integer protein, Integer fat) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("date", date.toString());
        value.addProperty("foodName", name); put(value, "calories", calories); put(value, "carbohydrate", carb);
        put(value, "protein", protein); put(value, "fat", fat); return value;
    }
    private static JsonObject exercise(long id, LocalDate date, String name, int duration) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("date", date.toString());
        value.addProperty("exerciseName", name); value.addProperty("duration", duration); return value;
    }
    private static JsonObject basePersonalization(String status, Integer goal, Integer latest, Integer target) {
        JsonObject value = new JsonObject(); value.addProperty("status", status); value.addProperty("asOfDate", DAY.toString());
        put(value, "dailyCalorieGoal", goal); put(value, "latestWeight", latest); put(value, "goalWeight", target); return value;
    }
    private static JsonObject today(boolean foodRecorded, int count, Integer calories, Integer carb,
            Integer protein, Integer fat, boolean exerciseRecorded, Integer minutes) {
        JsonObject value = new JsonObject(); value.addProperty("foodRecorded", foodRecorded);
        value.addProperty("foodRecordCount", count); put(value, "calories", calories); put(value, "carbohydrate", carb);
        put(value, "protein", protein); put(value, "fat", fat); value.addProperty("exerciseRecorded", exerciseRecorded);
        put(value, "exerciseMinutes", minutes); return value;
    }
    private static JsonObject recent(int foodDays, Integer calories, Integer carb, Integer protein,
            Integer fat, int exerciseDays, int exerciseMinutes) {
        JsonObject value = new JsonObject(); value.addProperty("startDate", DAY.minusDays(6).toString());
        value.addProperty("endDate", DAY.toString()); value.addProperty("days", 7);
        value.addProperty("foodRecordedDays", foodDays); put(value, "averageCaloriesPerRecordedDay", calories);
        put(value, "averageCarbohydratePerRecordedDay", carb); put(value, "averageProteinPerRecordedDay", protein);
        put(value, "averageFatPerRecordedDay", fat); value.addProperty("exerciseRecordedDays", exerciseDays);
        value.addProperty("exerciseMinutes", exerciseMinutes); return value;
    }
    private static void put(JsonObject value, String key, Number number) {
        if (number == null) value.add(key, com.google.gson.JsonNull.INSTANCE); else value.addProperty(key, number);
    }
}
