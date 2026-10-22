package com.daniel.health.morrow;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

/** Detached synthetic v2 responses only: no account, location, provider or stored records. */
public final class RecordMenuPersonalizationDataTest {
    @Test public void namesOnlyPersonalizationKeepsTheServerOrderWithoutNutritionOrTypeGuidance() {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(response());
        assertEquals("PERSONALIZED_MENU_CHOICES", result.ranking);
        assertFalse(result.mealGuidance.ready());
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertEquals("식사와 운동 기록을 함께 참고한 메뉴명 선택", result.mealSummary());
        assertEquals("far", result.places.get(0).placeId); assertEquals("near", result.places.get(1).placeId);
        NearbyRestaurantsActivity.Place selected = result.places.get(0);
        assertEquals("RECORD_MENU_GUIDANCE", selected.recommendationBasis);
        assertEquals("RECORD_MENU_GUIDANCE", selected.recommendationTier);
        assertEquals("MENU_NAME", result.menuPersonalization.rankings.get(0).comparisonBasis);
        assertEquals("메뉴명 참고 · 1순위", result.menuPersonalization.rankings.get(0).personalizationLabel());
        NearbyRestaurantsActivity.Menu menu = selected.menus.get(0);
        assertEquals("UNKNOWN", menu.portionStatus); assertEquals("", menu.portion);
        assertFalse(menu.hasPublishedNutrition()); assertEquals("", menu.nutritionSourceUrl);
        for (double value : new double[]{menu.calories, menu.carbohydrate, menu.protein, menu.fat}) assertTrue(Double.isNaN(value));
        assertEquals(Collections.singletonList("공식 메뉴 설명"), menu.reasons);
    }

    @Test public void publicFactsKeepNamesAndSeparateGeneratedAnnotationsWithoutReproducingSourceContent() {
        JsonObject data = response();
        menu(data).addProperty("useBasis", "PUBLIC_FACTS_ONLY");
        menu(data).addProperty("description", "원본 소개문구는 복제하지 않음");
        menu(data).addProperty("imageUrl", "https://menu.example.invalid/original-photo.jpg");
        menu(data).addProperty("originalTable", "원본 표는 복제하지 않음");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        NearbyRestaurantsActivity.Menu facts = result.places.get(0).menus.get(0);
        assertEquals("PUBLIC_FACTS_ONLY", facts.useBasis); assertTrue(facts.publicFactsOnly());
        assertFalse(facts.developmentPreview); assertTrue(facts.eligibleComparisonRef());
        assertEquals("공식 검증용 식사", facts.name); assertTrue(facts.reasons.isEmpty());
        assertFalse(facts.hasPublishedNutrition()); assertTrue(Double.isNaN(facts.calories));
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertEquals("MENU_NAME", result.menuPersonalization.rankings.get(0).comparisonBasis);
        assertEquals(Collections.singletonList("식사와 운동 기록을 함께 참고한 메뉴명 선택"),
                result.menuPersonalization.rankings.get(0).reasons);
        assertEquals("PERSONALIZED_MENU_CHOICES", result.ranking);
        assertTrue(result.places.get(0).photos.isEmpty());
        NearbyRestaurantsActivity.PlacesResult withdrawn = result.withoutMealGuidance();
        assertSame(facts, withdrawn.places.get(1).menus.get(0));
        assertTrue(withdrawn.places.get(1).menus.get(0).reasons.isEmpty());
        assertTrue(withdrawn.menuPersonalization.rankings.isEmpty());
    }

