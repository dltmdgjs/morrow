package com.daniel.health.morrow;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.Request;
import okio.Timeout;
import org.junit.Test;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import static org.junit.Assert.*;

/** Synthetic parsing and invalidation only. No API, session, device location or provider calls. */
public final class MenuComparisonUiDataTest {
    @Test public void popularityKeepsTheServerOrderEvenWhenTheFirstRestaurantIsFarther() {
        JsonObject response = restaurants(menu(1, false), menu(2, false));
        response.getAsJsonArray("restaurants").get(0).getAsJsonObject().addProperty("distanceMeters", 1000);
        response.getAsJsonArray("restaurants").get(1).getAsJsonObject().addProperty("distanceMeters", 10);
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(response);
        assertEquals("POPULARITY", result.ranking);
        assertEquals("place-0", result.places.get(0).placeId);
        assertEquals("place-1", result.places.get(1).placeId);
    }

    @Test public void refsCollectWholeCurrentResultUniquelyAndNeverIncludePreviewOrInventedRefs() {
        JsonObject valid = menu(1, false), duplicate = menu(1, false), preview = menu(2, true), invalid = menu(3, false);
        invalid.addProperty("comparisonRef", ref(3).toUpperCase(java.util.Locale.ROOT).replace('0', 'G'));
        NearbyRestaurantsActivity.NearbyState state = state(restaurants(valid, duplicate, preview, invalid));
        assertEquals(Collections.singletonList(ref(1)), state.comparisonRefs());
        assertEquals("", state.result.places.get(2).menus.get(0).comparisonRef);
        assertTrue(state.result.places.get(2).menus.get(0).developmentPreview);
        assertEquals("", state.result.places.get(3).menus.get(0).comparisonRef);
        assertEquals(450.5, state.result.places.get(2).menus.get(0).calories, 0.0);
        try { state.comparisonRefs().clear(); fail("Request references must be detached and immutable"); }
        catch (UnsupportedOperationException expected) { }
        JsonObject old = menu(4, false); old.remove("comparisonRef");
        assertEquals("", NearbyRestaurantsActivity.Menu.parse(old).comparisonRef);
        assertTrue(state(restaurants(old)).comparisonRefs().isEmpty());
    }

    @Test public void refsAreBoundedToSixtyAndDatesAreRecheckedBeforeComparison() {
        JsonObject[] menus = new JsonObject[63];
        for (int index = 0; index < menus.length; index++) menus[index] = menu(index + 1, false);
        NearbyRestaurantsActivity.NearbyState state = state(restaurants(menus));
        assertEquals(60, state.comparisonRefs().size());
        assertEquals(ref(1), state.comparisonRefs().get(0));
        assertEquals(ref(60), state.comparisonRefs().get(59));
        JsonObject expired = menu(1, false); expired.addProperty("expiresAt", LocalDate.now().minusDays(1).toString());
        assertFalse(new NearbyRestaurantsActivity.Menu(expired).eligibleComparisonRef());
    }

    @Test public void issuedRefsAllowUnpublishedPortionOrNutritionWithoutInventingValues() {
        JsonObject unknownPortion = menu(1, false);
        unknownPortion.addProperty("portionStatus", "UNKNOWN"); unknownPortion.add("portion", com.google.gson.JsonNull.INSTANCE);
        JsonObject unknownNutrition = menu(2, false); unknownNutrition.addProperty("nutritionStatus", "UNAVAILABLE");
        assertTrue(new NearbyRestaurantsActivity.Menu(unknownPortion).eligibleComparisonRef());
        assertTrue(new NearbyRestaurantsActivity.Menu(unknownNutrition).eligibleComparisonRef());
        assertEquals(450.5, new NearbyRestaurantsActivity.Menu(unknownPortion).calories, 0.0);
        assertTrue(Double.isNaN(new NearbyRestaurantsActivity.Menu(unknownNutrition).calories));
        JsonObject onlyName = nameOnlyMenu(4, false);
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(onlyName);
        assertNotNull(parsed); assertTrue(parsed.eligibleComparisonRef());
        assertEquals("UNKNOWN", parsed.portionStatus); assertEquals("", parsed.portion);
        assertEquals("", parsed.nutritionSourceUrl);
        for (double value : new double[]{parsed.calories, parsed.carbohydrate, parsed.protein, parsed.fat}) assertTrue(Double.isNaN(value));
        assertFalse(NearbyRestaurantsActivity.Menu.parse(nameOnlyMenu(5, true)).eligibleComparisonRef());
        onlyName.remove("comparisonRef");
        assertFalse(NearbyRestaurantsActivity.Menu.parse(onlyName).eligibleComparisonRef());
        assertTrue(new NearbyRestaurantsActivity.Menu(menu(3, false)).eligibleComparisonRef());
    }

