package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiningRecommendationRankerTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);
    private final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    private final DiningRecommendationRanker ranker = new DiningRecommendationRanker(catalog);

    @Test void emptyCatalogKeepsDistanceRankingAndNeverInventsMenusFromRestaurantNamesOrTypes() {
        var result = ranker.rank(places(), context(1800, "NONE", false));
        assertThat(result.ranking()).isEqualTo("DISTANCE");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
        assertThat(result.restaurants()).allSatisfy(place -> {
            assertThat(place.menuAvailability()).isEqualTo("UNAVAILABLE"); assertThat(place.recommendedMenus()).isEmpty();
        });
        assertThat(result.restaurants().get(0).typeHints()).anyMatch(hint -> hint.contains("건강식 인증"));
    }

    @Test void changingSavedGoalChangesActualMenuRankingWithoutFavoringLowestCalories() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "small", 600, "60", "45", "20")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "large", 900, "90", "67.5", "30")));
        assertThat(ranker.rank(places(), context(1800, "NONE", false)).restaurants().get(0).placeId()).isEqualTo("near");
        var higher = ranker.rank(places(), context(2700, "NONE", false));
        assertThat(higher.ranking()).isEqualTo("PERSONALIZED_MENU_REFERENCE");
        assertThat(higher.restaurants().get(0).placeId()).isEqualTo("far");
    }

    @Test void changedTodayRecordCompositionChangesRankingForEqualCalorieVerifiedMenus() {
        twoCompositions();
        var lowProtein = ranker.rank(places(), context(1800, "TODAY_RECORDS", false));
        var highProtein = ranker.rank(places(), context(1800, "TODAY_RECORDS", true));
        assertThat(lowProtein.restaurants().get(0).placeId()).isEqualTo("far");
        assertThat(highProtein.restaurants().get(0).placeId()).isEqualTo("near");
        assertThat(lowProtein.restaurants().get(0).recommendedMenus().get(0).reasons()).anyMatch(reason -> reason.contains("오늘 입력한 기록"));
    }

    @Test void threeRecordedDayAverageCanChangeRankingWithoutPretendingUnrecordedDaysAreZero() {
        twoCompositions();
        assertThat(ranker.rank(places(), context(1800, "RECENT_RECORDED_DAYS", false)).restaurants().get(0).placeId()).isEqualTo("far");
        var high = ranker.rank(places(), context(1800, "RECENT_RECORDED_DAYS", true));
        assertThat(high.restaurants().get(0).placeId()).isEqualTo("near");
        assertThat(high.restaurants().get(0).recommendedMenus().get(0).reasons()).anyMatch(reason -> reason.contains("기록한 날의 평균"));
    }

    @Test void fewerThanThreeRecentRecordDaysDoNotActivateCompositionEvenIfCallerMislabelsBasis() {
        twoCompositions();
        Personalization original = context(1800, "RECENT_RECORDED_DAYS", false);
        Recent sparse = new Recent(TODAY.minusDays(6), TODAY, 7, 2, decimal("600"), decimal("90"), decimal("15"), decimal("20"), 0, 0);
        var sparseContext = new Personalization(original.status(), TODAY, 1800, null, null, null, original.today(), sparse, "RECENT_RECORDED_DAYS", List.of(), List.of());
        assertThat(ranker.rank(places(), sparseContext).restaurants().get(0).placeId()).isEqualTo("near");
    }

    @Test void verifiedMenuWithNoNutritionStaysAvailableButNumbersStayNullAndRankingStaysDistance() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "unknown", null, null, null, null)));
        var result = ranker.rank(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.ranking()).isEqualTo("DISTANCE");
        var place = result.restaurants().get(0);
        assertThat(place.menuAvailability()).isEqualTo("AVAILABLE");
        assertThat(place.recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.nutritionStatus()).isEqualTo("UNAVAILABLE"); assertThat(menu.calories()).isNull();
            assertThat(menu.carbohydrate()).isNull(); assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
    }

    @Test void partialNutritionDoesNotGetMissingDataRankingBonus() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "partial", 600, null, "40", null)));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "complete", 600, "60", "45", "20")));
        var result = ranker.rank(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("far");
        var partial = result.restaurants().get(1).recommendedMenus().get(0);
        assertThat(partial.nutritionStatus()).isEqualTo("PARTIAL"); assertThat(partial.carbohydrate()).isNull();
        assertThat(partial.reasons()).anyMatch(reason -> reason.contains("비교는 하지 않았어요"));
    }

    @Test void noUsableGoalDoesNotRankMenusAsPersonalized() {
        twoCompositions();
        var ready = context(1800, "TODAY_RECORDS", false);
        var review = new Personalization("GOAL_REVIEW_REQUIRED", TODAY, 300, null, null, null, ready.today(), ready.recent(), ready.proteinComparisonBasis(), List.of(), List.of());
        assertThat(ranker.rank(places(), review).ranking()).isEqualTo("DISTANCE");
    }

    @Test void policyAndTiersSeparateMenuComparisonFromUnverifiedDiscovery() {
        when(catalog.find("far")).thenReturn(List.of(menu("far", "known", 600, "60", "45", "20")));
        var result = ranker.rank(places(), context(1800, "NONE", false));
        assertThat(result.policy().version()).isEqualTo("2.0");
        assertThat(result.policy().verifiedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.policy().comparedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.policy().criteria()).anyMatch(reason -> reason.contains("건강 적합성"));
        assertThat(result.restaurants().get(0).recommendationTier()).isEqualTo("VERIFIED_MENU_MATCH");
        assertThat(result.restaurants().get(1).recommendationTier()).isEqualTo("DISCOVERY_ONLY");
        assertThat(result.restaurants().get(1).recommendationReasons()).anyMatch(reason -> reason.contains("음식·영양 추천이 아닌 식당 탐색"));
    }

    @Test void verifiedMenuWithoutNutritionIsAvailableNotMatchAndDoesNotGetHealthPriority() {
        when(catalog.find("far")).thenReturn(List.of(menu("far", "unknown", null, null, null, null)));
        var result = ranker.rank(places(), context(1800, "NONE", false));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
        assertThat(result.restaurants().get(1).recommendationTier()).isEqualTo("VERIFIED_MENU_AVAILABLE");
        assertThat(result.restaurants().get(1).recommendationReasons()).anyMatch(reason -> reason.contains("열량 또는 제공량 기준이 없어"));
        assertThat(result.policy().comparedMenuRestaurantCount()).isZero();
    }

    @Test void confidenceAdjustmentPreventsSingleFiveStarReviewBeatingSubstantialReviewEvidence() {
        var result = ranker.rank(ratedPlaces(rated("one", 100, 5.0, 1), rated("many", 150, 4.7, 500)), context(1800, "NONE", false));
        assertThat(result.ranking()).isEqualTo("DISCOVERY_BALANCED");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("many", "one");
        assertThat(result.restaurants().get(0).rating()).isEqualTo(4.7);
        assertThat(result.restaurants().get(0).userRatingCount()).isEqualTo(500);
        assertThat(result.restaurants().get(0).recommendationReasons().get(0)).contains("직선거리 150m", "Google 평점 4.7/5", "500개 평가");
        assertThat(result.restaurants().get(0).recommendationReasons().get(1)).contains("오늘 음식 기록이 없어", "1800 kcal");
        assertThat(result.restaurants().get(0).recommendationReasons()).anyMatch(reason -> reason.contains("500개 평가"));
        assertThat(result.restaurants()).allSatisfy(place -> {
            assertThat(place.recommendedMenus()).isEmpty();
            assertThat(place.recommendationTier()).isEqualTo("DISCOVERY_ONLY");
        });
    }

    @Test void ratingCannotMoveMuchFartherRestaurantAheadOfPracticalDistanceBand() {
        var result = ranker.rank(ratedPlaces(rated("near", 100, 4.0, 100), rated("far", 1000, 5.0, 1000)), context(1800, "NONE", false));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
    }

    @Test void discoveryWithoutRatingLeadsWithPracticalDistanceThenPersonalRecordNotDisclaimer() {
        var original = context(1800, "NONE", false);
        var recorded = new Today(true, 2, 900L, decimal("100"), decimal("40"), decimal("20"), false, null);
        var place = ranker.rank(places(), copyContext(original, "READY", 1800, recorded, "TODAY_RECORDS")).restaurants().get(0);
        assertThat(place.recommendationReasons().get(0)).contains("직선거리 100m", "가까운 거리").doesNotContain("미확인", "섭취");
        assertThat(place.recommendationReasons().get(1)).contains("오늘 기록 900 kcal", "단백질 40 g", "1800 kcal", "적합도를 판단하지");
        assertThat(place.recommendationReasons().get(2)).contains("음식·영양 추천이 아닌 식당 탐색");
    }

    @Test void ratingWithoutReviewCountAndMalformedRatingCannotActivateRatingOrdering() {
        var result = ranker.rank(ratedPlaces(rated("far", 200, 5.0, null), rated("near", 100, Double.NaN, 200)), context(1800, "NONE", false));
        assertThat(result.ranking()).isEqualTo("DISTANCE");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
        assertThat(result.restaurants().get(0).rating()).isNull();
        assertThat(result.restaurants().get(1).recommendationReasons()).anyMatch(reason -> reason.contains("평가 수가 확인되지 않아"));
    }

    @Test void menuComparisonTakesPriorityOverRestaurantPopularity() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "fit", 600, "60", "45", "20")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "not-fit", 1200, "120", "90", "40")));
        var result = ranker.rank(ratedPlaces(rated("near", 100, 3.0, 50), rated("far", 150, 5.0, 1000)), context(1800, "NONE", false));
        assertThat(result.ranking()).isEqualTo("PERSONALIZED_MENU_REFERENCE");
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("near");
    }

    @Test void unknownRatingIsNeverReplacedWithPriorRatingInResponse() {
        var result = ranker.rank(ratedPlaces(rated("near", 100, null, null), rated("far", 150, 4.4, 100)), context(1800, "NONE", false));
        assertThat(result.restaurants()).filteredOn(place -> place.placeId().equals("near")).singleElement().satisfies(place -> {
            assertThat(place.rating()).isNull(); assertThat(place.userRatingCount()).isNull();
            assertThat(place.recommendationReasons()).noneMatch(reason -> reason.contains("Google 평점"));
        });
    }

    @Test void noFoodRecordRemainsUnknownInsteadOfZeroEvenWhenBasisIsMislabelled() {
        twoCompositions();
        var original = context(1800, "TODAY_RECORDS", false);
        var absent = new Today(false, 0, null, decimal("90"), decimal("15"), decimal("20"), false, null);
        var context = copyContext(original, "READY", 1800, absent, "TODAY_RECORDS");
        var result = ranker.rank(places(), context);
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("near");
        assertThat(result.restaurants().get(0).recommendedMenus().get(0).reasons()).noneMatch(reason -> reason.contains("오늘 입력한 기록"));
        assertThat(result.restaurants().get(0).recommendationReasons()).anyMatch(reason -> reason.contains("섭취량을 0으로 계산하지"));
        assertThat(result.personalization().today().calories()).isNull();
    }

    @Test void recordAboveDailyGoalDoesNotFavorSkippingOrSmallestCalorieMenu() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "normal", 600, "60", "45", "20")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "small", 100, "10", "7.5", "3.333")));
        var original = context(1800, "NONE", false);
        var above = new Today(true, 4, 2400L, null, null, null, true, 500L);
        var result = ranker.rank(places(), copyContext(original, "READY", 1800, above, "NONE"));
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("near");
        assertThat(result.restaurants().get(0).recommendationReasons()).anyMatch(reason -> reason.contains("2400 kcal"));
        assertThat(result.restaurants().get(0).recommendationReasons()).anyMatch(reason -> reason.contains("끼니 생략이나 운동 열량 상쇄 기준으로 사용하지"));
        assertThat(result.personalization().dailyCalorieGoal()).isEqualTo(1800);
    }

    @Test void recordedFoodWithUnknownNutritionIsNotReportedAsAbsentFood() {
        var original = context(1800, "NONE", false);
        var unknown = new Today(true, 1, null, null, null, null, false, null);
        var result = ranker.rank(places(), copyContext(original, "READY", 1800, unknown, "NONE"));
        assertThat(result.restaurants().get(0).recommendationReasons()).anyMatch(reason -> reason.contains("음식 기록은 있지만 열량 정보가 확인되지"));
        assertThat(result.restaurants().get(0).recommendationReasons()).noneMatch(reason -> reason.contains("오늘 음식 기록이 없어"));
        assertThat(result.personalization().today().foodRecorded()).isTrue();
        assertThat(result.personalization().today().calories()).isNull();
    }

    @Test void carbohydrateAndFatCompositionAlsoAffectComparisonNotOnlyProtein() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "carb", 600, "90", "30", "13.333")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "fat", 600, "60", "30", "26.667")));
        var original = context(1800, "NONE", false);
        var highCarb = new Today(true, 1, 600L, decimal("90"), decimal("30"), decimal("13.333"), false, null);
        var highFat = new Today(true, 1, 600L, decimal("60"), decimal("30"), decimal("26.667"), false, null);
        assertThat(ranker.rank(places(), copyContext(original, "READY", 1800, highCarb, "TODAY_RECORDS")).restaurants().get(0).placeId()).isEqualTo("far");
        assertThat(ranker.rank(places(), copyContext(original, "READY", 1800, highFat, "TODAY_RECORDS")).restaurants().get(0).placeId()).isEqualTo("near");
    }

    @Test void unsafeGoalCannotBecomePersonalizedEvenWithMislabelledReadyStatus() {
        twoCompositions();
        for (int goal : List.of(300, 6000)) {
            var result = ranker.rank(places(), copyContext(context(1800, "TODAY_RECORDS", false), "READY", goal,
                    context(1800, "TODAY_RECORDS", false).today(), "TODAY_RECORDS"));
            assertThat(result.ranking()).isEqualTo("DISTANCE");
            assertThat(result.policy().comparedMenuRestaurantCount()).isZero();
            assertThat(result.restaurants()).allSatisfy(place -> assertThat(place.recommendationTier()).isEqualTo("VERIFIED_MENU_AVAILABLE"));
        }
    }

    @Test void photosAndAuthorAttributionPassThroughWithoutAnyNutritionInference() {
        var photo = new NearbyRestaurantsResponse.Photo("places/fixture/photos/fixture", List.of(
                new NearbyRestaurantsResponse.PhotoAuthor("Synthetic author", "https://maps.google.com/")), "https://maps.google.com/");
        var place = new NearbyRestaurantsResponse.Restaurant("near", "Synthetic photo place", "fixture", 37, 127, 100,
                "https://maps.google.com/", List.of(), List.of("salad_shop"), 4.8, 100, List.of(photo));
        var result = ranker.rank(ratedPlaces(place), context(1800, "NONE", false));
        assertThat(result.restaurants().get(0).photos()).containsExactly(photo);
        assertThat(result.restaurants().get(0).recommendedMenus()).isEmpty();
        assertThat(result.restaurants().get(0).recommendationTier()).isEqualTo("DISCOVERY_ONLY");
    }

    @Test void unknownPortionDoesNotBecomePersonalizedEvenWithOfficialCalorieAndProteinFacts() {
        when(catalog.find("far")).thenReturn(List.of(new Entry("far", "unknown-portion", "Synthetic dish", null,
                "https://menus.example.com/menu", TODAY, TODAY.plusDays(7), decimal("600.5"), null, decimal("35"), null,
                "UNKNOWN", "https://menus.example.com/nutrition")));
        var result = ranker.rank(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.ranking()).isEqualTo("DISTANCE");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
        assertThat(result.restaurants().get(1).recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.portion()).isNull(); assertThat(menu.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(menu.calories()).isEqualByComparingTo("600.5");
            assertThat(menu.nutritionSourceUrl()).isEqualTo("https://menus.example.com/nutrition");
            assertThat(menu.nutritionStatus()).isEqualTo("PARTIAL");
            assertThat(menu.reasons()).anyMatch(reason -> reason.contains("제공량은 공개되지"));
            assertThat(menu.reasons()).noneMatch(reason -> reason.contains("1/3과 메뉴 열량"));
        });
        assertThat(result.policy().comparedMenuRestaurantCount()).isZero();
    }

    @Test void discoveryKeepsGoogleOrderRegardlessOfGoalRecordsDistanceOrReviewConfidence() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "small", 600, "60", "45", "20")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "large", 900, "90", "67.5", "30")));
        var provider = ratedPlaces(rated("far", 1000, 1.0, 1), rated("near", 100, 5.0, 1000));
        for (Personalization context : List.of(context(1800, "TODAY_RECORDS", false), context(2700, "TODAY_RECORDS", true))) {
            var result = ranker.rankDiscovery(provider, context);
            assertThat(result.ranking()).isEqualTo("POPULARITY");
            assertThat(result.policy().version()).isEqualTo("3.0");
            assertThat(result.policy().comparedMenuRestaurantCount()).isZero();
            assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("far", "near");
            assertThat(result.restaurants()).allSatisfy(place -> {
                assertThat(place.recommendationTier()).isEqualTo("VERIFIED_MENU_AVAILABLE");
                assertThat(place.recommendationReasons()).noneMatch(reason -> reason.contains("1/3") || reason.contains("50:20:30")
                        || reason.contains("기록 600") || reason.contains("1800 kcal") || reason.contains("2700 kcal"));
                assertThat(place.recommendedMenus()).allSatisfy(menu -> assertThat(menu.reasons())
                        .noneMatch(reason -> reason.contains("1/3") || reason.contains("50:20:30") || reason.contains("오늘 입력한 기록")));
            });
        }
    }

    @Test void discoveryMenusUseStableIdsNotConstantHealthScoresAndKeepThreeCardLimit() {
        Entry a = menu("near", "a", 100, "10", "7.5", "3.333");
        when(catalog.find("near")).thenReturn(List.of(menu("near", "d", 600, "60", "45", "20"),
                menu("near", "c", 900, "90", "67.5", "30"), a, menu("near", "b", 1200, "120", "90", "40")));
        var result = ranker.rankDiscovery(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("far", "near");
        assertThat(result.restaurants().get(1).recommendedMenus()).extracting(MenuRecommendation::menuId).containsExactly("a", "b", "c");
        assertThat(result.restaurants().get(1).recommendedMenus().get(0).comparisonRef()).isEqualTo(OfficialMenuCatalog.comparisonRef(a));
        assertThat(result.restaurants().get(1).recommendedMenus().get(0).comparisonRef()).matches("[a-f0-9]{64}");
        assertThat(result.policy().verifiedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.policy().criteria()).anyMatch(reason -> reason.contains("표시 메뉴 순서는 개인화 순위가 아니에요"));
    }

    @Test void discoveryUnknownPortionAndPartialNutritionStayNullWithoutAutomaticComparison() {
        Entry partial = new Entry("far", "partial", "Synthetic official menu", null, "https://menus.example.com/menu",
                TODAY, TODAY.plusDays(7), null, null, decimal("35"), null, "UNKNOWN", "https://menus.example.com/nutrition");
        when(catalog.find("far")).thenReturn(List.of(partial));
        var result = ranker.rankDiscovery(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.restaurants().get(0).recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.portion()).isNull(); assertThat(menu.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(menu.calories()).isNull(); assertThat(menu.carbohydrate()).isNull(); assertThat(menu.fat()).isNull();
            assertThat(menu.protein()).isEqualByComparingTo("35"); assertThat(menu.nutritionStatus()).isEqualTo("PARTIAL");
            assertThat(menu.reasons()).anyMatch(reason -> reason.contains("제공량은 공개되지"));
        });
        assertThat(result.policy().comparedMenuRestaurantCount()).isZero();
    }

    @Test void discoveryPreviewCannotOfferApprovedComparisonReference() {
        Entry preview = new Entry("far", "preview", "Synthetic draft menu", "1 fixture serving", "https://menus.example.com/menu",
                TODAY, TODAY.plusDays(7), decimal("600"), decimal("60"), decimal("45"), decimal("20"),
                "KNOWN", "https://menus.example.com/nutrition", true);
        when(catalog.find("far")).thenReturn(List.of(preview));
        var result = ranker.rankDiscovery(places(), context(1800, "TODAY_RECORDS", false));
        assertThat(result.restaurants().get(0).recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.developmentPreview()).isTrue(); assertThat(menu.comparisonRef()).isNull();
            assertThat(menu.reasons()).anyMatch(reason -> reason.contains("개발용"));
        });
        assertThat(result.policy().criteria()).anyMatch(reason -> reason.contains("사용 검토 중"));
    }

    @Test void discoveryKeepsTwentyCandidatePoolAndHonestCoverageLimit() {
        var candidates = java.util.stream.IntStream.range(0, 21)
                .mapToObj(index -> rated("candidate-" + index, 1000 - index * 10, null, null)).toList();
        var provider = new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", candidates);
        var result = ranker.rankDiscovery(provider, context(1800, "NONE", false));
        assertThat(result.restaurants()).hasSize(20);
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId)
                .containsExactlyElementsOf(candidates.subList(0, 20).stream().map(NearbyRestaurantsResponse.Restaurant::placeId).toList());
        assertThat(result.restaurants()).allSatisfy(place -> {
            assertThat(place.recommendationTier()).isEqualTo("DISCOVERY_ONLY");
            assertThat(place.recommendedMenus()).isEmpty();
        });
        assertThat(result.policy().criteria()).anyMatch(reason -> reason.contains("반경 내 모든 식당을 조회한 결과는 아니에요"));
    }

    private void twoCompositions() {
        when(catalog.find("near")).thenReturn(List.of(menu("near", "low", 600, "90", "15", "20")));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "high", 600, "60", "45", "20")));
    }
    private NearbyRestaurantsResponse places() {
        return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "DISTANCE", List.of(
                new NearbyRestaurantsResponse.Restaurant("far", "Synthetic farther", "fixture", 37, 127, 500, "https://maps.google.com/", List.of(), List.of("restaurant")),
                new NearbyRestaurantsResponse.Restaurant("near", "Synthetic salad name", "fixture", 37, 127, 100, "https://maps.google.com/", List.of(), List.of("salad_shop"))));
    }
    private static NearbyRestaurantsResponse ratedPlaces(NearbyRestaurantsResponse.Restaurant... places) {
        return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "DISTANCE", List.of(places));
    }
    private static NearbyRestaurantsResponse.Restaurant rated(String id, long distance, Double rating, Integer count) {
        return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic " + id, "fixture", 37, 127, distance,
                "https://maps.google.com/", List.of(), List.of("restaurant"), rating, count, List.of());
    }
    private static Personalization copyContext(Personalization original, String status, Integer goal, Today today, String basis) {
        return new Personalization(status, original.asOfDate(), goal, original.latestWeight(), original.latestWeightDate(),
                original.goalWeight(), today, original.recent(), basis, original.guidance(), original.limitations());
    }
    private Personalization context(int goal, String basis, boolean high) {
        Today today = "TODAY_RECORDS".equals(basis) ? new Today(true, 1, 600L, decimal(high ? "60" : "90"), decimal(high ? "45" : "15"), decimal("20"), true, 90L)
                : new Today(false, 0, null, null, null, null, false, null);
        Recent recent = new Recent(TODAY.minusDays(6), TODAY, 7, 3, decimal("600"), decimal(high ? "60" : "90"), decimal(high ? "45" : "15"), decimal("20"), 3, 270);
        return new Personalization("READY", TODAY, goal, decimal("70"), TODAY, decimal("65"), today, recent, basis, List.of(), List.of());
    }
    private static Entry menu(String place, String id, Integer calories, String carbohydrate, String protein, String fat) {
        return new Entry(place, id, "Synthetic menu " + id, "1 fixture serving", "https://menus.example.com/" + id,
                TODAY, TODAY.plusDays(7), calories, decimal(carbohydrate), decimal(protein), decimal(fat));
    }
    private static BigDecimal decimal(String value) { return value == null ? null : new BigDecimal(value); }
}