    @Test public void publicPartialNutritionRemainsPublicFactsWithMissingValuesUnknown() {
        JsonObject data = response(); JsonObject facts = menu(data);
        facts.addProperty("useBasis", "PUBLIC_FACTS_ONLY");
        facts.addProperty("nutritionStatus", "PARTIAL"); facts.addProperty("protein", 20);
        facts.addProperty("fat", 0); facts.addProperty("nutritionSourceUrl", "https://menu.example.invalid/nutrition");
        NearbyRestaurantsActivity.PlacesResult namesOnly = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals("COMPARED", namesOnly.menuPersonalization.status);
        assertEquals(20, namesOnly.places.get(0).menus.get(0).protein, 0);
        assertEquals(0, namesOnly.places.get(0).menus.get(0).fat, 0);
        assertTrue(Double.isNaN(namesOnly.places.get(0).menus.get(0).calories));
        ranking(data).addProperty("comparisonBasis", "NUTRITION"); assertGeneralFallback(data);
        facts.addProperty("portionStatus", "KNOWN"); facts.addProperty("portion", "공개 자료의 1인분");
        assertEquals("COMPARED", NearbyRestaurantsActivity.PlacesResult.parse(data).menuPersonalization.status);
    }

    @Test public void reviewedBrandStandardNamesRemainEligibleWithoutClaimingBranchSalesOrNutrition() {
        JsonObject data = response(); JsonObject raw = menu(data);
        raw.addProperty("useBasis", "PUBLIC_FACTS_ONLY"); raw.addProperty("menuScope", "BRAND_STANDARD");
        raw.addProperty("brandId", "fixture-brand-kr");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        NearbyRestaurantsActivity.Menu standard = result.places.get(0).menus.get(0);
        assertEquals("BRAND_STANDARD", standard.menuScope); assertEquals("fixture-brand-kr", standard.brandId);
        assertTrue(standard.brandStandard()); assertTrue(standard.eligibleComparisonRef());
        assertTrue(result.places.get(0).hasBrandStandardMenus()); assertTrue(standard.reasons.isEmpty());
        assertFalse(standard.hasPublishedNutrition()); assertTrue(Double.isNaN(standard.calories));
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertEquals("MENU_NAME", result.menuPersonalization.rankings.get(0).comparisonBasis);
        assertEquals("COMPARED", NearbyRestaurantsActivity.MenuComparisonResult.parse(
                data.getAsJsonObject("menuPersonalization"), Collections.singletonList(standard.comparisonRef)).status);
        ranking(data).addProperty("comparisonBasis", "NUTRITION"); assertGeneralFallback(data);
    }

    @Test public void omittedScopeAndExplicitReviewedBranchKeepLegacyCompatibility() {
        NearbyRestaurantsActivity.Menu legacy = NearbyRestaurantsActivity.Menu.parse(menu(response()));
        assertEquals("BRANCH_REVIEWED", legacy.menuScope); assertEquals("", legacy.brandId);
        assertFalse(legacy.brandStandard()); assertTrue(legacy.eligibleComparisonRef());
        JsonObject data = response(); JsonObject raw = menu(data);
        raw.addProperty("menuScope", "BRANCH_REVIEWED"); raw.add("brandId", JsonNull.INSTANCE);
        NearbyRestaurantsActivity.PlacesResult branch = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals("COMPARED", branch.menuPersonalization.status);
        assertFalse(branch.places.get(0).hasBrandStandardMenus());
        assertEquals("BRANCH_REVIEWED", branch.places.get(0).menus.get(0).menuScope);
    }

    @Test public void unknownMalformedOrUnidentifiedBrandScopeCannotBecomeAReviewedMenu() {
        for (String scope : new String[]{"OTHER", "brand_standard", " BRAND_STANDARD ", "", "null", "7", "{}", "[]"}) {
            JsonObject data = response(); JsonObject raw = menu(data); raw.addProperty("brandId", "fixture-brand-kr");
            if (scope.equals("OTHER") || scope.equals("brand_standard") || scope.equals(" BRAND_STANDARD ") || scope.isEmpty())
                raw.addProperty("menuScope", scope);
            else raw.add("menuScope", JsonParser.parseString(scope));
            assertNull(NearbyRestaurantsActivity.Menu.parse(raw)); assertGeneralFallback(data);
        }
        for (String brand : new String[]{"", "bad brand", " fixture-brand-kr ", "null", "7", "{}", "[]"}) {
            JsonObject data = response(); JsonObject raw = menu(data); raw.addProperty("menuScope", "BRAND_STANDARD");
            if (brand.equals("null") || brand.equals("7") || brand.equals("{}") || brand.equals("[]")) raw.add("brandId", JsonParser.parseString(brand));
            else raw.addProperty("brandId", brand);
            assertNull(NearbyRestaurantsActivity.Menu.parse(raw)); assertGeneralFallback(data);
        }
        JsonObject missing = response(); menu(missing).addProperty("menuScope", "BRAND_STANDARD");
        assertNull(NearbyRestaurantsActivity.Menu.parse(menu(missing))); assertGeneralFallback(missing);
    }

