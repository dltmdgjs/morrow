package com.daniel.health.morrow;

import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure synthetic presentation: no account, device, DB, location, server or AI call. */
public final class MenuDetailContentTest {
    private static final String REF = String.format(java.util.Locale.ROOT, "%064x", 1);

    @Test public void compactRowsUsePublishedFactsAndKeepYesterdaySeparateFromTodaysAddition() {
        var ranking = ranking("PREVIOUS_DAY_PROTEIN_PLAN", "NUTRITION");
        var model = MenuDetailContent.create(true, context(contextJson()), menu(menuJson()), ranking);
        assertEquals(2, model.rows.size());
        assertEquals("protein", model.rows.get(0).key);
        assertEquals("calories", model.rows.get(1).key);
        var protein = row(model, "protein");
        amount("35", protein.recorded); amount("28.1", protein.menu); amount("63.1", protein.projected);
        amount("100", protein.target); amount("25", protein.previousDay);
        assertFalse(protein.projected.compareTo(new BigDecimal("88.1")) == 0);
        assertEquals(Collections.singletonList("어제 걷기 25분 · 예상 180 kcal"), model.highlights);
        assertTrue(model.notes.stream().anyMatch(text -> text.contains("탄수화물·지방") && text.contains("미공개")));
        assertTrue(model.notes.stream().anyMatch(text -> text.contains("오늘 합계와 별개") && text.contains("추가 섭취 허용량이 아니에요")));
        assertTrue(model.notes.stream().anyMatch(text -> text.contains("구성·지점")));
        assertEquals(Arrays.asList(
                "기록한 식사만 비교했어요. 미기록 식사는 포함하지 않았어요. 탄수화물·지방은 미공개예요.",
                "어제 섭취량은 오늘 합계와 별개예요. 운동 소모량은 추가 섭취 허용량이 아니에요.",
                "공식 기본 분량 기준이에요. 구성·지점에 따라 달라질 수 있어요.",
                "앱 목표는 참고값이며 진단·처방이 아니에요."), model.notes);
        assertEquals(ranking.detailText(), model.fullEvidence);
        assertFalse(model.summary.contains("RAW_TEST_FACT"));
        assertFalse(String.join(" ", model.highlights).contains("RAW_TEST_FACT"));
        assertFalse(String.join(" ", model.notes).contains("RAW_TEST_FACT"));
        assertTrue(model.notes.size() <= 4);
    }

    @Test public void calorieFocusComesFirstAndAllFourPublishedNutrientsCanBeShown() {
        JsonObject menu = menuJson(); menu.addProperty("carbohydrate", 55); menu.addProperty("fat", 16);
        var model = MenuDetailContent.create(true, context(contextJson()), menu(menu), ranking("ACTIVITY_CALORIE_PLAN", "NUTRITION"));
        assertEquals(Arrays.asList("calories", "carbohydrate", "protein", "fat"),
                Arrays.asList(model.rows.get(0).key, model.rows.get(1).key, model.rows.get(2).key, model.rows.get(3).key));
        amount("1100.5", row(model, "calories").projected);
        amount("2000", row(model, "calories").target);
        assertEquals(Collections.singletonList("오늘 러닝 30분 · 예상 150 kcal"), model.highlights);
        assertNull(row(model, "protein").previousDay);
        assertTrue(model.notes.stream().noneMatch(text -> text.contains("미공개")));
    }

    @Test public void realZeroRemainsAZeroPublishedRowRatherThanAnUnknownOrOmittedValue() {
        JsonObject data = contextJson(); data.getAsJsonObject("today").addProperty("protein", 0);
        JsonObject menu = menuJson(); menu.addProperty("protein", 0);
        var model = MenuDetailContent.create(true, context(data), menu(menu), ranking("CALORIE_PLAN_FIT", "NUTRITION"));
        var protein = row(model, "protein");
        amount("0", protein.recorded); amount("0", protein.menu); amount("0", protein.projected);
    }