    @Test public void comparisonBasisIsOptionalAndTypedWithoutInferringFactsFromLegacyResponses() {
        JsonObject legacy = comparison(ref(1));
        NearbyRestaurantsActivity.MenuComparisonRanking original = NearbyRestaurantsActivity.MenuComparisonResult
                .parse(legacy, Collections.singletonList(ref(1))).rankings.get(0);
        assertEquals("", original.comparisonBasis); assertEquals("내 기록 비교 · 1순위", original.priorityLabel());
        for (String basis : Arrays.asList("MENU_NAME", "NUTRITION")) {
            JsonObject data = comparison(ref(1)); data.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("comparisonBasis", basis);
            NearbyRestaurantsActivity.MenuComparisonResult parsed = NearbyRestaurantsActivity.MenuComparisonResult.parse(data, Collections.singletonList(ref(1)));
            assertEquals("COMPARED", parsed.status); assertEquals(basis, parsed.rankings.get(0).comparisonBasis);
            assertEquals(basis.equals("MENU_NAME") ? "메뉴명 기준 참고 · 1순위" : "내 기록 비교 · 1순위", parsed.rankings.get(0).priorityLabel());
        }
        for (com.google.gson.JsonElement invalid : Arrays.asList(com.google.gson.JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive(false), new com.google.gson.JsonPrimitive(1), new JsonObject(), new JsonArray(),
                new com.google.gson.JsonPrimitive(""), new com.google.gson.JsonPrimitive("NAME_ONLY"),
                new com.google.gson.JsonPrimitive(" MENU_NAME "), new com.google.gson.JsonPrimitive("menu_name"))) {
            JsonObject data = comparison(ref(1)); data.getAsJsonArray("rankings").get(0).getAsJsonObject().add("comparisonBasis", invalid);
            assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(data, Collections.singletonList(ref(1))).status);
        }
    }

    @Test public void unavailableComparisonExplainsMissingLinksPreviewAndUnusableRefsSeparately() {
        String noLinks = state(restaurants()).unavailableComparisonMessage();
        assertTrue(noLinks.contains("연결된 메뉴 자료가 없어요")); assertTrue(noLinks.contains("Google Maps의 메뉴 정보와는 별도로"));
        String pending = state(restaurants(nameOnlyMenu(1, true))).unavailableComparisonMessage();
        assertTrue(pending.contains("사용 검토 중인 개발용 자료")); assertFalse(pending.contains("메뉴 자료가 없어요"));
        JsonObject approvedWithoutRef = nameOnlyMenu(2, false); approvedWithoutRef.remove("comparisonRef");
        String missingRef = state(restaurants(approvedWithoutRef)).unavailableComparisonMessage();
        assertTrue(missingRef.contains("메뉴 자료는 연결되어 있지만")); assertTrue(missingRef.contains("비교 정보가 없어요"));
        assertFalse(missingRef.contains("사용 검토 중"));
        assertEquals(missingRef, state(restaurants(nameOnlyMenu(1, true), approvedWithoutRef)).unavailableComparisonMessage());
    }

    @Test public void arrayOrderDefinesPriorityAndComparisonNeverChangesOfficialFactsOrGoogleOrder() {
        NearbyRestaurantsActivity.NearbyState state = state(restaurants(menu(1, false), menu(2, false)));
        NearbyRestaurantsActivity.Menu before = state.result.places.get(0).menus.get(0);
        JsonObject response = comparison(ref(2), ref(1));
        response.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("priority", 99);
        response.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("calories", 0);
        NearbyRestaurantsActivity.MenuComparisonResult result = NearbyRestaurantsActivity.MenuComparisonResult.parse(response, state.comparisonRefs());
        assertEquals("COMPARED", result.status);
        assertEquals(1, result.forRef(ref(2)).priority);
        assertEquals(2, result.forRef(ref(1)).priority);
        assertEquals(450.5, before.calories, 0.0);
        assertTrue(Double.isNaN(before.carbohydrate));
        assertEquals("place-0", state.result.places.get(0).placeId);
        assertEquals("menu-1", state.result.places.get(0).menus.get(0).menuId);
        assertNull(result.forRef(ref(50)));
    }

    @Test public void acceptsFiveValidatedPlainReasonsButUnknownDuplicateOrInvalidRefsFailClosed() {
        JsonObject response = comparison(ref(1));
        JsonArray reasons = new JsonArray();
        for (String line : Arrays.asList("검증된 선택 이유", "공식 열량 근거", "기록 요약 근거", "분량 확인 근거", "<b>문자 그대로</b>")) reasons.add(line);
        response.getAsJsonArray("rankings").get(0).getAsJsonObject().add("reasons", reasons);
        NearbyRestaurantsActivity.MenuComparisonResult parsed = NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Collections.singletonList(ref(1)));
        assertEquals("COMPARED", parsed.status);
        assertEquals(5, parsed.rankings.get(0).reasons.size());
        assertEquals("<b>문자 그대로</b>", parsed.rankings.get(0).reasons.get(4));
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(ref(2)), Collections.singletonList(ref(1))).status);
        assertEquals("Duplicate selections must be rejected independently of the input count", "UNAVAILABLE",
                NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(ref(1), ref(1)), Arrays.asList(ref(1), ref(2))).status);
        response.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("comparisonRef", "not-an-issued-reference");
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Collections.singletonList(ref(1))).status);
    }

    @Test public void relationalExplanationIsAdditiveImmutableAndKeepsExactFactEvidence() {
        JsonObject response = comparison(ref(1));
        JsonObject selection = response.getAsJsonArray("rankings").get(0).getAsJsonObject();
        List<String> originalFacts = NearbyRestaurantsActivity.MenuComparisonResult.parse(response,
                Collections.singletonList(ref(1))).rankings.get(0).reasons;
        selection.add("explanation", explanation());
        NearbyRestaurantsActivity.MenuComparisonRanking value = NearbyRestaurantsActivity.MenuComparisonResult
                .parse(response, Collections.singletonList(ref(1))).rankings.get(0);
        assertNotNull(value.explanation);
        assertEquals("PROTEIN_PLAN_PROGRESS", value.explanation.type);
        assertEquals("입력한 목표와 식사 기록에 비해 단백질을 더할 선택지여서 이 메뉴를 골랐어요.", value.explanation.summary);
        assertEquals(originalFacts, value.reasons);
        assertEquals(Collections.singletonList("기록하지 않은 식사까지 반영한 결과는 아니에요."), value.explanation.tradeoffs);
        try { value.explanation.tradeoffs.clear(); fail("Explanation must be detached and immutable"); }
        catch (UnsupportedOperationException expected) { }
        selection.getAsJsonObject("explanation").addProperty("summary", "나중에 바뀐 원본");
        assertFalse(value.explanation.summary.contains("나중에"));
    }

    @Test public void allSupportedExplanationTypesUsePlainTextWithoutChangingMissingNutrition() {
        for (String type : Arrays.asList("PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN", "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN",
                "NAME_VARIETY", "PROTEIN_ENERGY_TRADEOFF", "INFORMATION_LIMITED", "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY")) {
            JsonObject detail = explanation(); detail.addProperty("type", type);
            detail.addProperty("summary", "<b>서버 설명은 문자 그대로</b>");
            JsonObject response = comparison(ref(1)); response.getAsJsonArray("rankings").get(0).getAsJsonObject().add("explanation", detail);
            NearbyRestaurantsActivity.MenuComparisonRanking value = NearbyRestaurantsActivity.MenuComparisonResult
                    .parse(response, Collections.singletonList(ref(1))).rankings.get(0);
            assertEquals(type, value.explanation.type);
            assertEquals("<b>서버 설명은 문자 그대로</b>", value.explanation.summary);
        }
        JsonObject onlyName = nameOnlyMenu(1, false), response = restaurants(onlyName);
        JsonObject comparison = comparison(ref(1));
        JsonObject selection = comparison.getAsJsonArray("rankings").get(0).getAsJsonObject();
        selection.addProperty("comparisonBasis", "MENU_NAME");
        JsonObject detail = explanation(); detail.addProperty("type", "NAME_VARIETY"); selection.add("explanation", detail);
        response.add("menuPersonalization", comparison);
        NearbyRestaurantsActivity.PlacesResult value = NearbyRestaurantsActivity.PlacesResult.parse(response);
        assertEquals("COMPARED", value.menuPersonalization.status);
        assertNotNull(value.menuPersonalization.rankings.get(0).explanation);
        assertEquals("", value.places.get(0).menus.get(0).portion);
        assertTrue(Double.isNaN(value.places.get(0).menus.get(0).calories));
        assertTrue(Double.isNaN(value.places.get(0).menus.get(0).protein));
    }

    @Test public void mealSummaryDoesNotRepeatAnyIndividualMenuReason() {
        JsonObject response = restaurants(menu(1, false));
        JsonObject automatic = comparison(ref(1));
        JsonObject selection = automatic.getAsJsonArray("rankings").get(0).getAsJsonObject();
        selection.addProperty("comparisonBasis", "NUTRITION"); selection.add("explanation", explanation());
        response.add("menuPersonalization", automatic);
        NearbyRestaurantsActivity.PlacesResult value = NearbyRestaurantsActivity.PlacesResult.parse(response);
        assertEquals("목표와 최근 기록을 참고해 메뉴를 골랐어요.", value.mealSummary());
        assertNotEquals(value.menuPersonalization.rankings.get(0).explanation.summary, value.mealSummary());
        selection.remove("explanation");
        NearbyRestaurantsActivity.PlacesResult legacy = NearbyRestaurantsActivity.PlacesResult.parse(response);
        assertNull(legacy.menuPersonalization.rankings.get(0).explanation);
        assertEquals(value.mealSummary(), legacy.mealSummary());
    }

    @Test public void optionalCalculationsAreBoundedImmutableAndOnlyIncludedInDetails() {
        JsonObject supplied = explanation();
        assertTrue(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied).details.isEmpty());
        JsonArray calculations = new JsonArray(); calculations.add("오늘 단백질 35 g + 메뉴 25 g = 60 g");
        calculations.add("오늘 운동 30분 · 예상 소모량 150 kcal"); supplied.add("details", calculations);
        NearbyRestaurantsActivity.MenuRecommendationExplanation detail = NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied);
        assertEquals(2, detail.details.size());
        assertFalse(detail.summary.contains("150 kcal"));
        try { detail.details.clear(); fail("Calculation details must be immutable"); }
        catch (UnsupportedOperationException expected) { }
        for (com.google.gson.JsonElement invalid : Arrays.asList(com.google.gson.JsonNull.INSTANCE,
                new JsonObject(), new com.google.gson.JsonPrimitive("not a list"))) {
            JsonObject value = explanation(); value.add("details", invalid);
            assertNull(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(value));
        }
        for (com.google.gson.JsonElement invalid : Arrays.asList(com.google.gson.JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive(""), new com.google.gson.JsonPrimitive(false),
                new com.google.gson.JsonPrimitive("x".repeat(501)), new com.google.gson.JsonPrimitive("unsafe\u0000line"))) {
            JsonObject value = explanation(); JsonArray values = new JsonArray(); values.add(invalid); value.add("details", values);
            assertNull(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(value));
        }
        JsonArray full = new JsonArray(); for (int index = 0; index < 4; index++) full.add("x".repeat(500));
        supplied.add("details", full); assertNotNull(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied));
        full.add("too many"); assertNull(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied));
    }

    @Test public void detailTextKeepsCalculationsAndCautionsOnceWithoutLosingLegacyFacts() {
        JsonObject supplied = explanation(); JsonArray calculations = new JsonArray();
        calculations.add("오늘 단백질 35 g + 메뉴 25 g = 60 g"); calculations.add("검증된 공식 정보");
        supplied.add("details", calculations);
        NearbyRestaurantsActivity.MenuComparisonRanking ranking = new NearbyRestaurantsActivity.MenuComparisonRanking(ref(1), 1, "MENU_NAME",
                Arrays.asList("검증된 공식 정보", "추가 공식 정보"),
                Arrays.asList("기록하지 않은 식사까지 반영한 결과는 아니에요.", "추가 주의사항"),
                NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied));
        String text = ranking.detailText();
        assertTrue(text.contains("비교에 사용한 사실")); assertTrue(text.contains("참고할 점"));
        for (String unique : Arrays.asList("검증된 공식 정보", "기록하지 않은 식사까지 반영한 결과는 아니에요."))
            assertEquals(1, text.split(java.util.regex.Pattern.quote(unique), -1).length - 1);
        assertTrue(text.contains("오늘 단백질 35 g + 메뉴 25 g = 60 g"));
        assertTrue(text.contains("추가 공식 정보")); assertTrue(text.contains("추가 주의사항"));
        assertTrue(text.contains("메뉴명만 참고한 안내예요."));
    }

    @Test public void malformedOrFutureExplanationFallsBackToLegacyFactsWithoutHidingAValidSelection() {
        List<com.google.gson.JsonElement> malformed = new java.util.ArrayList<>(Arrays.asList(
                com.google.gson.JsonNull.INSTANCE, new JsonArray(), new com.google.gson.JsonPrimitive(true),
                new com.google.gson.JsonPrimitive(1), new com.google.gson.JsonPrimitive("not-an-object"), new JsonObject()));
        for (String key : Arrays.asList("type", "summary", "tradeoffs")) {
            JsonObject missing = explanation(); missing.remove(key); malformed.add(missing);
            for (com.google.gson.JsonElement invalid : Arrays.asList(com.google.gson.JsonNull.INSTANCE,
                    new com.google.gson.JsonPrimitive(false), new com.google.gson.JsonPrimitive(10), new JsonObject())) {
                JsonObject wrongType = explanation(); wrongType.add(key, invalid); malformed.add(wrongType);
            }
        }
        JsonObject future = explanation(); future.addProperty("type", "UNREVIEWED_GENERATED_TEXT"); malformed.add(future);
        for (String summary : Arrays.asList("", "  ", "x".repeat(501), "unsafe\u0000line")) {
            JsonObject invalid = explanation(); invalid.addProperty("summary", summary); malformed.add(invalid);
        }
        for (com.google.gson.JsonElement tradeoff : Arrays.asList(new com.google.gson.JsonPrimitive(""),
                new com.google.gson.JsonPrimitive("x".repeat(301)), new com.google.gson.JsonPrimitive("unsafe\u0000line"),
                new com.google.gson.JsonPrimitive(false), new JsonObject(), com.google.gson.JsonNull.INSTANCE)) {
            JsonObject invalid = explanation(); JsonArray values = new JsonArray(); values.add(tradeoff);
            invalid.add("tradeoffs", values); malformed.add(invalid);
        }
        JsonObject oversized = explanation(); JsonArray values = new JsonArray();
        for (int index = 0; index < 4; index++) values.add("검증용 한계");
        oversized.add("tradeoffs", values); malformed.add(oversized);
        for (com.google.gson.JsonElement supplied : malformed) {
            JsonObject response = comparison(ref(1)); response.getAsJsonArray("rankings").get(0).getAsJsonObject().add("explanation", supplied);
            NearbyRestaurantsActivity.MenuComparisonResult value = NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Collections.singletonList(ref(1)));
            assertEquals("COMPARED", value.status);
            assertNull(value.rankings.get(0).explanation);
            assertEquals(Collections.singletonList("검증된 공식 정보와 기록을 참고한 이유"), value.rankings.get(0).reasons);
        }
    }

    @Test public void explanationAllowsBoundedEmptyTradeoffsAndFutureMetadataWithoutCoercion() {
        JsonObject supplied = explanation(); supplied.addProperty("summary", "x".repeat(500));
        JsonArray limits = new JsonArray(); for (int index = 0; index < 3; index++) limits.add("y".repeat(300));
        supplied.add("tradeoffs", limits); supplied.addProperty("futureDisplayMetadata", "ignored");
        assertNotNull(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied));
        supplied.add("tradeoffs", new JsonArray());
        assertTrue(NearbyRestaurantsActivity.MenuRecommendationExplanation.parse(supplied).tradeoffs.isEmpty());
        assertNull(new NearbyRestaurantsActivity.MenuComparisonRanking(ref(1), 1,
                Collections.singletonList("구버전 근거"), Collections.emptyList()).explanation);
    }

    @Test public void unknownProvidersCountsAndOversizedOrMissingReasonsFailClosedWithoutHidingSearchResults() {
        for (String field : Arrays.asList("provider", "comparedMenuCount", "inputMenuCount")) {
            JsonObject bad = comparison(ref(1));
            if (field.equals("provider")) bad.addProperty(field, "OTHER"); else bad.addProperty(field, 61);
            assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(bad, Collections.singletonList(ref(1))).status);
        }
        JsonObject bad = comparison(ref(1)); bad.getAsJsonArray("rankings").get(0).getAsJsonObject().remove("reasons");
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(bad, Collections.singletonList(ref(1))).status);
        bad = comparison(ref(1)); JsonArray tooMany = new JsonArray(); for (int index = 0; index < 6; index++) tooMany.add("reason");
        bad.getAsJsonArray("rankings").get(0).getAsJsonObject().add("reasons", tooMany);
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(bad, Collections.singletonList(ref(1))).status);
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(ref(1), ref(2), ref(3), ref(4)), Arrays.asList(ref(1), ref(2), ref(3), ref(4))).status);
    }

    @Test public void unavailableNoEligibleAndReviewRequiredNeverDisplaySuppliedSelections() {
        for (String status : Arrays.asList("UNAVAILABLE", "NO_ELIGIBLE_MENUS", "REVIEW_REQUIRED")) {
            JsonObject response = comparison(ref(1)); response.addProperty("status", status);
            NearbyRestaurantsActivity.MenuComparisonResult result = NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Collections.singletonList(ref(1)));
            assertEquals(status, result.status); assertTrue(result.rankings.isEmpty());
        }
    }

    @Test public void aUsefulComparisonCanReturnNoSelectionWithoutBecomingAProviderFailure() {
        JsonObject response = comparison(ref(1), ref(2)); response.addProperty("status", "NO_USEFUL_SELECTION");
        response.addProperty("comparedMenuCount", 0); response.add("rankings", new JsonArray());
        NearbyRestaurantsActivity.MenuComparisonResult result = NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Arrays.asList(ref(1), ref(2)));
        assertEquals("NO_USEFUL_SELECTION", result.status); assertEquals(2, result.inputMenuCount);
        assertEquals(0, result.comparedMenuCount); assertTrue(result.rankings.isEmpty());
        assertNotEquals("NO_ELIGIBLE_MENUS", result.status); assertNotEquals("UNAVAILABLE", result.status);
    }

    @Test public void malformedNoUsefulSelectionsCannotSmuggleRanksOrRelaxTheManualCounts() {
        JsonObject valid = comparison(ref(1)); valid.addProperty("status", "NO_USEFUL_SELECTION");
        valid.addProperty("comparedMenuCount", 0); valid.add("rankings", new JsonArray());
        for (int input : new int[]{0, -1, 2, 61}) {
            JsonObject response = valid.deepCopy(); response.addProperty("inputMenuCount", input);
            assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(response, Collections.singletonList(ref(1))).status);
        }
        JsonObject nonEmpty = valid.deepCopy(); nonEmpty.add("rankings", comparison(ref(1)).getAsJsonArray("rankings"));
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(nonEmpty, Collections.singletonList(ref(1))).status);
        JsonObject compared = valid.deepCopy(); compared.addProperty("comparedMenuCount", 1);
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(compared, Collections.singletonList(ref(1))).status);
        JsonObject provider = valid.deepCopy(); provider.addProperty("provider", "OTHER");
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(provider, Collections.singletonList(ref(1))).status);
    }

    @Test public void generationForegroundConsentSessionAndCurrentRefGuardsRejectStaleResponses() {
        NearbyRestaurantsActivity.NearbyState state = comparingState();
        List<String> refs = state.comparisonRefs();
        assertTrue(state.currentComparison(7, 5, refs));
        assertFalse(state.currentComparison(6, 5, refs)); assertFalse(state.currentComparison(7, 6, refs));
        state.aiForeground = false; assertFalse(state.currentComparison(7, 5, refs)); state.aiForeground = true;
        state.aiConsented = false; assertFalse(state.currentComparison(7, 5, refs)); state.aiConsented = true;
        state.aiSessionValid = () -> false; assertFalse(state.currentComparison(7, 5, refs));
        state.aiSessionValid = () -> { throw new IllegalStateException("scope no longer exists"); };
        assertFalse(state.currentComparison(7, 5, refs)); state.aiSessionValid = () -> true;
        state.result = NearbyRestaurantsActivity.PlacesResult.parse(restaurants(menu(2, false)));
        assertFalse(state.currentComparison(7, 5, refs));
        state.result = NearbyRestaurantsActivity.PlacesResult.parse(restaurants(menu(1, false))); state.cleared = true;
        assertFalse(state.currentComparison(7, 5, refs));
    }

    @Test public void radiusSearchCancellationAndAccountChangeDiscardTheIndependentAiHandleAndAnnotations() {
        for (int operation = 0; operation < 3; operation++) {
            NearbyRestaurantsActivity.NearbyState state = comparingState();
            FixtureCall pending = new FixtureCall(); state.aiRequest = pending;
            state.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(ref(1)), state.comparisonRefs());
            if (operation == 0) assertTrue(state.changeRadius(300));
            else if (operation == 1) state.cancelSearch();
            else assertTrue(state.attachAccount(6));
            assertTrue(pending.isCanceled()); assertNull(state.aiRequest); assertTrue(state.aiResult.rankings.isEmpty());
            assertTrue(state.aiGeneration > 7);
            if (operation == 2) { assertTrue(state.result.places.isEmpty()); assertNull(state.selected); assertFalse(state.aiConsented); }
            else assertEquals("place-0", state.result.places.get(0).placeId);
        }
    }

    private static NearbyRestaurantsActivity.NearbyState state(JsonObject response) {
        NearbyRestaurantsActivity.NearbyState state = new NearbyRestaurantsActivity.NearbyState();
        state.result = NearbyRestaurantsActivity.PlacesResult.parse(response); return state;
    }
    private static NearbyRestaurantsActivity.NearbyState comparingState() {
        NearbyRestaurantsActivity.NearbyState state = state(restaurants(menu(1, false)));
        state.consented = state.aiConsented = state.aiForeground = true; state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
        state.aiStage = NearbyRestaurantsActivity.AiStage.COMPARING; state.ownerMemberId = 5; state.aiGeneration = 7; state.aiSessionValid = () -> true;
        return state;
    }
    private static String ref(int id) { return String.format(java.util.Locale.ROOT, "%064x", id); }
    private static JsonObject menu(int id, boolean preview) {
        JsonObject data = new JsonObject(); data.addProperty("menuId", "menu-" + id); data.addProperty("name", "검증용 메뉴 " + id);
        data.addProperty("portion", "단품 200g"); data.addProperty("nutritionStatus", "PARTIAL"); data.addProperty("calories", 450.5);
        data.addProperty("protein", 25.5); data.addProperty("sourceUrl", "https://menu.example.invalid/facts");
        data.addProperty("checkedAt", LocalDate.now().toString()); data.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
        data.addProperty("comparisonRef", ref(id)); data.addProperty("developmentPreview", preview); return data;
    }
    private static JsonObject nameOnlyMenu(int id, boolean preview) {
        JsonObject data = menu(id, preview);
        data.addProperty("portionStatus", "UNKNOWN"); data.add("portion", com.google.gson.JsonNull.INSTANCE);
        data.addProperty("nutritionStatus", "UNAVAILABLE"); data.add("nutritionSourceUrl", com.google.gson.JsonNull.INSTANCE);
        for (String key : Arrays.asList("calories", "carbohydrate", "protein", "fat")) data.add(key, com.google.gson.JsonNull.INSTANCE);
        return data;
    }
    private static JsonObject restaurants(JsonObject... menus) {
        JsonObject data = new JsonObject(); data.addProperty("ranking", "POPULARITY"); JsonArray places = new JsonArray();
        for (int index = 0; index < menus.length; index++) {
            JsonObject place = new JsonObject(); place.addProperty("placeId", "place-" + index); place.addProperty("name", "검증용 식당 " + index);
            place.addProperty("menuAvailability", "AVAILABLE"); place.addProperty("distanceMeters", index + 10);
            JsonArray list = new JsonArray(); list.add(menus[index]); place.add("recommendedMenus", list); places.add(place);
        }
        data.add("restaurants", places); return data;
    }
    private static JsonObject comparison(String... refs) {
        JsonObject data = new JsonObject(); data.addProperty("status", "COMPARED"); data.addProperty("provider", "OPENAI");
        data.addProperty("inputMenuCount", refs.length); data.addProperty("comparedMenuCount", refs.length); JsonArray selections = new JsonArray();
        for (String ref : refs) { JsonObject choice = new JsonObject(); choice.addProperty("comparisonRef", ref); JsonArray reasons = new JsonArray();
            reasons.add("검증된 공식 정보와 기록을 참고한 이유"); choice.add("reasons", reasons); choice.add("limitations", new JsonArray()); selections.add(choice); }
        data.add("rankings", selections); return data;
    }
    private static JsonObject explanation() {
        JsonObject data = new JsonObject(); data.addProperty("type", "PROTEIN_PLAN_PROGRESS");
        data.addProperty("summary", "입력한 목표와 식사 기록에 비해 단백질을 더할 선택지여서 이 메뉴를 골랐어요.");
        JsonArray tradeoffs = new JsonArray(); tradeoffs.add("기록하지 않은 식사까지 반영한 결과는 아니에요.");
        data.add("tradeoffs", tradeoffs); return data;
    }
    private static final class FixtureCall implements Call<JsonObject> {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        @Override public Response<JsonObject> execute() { throw new AssertionError("No network in UI parser tests"); }
        @Override public void enqueue(Callback<JsonObject> callback) { throw new AssertionError("No network in UI parser tests"); }
        @Override public boolean isExecuted() { return false; }
        @Override public void cancel() { cancelled.set(true); }
        @Override public boolean isCanceled() { return cancelled.get(); }
        @Override public Call<JsonObject> clone() { return new FixtureCall(); }
        @Override public Request request() { return new Request.Builder().url("https://fixture.example.invalid/menu-comparison").build(); }
        @Override public Timeout timeout() { return new Timeout(); }
    }
}
