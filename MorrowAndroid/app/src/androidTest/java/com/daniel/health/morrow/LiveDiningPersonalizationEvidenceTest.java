package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.assertFalse;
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
                        "오늘 기록한 운동 일부: synthetic-run 30분 (기록된 예상 소모량 150 kcal). 소모량은 추정치이며 추가 섭취 허용량이 아니에요.")));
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

    @Test public void actualExerciseNameMinutesAndEstimatedBurnAreBoundToTheSameProteinMenu() {
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(150) + proteinSuffix(), exerciseEvidence(150)));
        assertTrue("The exact own exercise and same-menu contribution must pass together",
                report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 1
                        && report.get("recordedExerciseBurnDetailCount").getAsInt() == 1
                        && report.get("allSelectedExplanationsMatchOwnRecords").getAsBoolean());
        assertNoRawValues(report);
    }

    @Test public void calorieRelationUsesTheSavedGoalNotGoalPlusExerciseBurn() {
        String suffix = "‘synthetic-menu’ 메뉴의 열량 450.5 kcal를 더하면 오늘 섭취 기록은 400 kcal에서 850.5 kcal가 돼요. 하루 섭취 목표는 2000 kcal예요.";
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_CALORIE_PLAN",
                activityPrefix(150) + suffix, exerciseEvidence(150)));
        assertTrue("Calories must keep the same saved target and exact menu contribution",
                report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 1);
        JsonObject inflated = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_CALORIE_PLAN",
                activityPrefix(150) + suffix.replace("2000 kcal", "2150 kcal"), exerciseEvidence(150)));
        assertTrue("Recorded burn must not inflate the food allowance",
                inflated.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0
                        && inflated.get("verifiedExplanationCount").getAsInt() == 0);
    }

    @Test public void wrongBurnCannotPassEvenIfTheExerciseNameAndMinutesAppear() {
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(151) + proteinSuffix(), exerciseEvidence(150)));
        assertTrue("A copied exercise name/time is not sufficient proof",
                report.get("concreteExerciseDetailCount").getAsInt() == 1
                        && report.get("recordedExerciseBurnDetailCount").getAsInt() == 0
                        && report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
    }

    @Test public void exerciseFactsWithoutTheMenuRelationNeverCountAsAConcreteConnection() {
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(150) + "단백질 25.5 g인 메뉴예요.", exerciseEvidence(150)));
        assertTrue("Statistics followed by menu facts must not pass the relationship contract",
                report.get("concreteExerciseDetailCount").getAsInt() == 1
                        && report.get("recordedExerciseBurnDetailCount").getAsInt() == 1
                        && report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
    }

    @Test public void unknownExerciseBurnRemainsUnknownButARealZeroStaysZero() {
        for (Integer burn : new Integer[]{null, 0}) {
            JsonObject report = completeCapture(burn).observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                    activityPrefix(burn) + proteinSuffix(), exerciseEvidence(burn)));
            assertTrue("Recorded zero and unpublished burn must be distinguished",
                    report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 1);
        }
        JsonObject inventedZero = completeCapture(null).observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(0) + proteinSuffix(), exerciseEvidence(null)));
        assertTrue("An unknown burn must never become a numeric zero",
                inventedZero.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
    }

    @Test public void inventedOrUnselectedExerciseAndMenuOperandsFailTheIndependentAudit() {
        for (String wrong : new String[]{activityPrefix(150).replace("synthetic-run", "synthetic-other") + proteinSuffix(),
                activityPrefix(150).replace("30분", "31분") + proteinSuffix(),
                activityPrefix(150) + proteinSuffix().replace("45.5 g", "46.5 g"),
                activityPrefix(150) + proteinSuffix().replace("synthetic-menu", "synthetic-other-menu")}) {
            JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN", wrong, exerciseEvidence(150)));
            assertTrue("Every exercise and same-menu operand must match its own read-only source",
                    report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
        }
        JsonObject unselected = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(150) + proteinSuffix(), "운동 근거를 선택하지 않은 검증용 이유"));
        assertTrue("The exact exercise must actually be selected in the explanation evidence",
                unselected.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
    }

    @Test public void aSummaryCannotInventASumAcrossMultipleExerciseRows() {
        JsonArray foods = new JsonArray(); foods.add(food(2, DAY, "synthetic-two", 400, 40, 20, 10));
        JsonArray exercises = new JsonArray();
        exercises.add(exercise(1, DAY, "synthetic-old", 20, 100));
        exercises.add(exercise(2, DAY, "synthetic-run", 30, 150));
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.from(DAY,
                profile(2000, 70, 65, true), foods, exercises);
        JsonObject context = basePersonalization("READY", 2000, 70, 65);
        context.add("today", today(true, 1, 400, 40, 20, 10, true, 50));
        context.add("recent", recent(1, 400, 40, 20, 10, 1, 50));
        NearbyRestaurantsActivity.PlacesResult result = groundedResult(context, "ACTIVITY_PROTEIN_PLAN",
                activityPrefix(150) + proteinSuffix(), "오늘 기록한 운동 일부: synthetic-run 30분 (기록된 예상 소모량 150 kcal) · "
                        + "synthetic-old 20분 (기록된 예상 소모량 100 kcal). 소모량은 추정치이며 추가 섭취 허용량이 아니에요.");
        assertTrue("Only the exact latest eligible activity is described, never an invented all-day total",
                evidence.observeGroundedReasons(result).get("verifiedExerciseMenuRelationshipCount").getAsInt() == 1);
        NearbyRestaurantsActivity.PlacesResult aggregate = groundedResult(context, "ACTIVITY_PROTEIN_PLAN",
                activityPrefix(250) + proteinSuffix(), "오늘 기록한 운동 일부: synthetic-run 30분 (기록된 예상 소모량 150 kcal) · "
                        + "synthetic-old 20분 (기록된 예상 소모량 100 kcal). 소모량은 추정치이며 추가 섭취 허용량이 아니에요.");
        assertTrue("The activity burn must not silently become the sum of unrelated records",
                evidence.observeGroundedReasons(aggregate).get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
    }

    @Test public void newExerciseAuditBooleansCannotCarryPrivateText() {
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("ACTIVITY_PROTEIN_PLAN",
                activityPrefix(150) + proteinSuffix(), exerciseEvidence(150)));
        report.getAsJsonArray("selections").get(0).getAsJsonObject().addProperty("recordedExerciseBurnValueOrUnknownMatches", "synthetic-private");
        boolean rejected = false;
        try { LiveDiningPersonalizationEvidence.assertGroundedSafe(report); } catch (AssertionError expected) { rejected = true; }
        assertTrue("Even an expected new field must reject free text", rejected);
    }

    @Test public void priorDayProteinIsCheckedSeparatelyAndNeverAddedToTodaysIntake() {
        String prior = "어제 식사 기록 1건: 열량 600 kcal · 단백질 30 g. "
                + "살펴본 어제 음식: synthetic-one. 일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.";
        String details = "어제 식사 기록의 단백질은 30 g으로, 하루 목표 100 g보다 적었어요.\n" + proteinSuffix();
        JsonObject report = completeCapture().observeGroundedReasons(groundedResult("PREVIOUS_DAY_PROTEIN_PLAN", details, prior));
        assertTrue("Yesterday and today are independently bound to their actual source rows",
                report.get("verifiedGoalFoodRelationshipCount").getAsInt() == 1
                        && report.get("allSelectedExplanationsMatchOwnRecords").getAsBoolean()
                        && report.get("verifiedPreviousDayRelationshipCount").getAsInt() == 1
                        && report.get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() == 1
                        && report.get("previousDayFoodAvailable").getAsBoolean()
                        && !report.get("previousDayExerciseAvailable").getAsBoolean());
        JsonObject carriedOver = completeCapture().observeGroundedReasons(groundedResult("PREVIOUS_DAY_PROTEIN_PLAN",
                details.replace("20 g에서 45.5 g", "50 g에서 75.5 g"), prior));
        assertTrue("Yesterday's protein must not be added to today's operands",
                carriedOver.get("verifiedExplanationCount").getAsInt() == 0);
        JsonObject wrongYesterday = completeCapture().observeGroundedReasons(groundedResult("PREVIOUS_DAY_PROTEIN_PLAN",
                details.replace("30 g으로", "31 g으로"), prior));
        assertTrue("A fabricated previous-day value must be rejected", wrongYesterday.get("verifiedExplanationCount").getAsInt() == 0);
        JsonObject obsoleteEvidence = completeCapture().observeGroundedReasons(groundedResult("PREVIOUS_DAY_PROTEIN_PLAN", details,
                prior.replace(" · 단백질 30 g.", " · 탄수화물 60 g · 단백질 30 g · 지방 20 g.")));
        assertTrue("An obsolete evidence format must not accidentally count as a selected current source",
                obsoleteEvidence.get("previousDayEvidenceSelectedCount").getAsInt() == 0
                        && obsoleteEvidence.get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() == 0);
        assertNoRawValues(report);
    }

    @Test public void fourRecordCaptureProvesYesterdayContextWithoutClaimingExerciseCausedTheChoice() {
        JsonArray foods = new JsonArray();
        foods.add(food(1, DAY.minusDays(1), "synthetic-one", 600, 60, 30, 20));
        foods.add(food(2, DAY, "synthetic-two", 400, 40, 20, 10));
        JsonArray exercises = new JsonArray();
        exercises.add(exercise(1, DAY.minusDays(1), "synthetic-previous", 25, 180));
        exercises.add(exercise(2, DAY, "synthetic-run", 30, 150));
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.from(DAY,
                profile(2000, 70, 65, true), foods, exercises);
        JsonObject context = basePersonalization("READY", 2000, 70, 65);
        context.add("today", today(true, 1, 400, 40, 20, 10, true, 30));
        context.add("recent", recent(2, 500, 50, 25, 15, 2, 55));
        String prior = "어제 식사 기록 1건: 열량 600 kcal · 단백질 30 g. "
                + "살펴본 어제 음식: synthetic-one. 어제 운동 기록 1건: 시간 25분 · 기록된 예상 소모량 180 kcal. "
                + "살펴본 어제 운동: synthetic-previous 25분 (기록된 예상 소모량 180 kcal). 일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.";
        String details = "어제 식사 기록의 단백질은 30 g으로, 하루 목표 100 g보다 적었어요.\n" + proteinSuffix()
                + "\n어제 기록한 ‘synthetic-previous’ 25분의 예상 소모량은 약 180 kcal예요.";
        JsonObject report = evidence.observeGroundedReasons(groundedResult(context, "PREVIOUS_DAY_PROTEIN_PLAN", details, prior));
        assertTrue("Both days are available but the previous-day menu relation is independently grounded",
                report.get("todayFoodAvailable").getAsBoolean() && report.get("todayExerciseAvailable").getAsBoolean()
                        && report.get("previousDayFoodAvailable").getAsBoolean() && report.get("previousDayExerciseAvailable").getAsBoolean()
                        && report.get("previousDayEvidenceSelectedCount").getAsInt() == 1
                        && report.get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() == 1
                        && report.get("previousDayExerciseDetailCount").getAsInt() == 1
                        && report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 0);
        JsonObject row = report.getAsJsonArray("selections").get(0).getAsJsonObject();
        assertTrue("A previous-day summary must stay brief and actually refer to yesterday",
                row.get("shortSummaryMentionsPreviousDay").getAsBoolean()
                        && row.get("previousDayEvidenceActuallySelected").getAsBoolean()
                        && row.get("previousDayRelationshipVerified").getAsBoolean()
                        && row.get("previousDayExerciseDetailsMatchOwnRecords").getAsBoolean()
                        && !row.get("exerciseToMenuRelationshipVerified").getAsBoolean());
        JsonObject wrongExercise = evidence.observeGroundedReasons(groundedResult(context, "PREVIOUS_DAY_PROTEIN_PLAN",
                details.replace("약 180 kcal", "약 181 kcal"), prior));
        assertTrue("The prior exercise detail must match its own record, not today's exercise or an invented value",
                wrongExercise.get("verifiedPreviousDayNutrientRelationshipCount").getAsInt() == 0
                        && wrongExercise.get("previousDayExerciseDetailCount").getAsInt() == 0);
        JsonObject wrongEvidence = evidence.observeGroundedReasons(groundedResult(context, "PREVIOUS_DAY_PROTEIN_PLAN", details,
                prior.replace("시간 25분", "시간 26분")));
        assertTrue("Mentioning yesterday is insufficient when its selected source evidence does not match",
                wrongEvidence.get("previousDayEvidenceSelectedCount").getAsInt() == 0
                        && wrongEvidence.get("verifiedPreviousDayRelationshipCount").getAsInt() == 0);
        assertNoRawValues(report);
    }

    @Test public void previousDayReportFieldsRemainClosedBooleansAndBoundedCounts() {
        String prior = "어제 식사 기록 1건: 열량 600 kcal · 단백질 30 g. "
                + "살펴본 어제 음식: synthetic-one. 일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.";
        JsonObject clean = completeCapture().observeGroundedReasons(groundedResult("PREVIOUS_DAY_PROTEIN_PLAN",
                "어제 식사 기록의 단백질은 30 g으로, 하루 목표 100 g보다 적었어요.\n" + proteinSuffix(), prior));
        for (String key : List.of("previousDayFoodAvailable", "previousDayExerciseAvailable", "verifiedPreviousDayRelationshipCount",
                "verifiedPreviousDayNutrientRelationshipCount", "previousDayExerciseDetailCount", "previousDayEvidenceSelectedCount")) {
            JsonObject wrong = clean.deepCopy(); wrong.addProperty(key, "synthetic-private"); boolean rejected = false;
            try { LiveDiningPersonalizationEvidence.assertGroundedSafe(wrong); } catch (AssertionError expected) { rejected = true; }
            assertTrue("Every new top-level report field must reject private text", rejected);
        }
        for (String key : List.of("previousDayEvidenceActuallySelected", "shortSummaryMentionsPreviousDay",
                "previousDayRelationshipVerified", "previousDayExerciseDetailsMatchOwnRecords")) {
            JsonObject wrong = clean.deepCopy(); wrong.getAsJsonArray("selections").get(0).getAsJsonObject().addProperty(key, "synthetic-private");
            boolean rejected = false;
            try { LiveDiningPersonalizationEvidence.assertGroundedSafe(wrong); } catch (AssertionError expected) { rejected = true; }
            assertTrue("Every new row report field must reject private text", rejected);
        }
        for (int count : new int[]{-1, 8}) {
            JsonObject wrong = clean.deepCopy(); wrong.addProperty("verifiedPreviousDayRelationshipCount", count); boolean rejected = false;
            try { LiveDiningPersonalizationEvidence.assertGroundedSafe(wrong); } catch (AssertionError expected) { rejected = true; }
            assertTrue("Report counts must remain inside their closed bounded domain", rejected);
        }
        assertNoRawValues(clean);
    }

    @Test public void selectedExplanationTypeUsesItsOwnClosedDomainInsteadOfTheSearchStatusDomain() {
        for (String type : List.of("PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN", "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN",
                "NAME_VARIETY", "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY", "PROTEIN_ENERGY_TRADEOFF", "INFORMATION_LIMITED"))
            assertTrue("Known explanation types must remain reportable without becoming generic search statuses",
                    type.equals(LiveGroundedMenuReasonsVerificationTest.safeExplanationType(type)));
        for (String type : new String[]{null, "", "READY", "COMPARED", "synthetic-private-menu-name", "PREVIOUS_DAY_PROTEIN_PLAN\nsynthetic-private"})
            assertTrue("Unknown types and arbitrary text must always reduce to the closed fallback",
                    "UNKNOWN".equals(LiveGroundedMenuReasonsVerificationTest.safeExplanationType(type)));
    }

    @Test public void yesterdayExerciseCanSupportTheChoiceWhenTodayHasNoExercise() {
        JsonArray foods = new JsonArray(); foods.add(food(2, DAY, "synthetic-two", 400, 40, 20, 10));
        JsonArray exercises = new JsonArray(); exercises.add(exercise(1, DAY.minusDays(1), "synthetic-run", 30, 150));
        LiveDiningPersonalizationEvidence evidence = LiveDiningPersonalizationEvidence.from(DAY,
                profile(2000, 70, 65, true), foods, exercises);
        JsonObject context = basePersonalization("READY", 2000, 70, 65);
        context.add("today", today(true, 1, 400, 40, 20, 10, false, null));
        context.add("recent", recent(1, 400, 40, 20, 10, 1, 30));
        String prior = "어제 운동 기록 1건: 시간 30분 · 기록된 예상 소모량 150 kcal. "
                + "살펴본 어제 운동: synthetic-run 30분 (기록된 예상 소모량 150 kcal). 일부 기록일 수 있으며 오늘 기록과 합산하거나 부족분을 이월하지 않아요.";
        String details = activityPrefix(150).replace("오늘", "어제")
                + "‘synthetic-menu’ 메뉴의 열량 450.5 kcal를 더하면 오늘 섭취 기록은 400 kcal에서 850.5 kcal가 돼요. 하루 섭취 목표는 2000 kcal예요.";
        JsonObject report = evidence.observeGroundedReasons(groundedResult(context, "ACTIVITY_CALORIE_PLAN", details, prior));
        assertTrue("A real yesterday activity must be labeled yesterday rather than invented as today's exercise",
                !report.get("todayExerciseAvailable").getAsBoolean()
                        && report.get("verifiedExerciseMenuRelationshipCount").getAsInt() == 1
                        && report.get("allSelectedExplanationsMatchOwnRecords").getAsBoolean());
        JsonObject wrongDay = evidence.observeGroundedReasons(groundedResult(context, "ACTIVITY_CALORIE_PLAN",
                details.replace("어제", "오늘"), prior));
        assertTrue("A stale exercise cannot silently become today's activity", wrongDay.get("verifiedExplanationCount").getAsInt() == 0);
        assertNoRawValues(report);
    }

    @Test public void displayedGaugeArithmeticIsCheckedAgainstIndependentOwnRecordsAndNeverAddsYesterdayOrExercise() {
        var result = groundedResult("PREVIOUS_DAY_PROTEIN_PLAN", proteinSuffix(), "synthetic");
        var menu = result.places.get(0).menus.get(0);
        var rows = List.of(
                nutrientRow("calories", "kcal", "400", "450.5", "850.5", "2000", null),
                nutrientRow("protein", "g", "20", "25.5", "45.5", "100", "30"));
        assertTrue("The gauge must use independent same-day totals and keep yesterday separate",
                completeCapture().displayedNutritionMatchesOwnRecords(rows, menu, "PREVIOUS_DAY_PROTEIN_PLAN"));
        var carriedOver = List.of(rows.get(0), nutrientRow("protein", "g", "20", "25.5", "75.5", "100", "30"));
        assertFalse("Yesterday's protein cannot enter the projected total",
                completeCapture().displayedNutritionMatchesOwnRecords(carriedOver, menu, "PREVIOUS_DAY_PROTEIN_PLAN"));
        var extraAllowance = List.of(nutrientRow("calories", "kcal", "400", "450.5", "850.5", "2150", null), rows.get(1));
        assertFalse("Recorded exercise burn cannot raise the target",
                completeCapture().displayedNutritionMatchesOwnRecords(extraAllowance, menu, "PREVIOUS_DAY_PROTEIN_PLAN"));
        assertFalse("A published nutrient must not disappear from the verification",
                completeCapture().displayedNutritionMatchesOwnRecords(List.of(rows.get(1)), menu, "PREVIOUS_DAY_PROTEIN_PLAN"));
    }

    private static com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Row nutrientRow(String key, String unit,
            String current, String menu, String projected, String target, String previous) {
        return new com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Row(key, key, unit,
                new java.math.BigDecimal(current), new java.math.BigDecimal(menu), new java.math.BigDecimal(projected),
                new java.math.BigDecimal(target), previous == null ? null : new java.math.BigDecimal(previous));
    }

    private static void assertNoRawValues(JsonObject report) {
        String encoded = report.toString();
        assertTrue("Only closed types, counts and booleans may leave RAM",
                !encoded.contains("synthetic") && !encoded.contains("2000") && !encoded.contains("150") && !encoded.contains("45.5"));
        LiveDiningPersonalizationEvidence.assertGroundedSafe(report);
    }
    private static String exerciseEvidence(Integer burn) {
        return "오늘 기록한 운동 일부: synthetic-run 30분"
                + (burn == null ? " (소모 칼로리 미기록)" : " (기록된 예상 소모량 " + burn + " kcal)")
                + ". 소모량은 추정치이며 추가 섭취 허용량이 아니에요.";
    }
    private static String activityPrefix(Integer burn) {
        return burn == null ? "오늘 ‘synthetic-run’ 30분을 기록했어요. 소모 칼로리는 기록되지 않았어요.\n"
                : burn == 0 ? "오늘 기록한 ‘synthetic-run’ 30분의 소모량은 0 kcal로 기록돼 있어요.\n"
                : "오늘 기록한 ‘synthetic-run’ 30분의 예상 소모량은 약 " + burn + " kcal예요.\n";
    }
    private static String proteinSuffix() {
        return "‘synthetic-menu’ 메뉴의 단백질 25.5 g을 더하면 오늘 기록은 20 g에서 45.5 g이 돼요(하루 목표 100 g).";
    }
    private static NearbyRestaurantsActivity.PlacesResult groundedResult(String type, String details, String reason) {
        return groundedResult(completePersonalization(), type, details, reason);
    }
    private static NearbyRestaurantsActivity.PlacesResult groundedResult(JsonObject context, String type, String details, String reason) {
        String ref = String.format(java.util.Locale.ROOT, "%064x", 1);
        JsonObject menu = new JsonObject(); menu.addProperty("menuId", "synthetic-menu"); menu.addProperty("name", "synthetic-menu");
        menu.addProperty("portion", "단품 200 g"); menu.addProperty("portionStatus", "KNOWN");
        menu.addProperty("nutritionStatus", "PARTIAL"); menu.addProperty("calories", 450.5); menu.addProperty("protein", 25.5);
        menu.addProperty("useBasis", "PUBLIC_FACTS_ONLY"); menu.addProperty("sourceUrl", "https://menu.example.invalid/facts");
        menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
        menu.addProperty("comparisonRef", ref);
        JsonArray menus = new JsonArray(); menus.add(menu);
        JsonObject place = new JsonObject(); place.addProperty("placeId", "synthetic-place"); place.addProperty("name", "synthetic-place");
        place.addProperty("menuAvailability", "AVAILABLE"); place.add("recommendedMenus", menus);
        String summary = "ACTIVITY_CALORIE_PLAN".equals(type)
                ? details.startsWith("어제") ? "어제 운동과 오늘 식사 기록을 살펴보고, 하루 섭취 목표에 맞춰 골랐어요."
                : "오늘 운동과 식사 기록을 함께 살펴보고, 하루 섭취 목표에 맞춰 골랐어요."
                : "PREVIOUS_DAY_PROTEIN_PLAN".equals(type) ? "어제와 오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요."
                : details.startsWith("어제") ? "어제 운동 기록도 살펴보고, 오늘은 단백질을 보탤 수 있는 메뉴를 골랐어요."
                : "운동한 오늘, 하루 목표 안에서 단백질을 보탤 수 있는 메뉴를 골랐어요.";
        JsonObject detail = new JsonObject(); detail.addProperty("type", type); detail.addProperty("summary", summary); detail.add("tradeoffs", new JsonArray());
        JsonArray calculations = new JsonArray(); for (String line : details.split("\\n")) calculations.add(line);
        detail.add("details", calculations);
        List<String> reasons = "ACTIVITY_CALORIE_PLAN".equals(type) ? List.of(reason,
                "오늘 입력한 음식 기록은 400 kcal예요. 입력하지 않은 식사는 포함되지 않아요.",
                "저장한 하루 목표는 2000 kcal예요. 한 끼의 섭취 제한은 아니에요.", "이 메뉴의 공개 열량은 450.5 kcal예요.")
                : List.of(reason, "오늘 기록한 영양소: 탄수화물 40g · 단백질 20g · 지방 10g. 일부 기록일 수 있어요.",
                "앱의 하루 단백질 목표는 100 g이에요. 저장한 열량 목표에서 배분한 참고값이며 의학적 필요량은 아니에요.",
                "이 메뉴의 공개 단백질은 25.5 g이에요.");
        NearbyRestaurantsActivity.MenuComparisonResult comparison = new NearbyRestaurantsActivity.MenuComparisonResult("COMPARED", 1, 1,
                List.of(new NearbyRestaurantsActivity.MenuComparisonRanking(ref, 1, "NUTRITION", reasons, List.of(),
                        NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(detail))));
        return new NearbyRestaurantsActivity.PlacesResult("", "DISTANCE", new NearbyRestaurantsActivity.Personalization(context), null,
                List.of(NearbyRestaurantsActivity.Place.parse(place)), new NearbyRestaurantsActivity.MealGuidance("INSUFFICIENT_RECORDS", "", List.of()), comparison);
    }

    private static boolean selected(JsonObject report, String key) {
        return report.getAsJsonObject(key).get("selectedTypeCount").getAsInt() > 0;
    }
    private static LiveDiningPersonalizationEvidence completeCapture() {
        return completeCapture(150);
    }
    private static LiveDiningPersonalizationEvidence completeCapture(Integer burn) {
        JsonArray foods = new JsonArray();
        foods.add(food(1, DAY.minusDays(1), "synthetic-one", 600, 60, 30, 20));
        foods.add(food(2, DAY, "synthetic-two", 400, 40, 20, 10));
        JsonArray exercises = new JsonArray(); exercises.add(exercise(1, DAY, "synthetic-run", 30, burn));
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
    private static JsonObject exercise(long id, LocalDate date, String name, int duration, Integer burn) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("date", date.toString());
        value.addProperty("exerciseName", name); value.addProperty("duration", duration); put(value, "caloriesBurned", burn); return value;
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