    @Test public void brandIdentifiersMatchTheExistingServerContractIncludingItsLengthBoundary() {
        for (String brand : new String[]{"UPPERCASE", "fixture_brand", "Brand.1", "B".repeat(80)}) {
            JsonObject data = response(); JsonObject raw = menu(data);
            raw.addProperty("menuScope", "BRAND_STANDARD"); raw.addProperty("brandId", brand);
            NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(raw);
            assertNotNull("A valid server catalogue identifier must remain supported", parsed);
            assertEquals(brand, parsed.brandId); assertTrue(parsed.brandStandard());
            assertTrue(parsed.eligibleComparisonRef());
            assertEquals("COMPARED", NearbyRestaurantsActivity.PlacesResult.parse(data).menuPersonalization.status);
        }
        JsonObject tooLong = response(); JsonObject raw = menu(tooLong);
        raw.addProperty("menuScope", "BRAND_STANDARD"); raw.addProperty("brandId", "B".repeat(81));
        assertNull(NearbyRestaurantsActivity.Menu.parse(raw)); assertGeneralFallback(tooLong);
        raw.addProperty("menuScope", "BRANCH_REVIEWED");
        assertNull(NearbyRestaurantsActivity.Menu.parse(raw)); assertGeneralFallback(tooLong);
    }

    @Test public void brandScopeSurvivesResponseRoundTripAndWithdrawalWithoutPromotingPreviewOrExpiredFacts() {
        JsonObject data = response(); JsonObject raw = menu(data);
        raw.addProperty("useBasis", "PUBLIC_FACTS_ONLY"); raw.addProperty("menuScope", "BRAND_STANDARD");
        raw.addProperty("brandId", "fixture-brand-kr");
        NearbyRestaurantsActivity.PlacesResult restored = NearbyRestaurantsActivity.PlacesResult.parse(
                JsonParser.parseString(data.toString()).getAsJsonObject());
        NearbyRestaurantsActivity.Menu standard = restored.places.get(0).menus.get(0);
        assertEquals("fixture-brand-kr", standard.brandId); assertTrue(standard.brandStandard());
        NearbyRestaurantsActivity.PlacesResult withdrawn = restored.withoutMealGuidance();
        assertSame(standard, withdrawn.places.get(1).menus.get(0));
        assertTrue(withdrawn.places.get(1).hasBrandStandardMenus());
        assertTrue(withdrawn.menuPersonalization.rankings.isEmpty());
        assertEquals("BRAND_STANDARD", withdrawn.places.get(1).menus.get(0).menuScope);
        raw.addProperty("developmentPreview", true); assertGeneralFallback(data);
        raw.addProperty("developmentPreview", false); raw.addProperty("expiresAt", LocalDate.now().minusDays(1).toString());
        assertNull(NearbyRestaurantsActivity.Menu.parse(raw)); assertGeneralFallback(data);
    }

    @Test public void explicitUnknownOrMalformedUseBasisDoesNotGrantComparisonButKeepsExploration() {
        for (String invalid : new String[]{"OTHER", "public_facts_only", " PUBLIC_FACTS_ONLY ", "", "null", "7", "{}", "[]"}) {
            JsonObject data = response();
            if (invalid.equals("OTHER") || invalid.equals("public_facts_only") || invalid.equals(" PUBLIC_FACTS_ONLY ") || invalid.isEmpty())
                menu(data).addProperty("useBasis", invalid);
            else menu(data).add("useBasis", JsonParser.parseString(invalid));
            NearbyRestaurantsActivity.Menu facts = NearbyRestaurantsActivity.Menu.parse(menu(data));
            assertNotNull(facts); assertEquals("", facts.comparisonRef); assertFalse(facts.eligibleComparisonRef());
            assertGeneralFallback(data);
        }
    }