    @Test public void noFoodOrIncompleteValuesNeverBecomeZeroOrAnInventedProjectedTotal() {
        JsonObject absent = contextJson(); absent.getAsJsonObject("today").addProperty("foodRecorded", false);
        absent.getAsJsonObject("today").addProperty("foodRecordCount", 0);
        var none = MenuDetailContent.create(true, context(absent), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION"));
        assertNull(row(none, "protein").recorded); assertNull(row(none, "protein").projected);
        amount("28.1", row(none, "protein").menu);
        assertTrue(none.notes.stream().anyMatch(text -> text.contains("오늘 식사 기록이 없어")));
        JsonObject partial = contextJson(); partial.getAsJsonObject("today").add("protein", JsonNull.INSTANCE);
        var unknown = MenuDetailContent.create(true, context(partial), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION"));
        assertNull(row(unknown, "protein").recorded); assertNull(row(unknown, "protein").projected);
        amount("1100.5", row(unknown, "calories").projected);
        JsonObject badCount = contextJson(); badCount.getAsJsonObject("today").addProperty("foodRecordCount", 1.5);
        assertNull(row(MenuDetailContent.create(true, context(badCount), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION")), "protein").recorded);
    }

    @Test public void totalsAboveTheTargetAreNotClampedOrSubtractedByRecordedExerciseBurn() {
        JsonObject data = contextJson(); data.getAsJsonObject("today").addProperty("calories", 1900);
        var result = MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("ACTIVITY_PROTEIN_PLAN", "NUTRITION"));
        amount("2350.5", row(result, "calories").projected);
        amount("2000", row(result, "calories").target);
        assertFalse(row(result, "calories").projected.compareTo(new BigDecimal("2200.5")) == 0);
        assertNull(row(result, "protein").previousDay);
    }

    @Test public void manualComparisonNeverReusesAnUnprovenNearbySnapshotForItsGauge() {
        var rank = ranking("PREVIOUS_DAY_PROTEIN_PLAN", "NUTRITION");
        var result = MenuDetailContent.create(false, context(contextJson()), menu(menuJson()), rank);
        assertTrue(result.rows.isEmpty()); assertTrue(result.highlights.isEmpty());
        assertEquals(rank.detailText(), result.fullEvidence);
        assertTrue(result.notes.stream().noneMatch(text -> text.contains("수동 비교 설명") || text.contains("‘자세한 근거’")));
    }

    @Test public void missingOrLegacyExplanationRemainsCompactAndRetainsItsOriginalEvidence() {
        var rank = new NearbyRestaurantsActivity.MenuComparisonRanking(REF, 1, "NUTRITION",
                Collections.singletonList("RAW_TEST_FACT original comparison"), Collections.singletonList("원본 주의사항"));
        var result = MenuDetailContent.create(true, context(contextJson()), menu(menuJson()), rank);
        assertEquals("확인된 메뉴 정보를 살펴보세요.", result.summary);
        assertTrue(result.rows.isEmpty()); assertTrue(result.highlights.isEmpty());
        assertEquals(rank.detailText(), result.fullEvidence);
        assertTrue(result.notes.stream().noneMatch(text -> text.contains("메뉴명만")));
        assertTrue(result.notes.stream().noneMatch(text -> text.contains("원래 비교 근거") || text.contains("‘자세한 근거’")));
    }

    @Test public void unknownPortionNameOnlyAndInformationLimitedNeverBecomeNumericComparisons() {
        JsonObject data = menuJson(); data.addProperty("portionStatus", "UNKNOWN"); data.add("portion", JsonNull.INSTANCE);
        var unknown = MenuDetailContent.create(true, context(contextJson()), menu(data), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION"));
        assertTrue(unknown.rows.isEmpty()); assertEquals("분량 미공개", unknown.portion);
        assertTrue(unknown.notes.stream().anyMatch(text -> text.contains("분량 미공개로 수치 비교는 생략")));
        for (String type : Arrays.asList("NAME_VARIETY", "PREVIOUS_DAY_VARIETY", "INFORMATION_LIMITED")) {
            var result = MenuDetailContent.create(true, context(contextJson()), menu(menuJson()), ranking(type, "MENU_NAME"));
            assertTrue(result.rows.isEmpty());
            assertTrue(result.notes.stream().anyMatch(text -> text.contains("알레르기 안전성")));
        }
    }

    @Test public void staleDateUnknownBasisTargetMismatchAndInvalidTargetTypesSuppressAllRows() {
        JsonObject original = contextJson();
        JsonObject yesterday = original.deepCopy(); yesterday.addProperty("asOfDate", LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1).toString());
        JsonObject status = original.deepCopy(); status.addProperty("status", "GOAL_REVIEW_REQUIRED");
        JsonObject basis = original.deepCopy(); targets(basis).addProperty("basis", "UNKNOWN_PLAN");
        JsonObject mismatch = original.deepCopy(); targets(mismatch).addProperty("calories", 2100);
        JsonObject zero = original.deepCopy(); targets(zero).addProperty("proteinGrams", 0);
        JsonObject wrongType = original.deepCopy(); targets(wrongType).addProperty("proteinGrams", "100");
        JsonObject missing = original.deepCopy(); targets(missing).remove("fatGrams");
        JsonObject wrongMacro = original.deepCopy(); targets(wrongMacro).addProperty("proteinGrams", 999);
        JsonObject wrongRounding = original.deepCopy(); targets(wrongRounding).addProperty("fatGrams", 66.6);
        JsonObject tooSmall = original.deepCopy(); tooSmall.addProperty("dailyCalorieGoal", 1100); targets(tooSmall).addProperty("calories", 1100);
        JsonObject tooLarge = original.deepCopy(); tooLarge.addProperty("dailyCalorieGoal", 6000); targets(tooLarge).addProperty("calories", 6000);
        for (JsonObject invalid : Arrays.asList(yesterday, status, basis, mismatch, zero, wrongType, missing, wrongMacro, wrongRounding, tooSmall, tooLarge)) {
            var result = MenuDetailContent.create(true, context(invalid), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION"));
            assertTrue(result.rows.isEmpty()); assertTrue(result.highlights.isEmpty());
        }
    }

    @Test public void negativeBooleanHugeOrMalformedRawValuesCannotEnterTargetsOrPreviousDayChip() {
        for (var supplied : Arrays.asList(new JsonPrimitive(-1), new JsonPrimitive(false), new JsonPrimitive("100"),
                new JsonPrimitive(new BigDecimal("1e100")), new JsonArray(), JsonNull.INSTANCE)) {
            JsonObject data = contextJson(); targets(data).add("proteinGrams", supplied);
            assertTrue(MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION")).rows.isEmpty());
        }
        JsonObject previous = contextJson(); previous.getAsJsonObject("diningRecordContext").getAsJsonObject("previousDay").addProperty("protein", "25");
        assertNull(row(MenuDetailContent.create(true, context(previous), menu(menuJson()), ranking("PREVIOUS_DAY_PROTEIN_PLAN", "NUTRITION")), "protein").previousDay);
        previous = contextJson(); previous.getAsJsonObject("diningRecordContext").getAsJsonObject("previousDay").addProperty("foodRecorded", false);
        assertNull(row(MenuDetailContent.create(true, context(previous), menu(menuJson()), ranking("PREVIOUS_DAY_PROTEIN_PLAN", "NUTRITION")), "protein").previousDay);
    }

    @Test public void mismatchedExpiredOrDevelopmentMenusCannotGetAPersonalizedGauge() {
        var wrong = new NearbyRestaurantsActivity.MenuComparisonRanking(String.format(java.util.Locale.ROOT, "%064x", 2), 1, "NUTRITION",
                Collections.singletonList("RAW_TEST_FACT"), Collections.emptyList(), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION").explanation);
        assertTrue(MenuDetailContent.create(true, context(contextJson()), menu(menuJson()), wrong).rows.isEmpty());
        JsonObject expired = menuJson(); expired.addProperty("expiresAt", LocalDate.now().minusDays(1).toString());
        JsonObject preview = menuJson(); preview.addProperty("developmentPreview", true);
        for (JsonObject data : Arrays.asList(expired, preview))
            assertTrue(MenuDetailContent.create(true, context(contextJson()), new NearbyRestaurantsActivity.Menu(data), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION")).rows.isEmpty());
    }

    @Test public void activityDetailsChooseTheSameDayAsTheRelationshipAndKeepUnknownBurnUnknown() {
        JsonObject data = contextJson(); data.getAsJsonObject("diningRecordContext").add("exerciseRecords", new JsonArray());
        var previous = MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("ACTIVITY_CALORIE_PLAN", "NUTRITION"));
        assertEquals(Collections.singletonList("어제 걷기 25분 · 예상 180 kcal"), previous.highlights);
        JsonObject prior = data.getAsJsonObject("diningRecordContext").getAsJsonObject("previousDay");
        prior.getAsJsonArray("exerciseRecords").get(0).getAsJsonObject().add("caloriesBurned", JsonNull.INSTANCE);
        var unknown = MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("ACTIVITY_CALORIE_PLAN", "NUTRITION"));
        assertEquals(Collections.singletonList("어제 걷기 25분 · 소모량 미기록"), unknown.highlights);
        prior.getAsJsonArray("exerciseRecords").get(0).getAsJsonObject().addProperty("caloriesBurned", 0);
        var zero = MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("ACTIVITY_CALORIE_PLAN", "NUTRITION"));
        assertEquals(Collections.singletonList("어제 걷기 25분 · 소모량 0 kcal 기록"), zero.highlights);
        prior.getAsJsonArray("exerciseRecords").get(0).getAsJsonObject().addProperty("daysAgo", 0);
        assertTrue(MenuDetailContent.create(true, context(data), menu(menuJson()), ranking("ACTIVITY_CALORIE_PLAN", "NUTRITION")).highlights.isEmpty());
    }

    @Test public void copiedContextAndBoundedRowsDoNotFollowLaterRawJsonMutations() {
        JsonObject raw = contextJson(); var context = context(raw);
        var result = MenuDetailContent.create(true, context, menu(menuJson()), ranking("PREVIOUS_DAY_PROTEIN_PLAN", "NUTRITION"));
        targets(raw).addProperty("proteinGrams", 5);
        raw.getAsJsonObject("diningRecordContext").getAsJsonObject("previousDay").addProperty("protein", 900);
        amount("100", row(result, "protein").target); amount("25", row(result, "protein").previousDay);
        assertTrue(result.highlights.size() <= 2); assertTrue(result.notes.size() <= 4);
        for (String text : result.highlights) assertTrue(text.codePointCount(0, text.length()) <= 120);
        for (String text : result.notes) assertTrue(text.codePointCount(0, text.length()) <= 180);
    }

    @Test public void extremeTypedDecimalsStayUnknownButAnActualZeroAndBoundedSmallValueRemainValid() {
        for (double invalid : new double[]{1e-300, 1000001, -1}) {
            JsonObject menu = menuJson(); menu.addProperty("protein", invalid);
            var model = MenuDetailContent.create(true, context(contextJson()), menu(menu), ranking("CALORIE_PLAN_FIT", "NUTRITION"));
            assertTrue(model.rows.stream().noneMatch(value -> value.key.equals("protein")));
            assertTrue(model.notes.stream().anyMatch(value -> value.contains("단백질") && value.contains("미공개")));
        }
        JsonObject small = menuJson(); small.addProperty("protein", 1e-8);
        amount("0.00000001", row(MenuDetailContent.create(true, context(contextJson()), menu(small),
                ranking("CALORIE_PLAN_FIT", "NUTRITION")), "protein").menu);
        JsonObject unknown = contextJson(); unknown.getAsJsonObject("today").addProperty("protein", 1e-300);
        var model = MenuDetailContent.create(true, context(unknown), menu(menuJson()), ranking("PROTEIN_PLAN_PROGRESS", "NUTRITION"));
        assertNull(row(model, "protein").recorded); assertNull(row(model, "protein").projected);
    }

    private static MenuNutritionDetailsSheet.Row row(MenuNutritionDetailsSheet.Model model, String key) {
        return model.rows.stream().filter(value -> key.equals(value.key)).findFirst().orElseThrow(AssertionError::new);
    }
    private static void amount(String expected, BigDecimal actual) {
        assertNotNull(actual); assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }
    private static NearbyRestaurantsActivity.Personalization context(JsonObject data) { return new NearbyRestaurantsActivity.Personalization(data); }
    private static NearbyRestaurantsActivity.Menu menu(JsonObject data) {
        var menu = NearbyRestaurantsActivity.Menu.parse(data); assertNotNull(menu); return menu;
    }
    private static NearbyRestaurantsActivity.MenuComparisonRanking ranking(String type, String basis) {
        JsonObject explanation = new JsonObject(); explanation.addProperty("type", type); explanation.addProperty("summary", "내 기록에 맞춰 고른 메뉴예요.");
        JsonArray details = new JsonArray(); details.add("RAW_TEST_FACT detailed arithmetic"); explanation.add("details", details);
        JsonArray tradeoffs = new JsonArray(); tradeoffs.add("원본 주의사항"); explanation.add("tradeoffs", tradeoffs);
        return new NearbyRestaurantsActivity.MenuComparisonRanking(REF, 1, basis, Collections.singletonList("RAW_TEST_FACT source fact"),
                Collections.singletonList("원본 제한사항"), NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(explanation));
    }
    private static JsonObject targets(JsonObject data) { return data.getAsJsonObject("diningRecordContext").getAsJsonObject("targets"); }
    private static JsonObject contextJson() {
        JsonObject data = new JsonObject(); data.addProperty("status", "READY"); data.addProperty("dailyCalorieGoal", 2000);
        data.addProperty("asOfDate", LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
        JsonObject today = new JsonObject(); today.addProperty("foodRecorded", true); today.addProperty("foodRecordCount", 1);
        today.addProperty("calories", 650); today.addProperty("carbohydrate", 75); today.addProperty("protein", 35); today.addProperty("fat", 23);
        today.addProperty("exerciseRecorded", true); today.addProperty("exerciseMinutes", 30); data.add("today", today);
        JsonObject detail = new JsonObject(), target = new JsonObject(); target.addProperty("basis", "SAVED_CALORIE_GOAL_PLAN");
        target.addProperty("calories", 2000); target.addProperty("carbohydrateGrams", 250); target.addProperty("proteinGrams", 100); target.addProperty("fatGrams", 66.7);
        detail.add("targets", target); JsonArray exercises = new JsonArray(); exercises.add(exercise(0, "러닝", 30, 150)); detail.add("exerciseRecords", exercises);
        JsonObject previous = new JsonObject(); previous.addProperty("foodRecorded", true); previous.addProperty("foodRecordCount", 1); previous.addProperty("protein", 25);
        previous.addProperty("exerciseRecorded", true); previous.addProperty("exerciseRecordCount", 1);
        JsonArray priorExercise = new JsonArray(); priorExercise.add(exercise(1, "걷기", 25, 180)); previous.add("exerciseRecords", priorExercise);
        detail.add("previousDay", previous); data.add("diningRecordContext", detail); return data;
    }
    private static JsonObject exercise(int day, String name, int minutes, int burn) {
        JsonObject value = new JsonObject(); value.addProperty("daysAgo", day); value.addProperty("exerciseName", name);
        value.addProperty("durationMinutes", minutes); value.addProperty("caloriesBurned", burn); return value;
    }
    private static JsonObject menuJson() {
        JsonObject value = new JsonObject(); value.addProperty("menuId", "synthetic-menu"); value.addProperty("name", "검증용 메뉴");
        value.addProperty("portion", "1인분"); value.addProperty("portionStatus", "KNOWN"); value.addProperty("nutritionStatus", "PARTIAL");
        value.addProperty("calories", 450.5); value.addProperty("protein", 28.1); value.add("carbohydrate", JsonNull.INSTANCE); value.add("fat", JsonNull.INSTANCE);
        value.addProperty("sourceUrl", "https://menu.example.invalid/facts"); value.addProperty("checkedAt", LocalDate.now().minusDays(1).toString());
        value.addProperty("expiresAt", LocalDate.now().plusDays(30).toString()); value.addProperty("comparisonRef", REF);
        value.addProperty("useBasis", "PUBLIC_FACTS_ONLY"); value.addProperty("menuScope", "BRAND_STANDARD"); value.addProperty("brandId", "synthetic-brand");
        return value;
    }
}