    @Test public void approvedAndLegacyScopesRetainCompatibilityWhilePreviewCannotAcquireEligibility() {
        NearbyRestaurantsActivity.Menu legacy = NearbyRestaurantsActivity.Menu.parse(menu(response()));
        assertEquals("", legacy.useBasis); assertFalse(legacy.publicFactsOnly());
        assertTrue(legacy.eligibleComparisonRef()); assertEquals(Collections.singletonList("공식 메뉴 설명"), legacy.reasons);
        JsonObject approved = response(); menu(approved).addProperty("useBasis", "APPROVED_SOURCE");
        assertEquals("COMPARED", NearbyRestaurantsActivity.PlacesResult.parse(approved).menuPersonalization.status);
        assertFalse(NearbyRestaurantsActivity.Menu.parse(menu(approved)).publicFactsOnly());
        JsonObject preview = response(); menu(preview).addProperty("useBasis", "DEVELOPMENT_PREVIEW");
        menu(preview).addProperty("developmentPreview", false);
        assertTrue(NearbyRestaurantsActivity.Menu.parse(menu(preview)).developmentPreview); assertGeneralFallback(preview);
        JsonObject factsPreview = response(); menu(factsPreview).addProperty("useBasis", "PUBLIC_FACTS_ONLY");
        menu(factsPreview).addProperty("developmentPreview", true); assertGeneralFallback(factsPreview);
    }

    @Test public void googleRestaurantPhotosStaySeparateFromExcludedMenuPhotosAndSurviveWithdrawal() {
        JsonObject data = response(); menu(data).addProperty("useBasis", "PUBLIC_FACTS_ONLY");
        menu(data).addProperty("menuScope", "BRAND_STANDARD"); menu(data).addProperty("brandId", "fixture-brand-kr");
        JsonArray sourcePhotos = new JsonArray();
        sourcePhotos.add(JsonParser.parseString("{\"imageUrl\":\"https://menu.example.invalid/menu-original.jpg\"}"));
        menu(data).add("photos", sourcePhotos);
        JsonObject google = JsonParser.parseString("{\"photoName\":\"places/far/photos/fixture-photo\","
                + "\"googleMapsUri\":\"https://maps.google.com/maps/place/fixture\",\"authorAttributions\":[]}").getAsJsonObject();
        JsonArray googlePhotos = new JsonArray(); googlePhotos.add(google);
        data.getAsJsonArray("restaurants").get(0).getAsJsonObject().add("photos", googlePhotos);
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals(1, result.places.get(0).photos.size());
        assertEquals("places/far/photos/fixture-photo", result.places.get(0).photos.get(0).photoName);
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertTrue(result.places.get(0).menus.get(0).brandStandard());
        NearbyRestaurantsActivity.PlacesResult withdrawn = result.withoutMealGuidance();
        assertSame(result.places.get(0).photos.get(0), withdrawn.places.get(1).photos.get(0));
        assertEquals(1, withdrawn.places.get(1).photos.size());
    }

    @Test public void broaderAutomaticCandidateCountsDoNotRelaxTheManualParserOrDisplayedRefChecks() {
        JsonObject data = response();
        JsonObject comparison = data.getAsJsonObject("menuPersonalization");
        comparison.addProperty("inputMenuCount", 60); comparison.addProperty("comparedMenuCount", 42);
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertEquals(60, result.menuPersonalization.inputMenuCount); assertEquals(42, result.menuPersonalization.comparedMenuCount);
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison, Collections.singletonList(ref(1))).status);
        comparison.addProperty("inputMenuCount", 61);
        assertGeneralFallback(data);
        comparison.addProperty("inputMenuCount", 60); comparison.addProperty("comparedMenuCount", 61);
        assertGeneralFallback(data);
        comparison.addProperty("comparedMenuCount", 42);
        comparison.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("comparisonRef", ref(2));
        assertGeneralFallback(data);
    }

    @Test public void previewExpiredUnlinkedAndInvalidSourceMenusCannotSupportAutomaticRecommendation() {
        JsonObject preview = response(); menu(preview).addProperty("developmentPreview", true); assertGeneralFallback(preview);
        JsonObject expired = response(); menu(expired).addProperty("expiresAt", LocalDate.now().minusDays(1).toString()); assertGeneralFallback(expired);
        JsonObject unlinked = response(); menu(unlinked).remove("comparisonRef"); assertGeneralFallback(unlinked);
        JsonObject invalidSource = response(); menu(invalidSource).addProperty("sourceUrl", "javascript:alert(1)"); assertGeneralFallback(invalidSource);
        JsonObject future = response(); menu(future).addProperty("checkedAt", LocalDate.now().plusDays(1).toString()); assertGeneralFallback(future);
    }

    @Test public void aNutritionClaimForNamesOnlyFactsAndAMissingBasisFailClosed() {
        JsonObject claimedNutrition = response();
        ranking(claimedNutrition).addProperty("comparisonBasis", "NUTRITION"); assertGeneralFallback(claimedNutrition);
        JsonObject missingBasis = response(); ranking(missingBasis).remove("comparisonBasis"); assertGeneralFallback(missingBasis);
        JsonObject published = response();
        menu(published).addProperty("nutritionStatus", "PARTIAL"); menu(published).addProperty("protein", 20);
        menu(published).addProperty("nutritionSourceUrl", "https://menu.example.invalid/nutrition");
        assertEquals("COMPARED", NearbyRestaurantsActivity.PlacesResult.parse(published).menuPersonalization.status);
        ranking(published).addProperty("comparisonBasis", "NUTRITION");
        assertGeneralFallback(published);
        menu(published).addProperty("portionStatus", "KNOWN"); menu(published).addProperty("portion", "공식 1인분");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(published);
        assertEquals("COMPARED", result.menuPersonalization.status);
        assertEquals(20, result.places.get(0).menus.get(0).protein, 0);
        assertTrue(Double.isNaN(result.places.get(0).menus.get(0).calories));
    }

    @Test public void withdrawalRemovesAutomaticReasonsAndAnnotationsButKeepsOfficialNamesAndFacts() {
        NearbyRestaurantsActivity.PlacesResult before = NearbyRestaurantsActivity.PlacesResult.parse(response());
        NearbyRestaurantsActivity.PlacesResult after = before.withoutMealGuidance();
        assertEquals(2, after.places.size()); assertEquals("near", after.places.get(0).placeId);
        assertEquals("far", after.places.get(1).placeId);
        assertEquals("DISTANCE", after.ranking); assertTrue(after.menuPersonalization.rankings.isEmpty());
        NearbyRestaurantsActivity.Place ordinary = after.places.get(1);
        assertEquals("VERIFIED_MENU", ordinary.recommendationBasis);
        assertEquals("VERIFIED_MENU_AVAILABLE", ordinary.recommendationTier);
        assertTrue(ordinary.recommendationReasons.isEmpty()); assertTrue(ordinary.orderingTips.isEmpty());
        assertSame(before.places.get(0).menus.get(0), ordinary.menus.get(0));
        assertEquals("공식 검증용 식사", ordinary.menus.get(0).name);
        assertEquals(Collections.singletonList("공식 메뉴 설명"), ordinary.menus.get(0).reasons);
        assertFalse(ordinary.menus.get(0).hasPublishedNutrition());
        assertEquals("COMPARED", before.menuPersonalization.status);
        try { before.menuPersonalization.rankings.clear(); fail("Automatic annotations must be immutable"); }
        catch (UnsupportedOperationException expected) { }
    }

    @Test public void unknownProvidersDuplicateSelectionsAndMalformedReasonsNeverHideRestaurantExploration() {
        JsonObject provider = response(); provider.getAsJsonObject("menuPersonalization").addProperty("provider", "OTHER"); assertGeneralFallback(provider);
        JsonObject duplicate = response();
        duplicate.getAsJsonObject("menuPersonalization").getAsJsonArray("rankings").add(ranking(duplicate).deepCopy()); assertGeneralFallback(duplicate);
        JsonObject noReason = response(); ranking(noReason).remove("reasons"); assertGeneralFallback(noReason);
        for (String status : new String[]{"UNAVAILABLE", "REVIEW_REQUIRED", "NO_ELIGIBLE_MENUS"}) {
            JsonObject unavailable = response(); unavailable.getAsJsonObject("menuPersonalization").addProperty("status", status); assertGeneralFallback(unavailable);
        }
    }

    @Test public void legacyResponsesDoNotAcquireAutomaticPersonalizationAndPublishedZeroRemainsAnActualFact() {
        JsonObject legacy = response(); legacy.remove("menuPersonalization"); legacy.addProperty("ranking", "POPULARITY");
        legacy.getAsJsonArray("restaurants").get(0).getAsJsonObject().addProperty("recommendationBasis", "VERIFIED_MENU");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(legacy);
        assertEquals("POPULARITY", result.ranking); assertEquals("far", result.places.get(0).placeId);
        assertTrue(result.menuPersonalization.rankings.isEmpty());
        JsonObject zero = response(); menu(zero).addProperty("nutritionStatus", "PARTIAL"); menu(zero).addProperty("fat", 0);
        NearbyRestaurantsActivity.Menu source = NearbyRestaurantsActivity.Menu.parse(menu(zero));
        assertTrue(source.hasPublishedNutrition()); assertEquals(0, source.fat, 0); assertTrue(Double.isNaN(source.calories));
    }
    @Test public void missingMenuCoveragePreservesExplicitAutomaticOutcomesButCannotValidateComparedSelections() {
        for (String status : new String[]{"DISABLED", "NOT_CONSENTED", "NO_ELIGIBLE_MENUS", "REVIEW_REQUIRED", "UNAVAILABLE"}) {
            JsonObject data = response();
            data.getAsJsonArray("restaurants").get(0).getAsJsonObject().remove("recommendedMenus");
            data.getAsJsonObject("menuPersonalization").addProperty("status", status);
            NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
            assertEquals(status, result.menuPersonalization.status);
            assertTrue(result.menuPersonalization.rankings.isEmpty()); assertEquals(2, result.places.size());
            assertEquals("DISTANCE", result.ranking);
            for (NearbyRestaurantsActivity.Place place : result.places) {
                assertTrue(place.menus.isEmpty()); assertTrue(place.recommendationReasons.isEmpty());
                assertEquals("GENERAL_DISCOVERY", place.recommendationBasis);
            }
        }
        JsonObject missing = response(); missing.getAsJsonArray("restaurants").get(0).getAsJsonObject().remove("recommendedMenus");
        assertGeneralFallback(missing);
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.PlacesResult.parse(missing).menuPersonalization.status);
    }

    @Test public void noUsefulAutomaticSelectionPreservesMenusButRemovesPersonalizedClaimsAndOrder() {
        JsonObject data = response(); JsonObject comparison = data.getAsJsonObject("menuPersonalization");
        comparison.addProperty("status", "NO_USEFUL_SELECTION"); comparison.addProperty("comparedMenuCount", 0);
        comparison.add("rankings", new JsonArray());
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals("NO_USEFUL_SELECTION", result.menuPersonalization.status);
        assertEquals(1, result.menuPersonalization.inputMenuCount); assertEquals(0, result.menuPersonalization.comparedMenuCount);
        assertTrue(result.menuPersonalization.rankings.isEmpty()); assertEquals("DISTANCE", result.ranking);
        assertEquals("near", result.places.get(0).placeId); assertEquals(1, result.places.get(1).menus.size());
        assertEquals("VERIFIED_MENU", result.places.get(1).recommendationBasis);
        assertTrue(result.places.get(1).recommendationReasons.isEmpty());
        assertEquals("공식 검증용 식사", result.places.get(1).menus.get(0).name);
    }

    @Test public void automaticNoUsefulSelectionCanDescribeABroaderPoolWithoutDisplayedRefs() {
        JsonObject data = response(); data.getAsJsonArray("restaurants").get(0).getAsJsonObject().remove("recommendedMenus");
        JsonObject comparison = data.getAsJsonObject("menuPersonalization");
        comparison.addProperty("status", "NO_USEFUL_SELECTION"); comparison.addProperty("inputMenuCount", 60);
        comparison.addProperty("comparedMenuCount", 0); comparison.add("rankings", new JsonArray());
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals("NO_USEFUL_SELECTION", result.menuPersonalization.status); assertEquals(60, result.menuPersonalization.inputMenuCount);
        assertEquals(2, result.places.size()); assertTrue(result.menuPersonalization.rankings.isEmpty());
        assertEquals("UNAVAILABLE", NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison, Collections.singletonList(ref(1))).status);
    }

    private static void assertGeneralFallback(JsonObject data) {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data);
        assertEquals(2, result.places.size()); assertTrue(result.menuPersonalization.rankings.isEmpty());
        assertEquals("DISTANCE", result.ranking); assertEquals("near", result.places.get(0).placeId);
        for (NearbyRestaurantsActivity.Place place : result.places) {
            assertNotEquals("RECORD_MENU_GUIDANCE", place.recommendationBasis);
            assertNotEquals("RECORD_MENU_GUIDANCE", place.recommendationTier);
            assertTrue(place.recommendationReasons.isEmpty());
        }
    }
    private static JsonObject menu(JsonObject data) {
        return data.getAsJsonArray("restaurants").get(0).getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
    }
    private static JsonObject ranking(JsonObject data) {
        return data.getAsJsonObject("menuPersonalization").getAsJsonArray("rankings").get(0).getAsJsonObject();
    }
    private static String ref(int value) { return String.format(java.util.Locale.ROOT, "%064x", value); }
    private static JsonObject response() {
        JsonObject response = JsonParser.parseString("{\"ranking\":\"PERSONALIZED_MENU_CHOICES\",\"mealGuidance\":{\"status\":\"UNAVAILABLE\"},"
                + "\"restaurants\":[{\"name\":\"공식 메뉴 연결 검증 식당\",\"placeId\":\"far\",\"distanceMeters\":900,\"menuAvailability\":\"AVAILABLE\","
                + "\"recommendationBasis\":\"RECORD_MENU_GUIDANCE\",\"recommendationTier\":\"RECORD_MENU_GUIDANCE\","
                + "\"recommendationReasons\":[\"오늘 기록과 공식 메뉴를 비교한 검증용 근거\"],\"orderingTips\":[\"주문 전에 실제 분량을 확인해 보세요.\"]},"
                + "{\"name\":\"일반 검증 식당\",\"placeId\":\"near\",\"distanceMeters\":30,\"recommendationBasis\":\"GENERAL_DISCOVERY\"}],"
                + "\"menuPersonalization\":{\"status\":\"COMPARED\",\"provider\":\"OPENAI\",\"inputMenuCount\":1,\"comparedMenuCount\":1,"
                + "\"rankings\":[{\"comparisonBasis\":\"MENU_NAME\",\"reasons\":[\"식사와 운동 기록을 함께 참고한 메뉴명 선택\"],"
                + "\"limitations\":[\"분량과 영양정보는 공개되지 않았어요.\"]}]}}").getAsJsonObject();
        JsonObject menu = new JsonObject(); menu.addProperty("menuId", "fixture-menu"); menu.addProperty("name", "공식 검증용 식사");
        menu.addProperty("comparisonRef", ref(1)); menu.addProperty("sourceUrl", "https://menu.example.invalid/menu");
        menu.addProperty("portionStatus", "UNKNOWN"); menu.add("portion", JsonNull.INSTANCE);
        menu.addProperty("nutritionStatus", "UNAVAILABLE"); menu.add("nutritionSourceUrl", JsonNull.INSTANCE);
        menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(7).toString());
        JsonArray reasons = new JsonArray(); reasons.add("공식 메뉴 설명"); menu.add("reasons", reasons);
        JsonArray menus = new JsonArray(); menus.add(menu);
        response.getAsJsonArray("restaurants").get(0).getAsJsonObject().add("recommendedMenus", menus);
        ranking(response).addProperty("comparisonRef", ref(1)); return response;
    }
}
