package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.*;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.*;
import com.example.myserver.service.places.*;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class NearbyRecommendationHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String INPUT = "{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":8}";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired ChatMessageRepository messages;
    @Autowired RewardEventRepository rewards;
    @Autowired OfficialMenuCatalogProperties properties;
    @MockitoBean Clock clock;
    @MockitoBean GooglePlacesClient places;
    @MockitoBean OfficialMenuCatalog catalog;

    @BeforeEach void fixtures() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        when(places.search(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "DISTANCE", List.of(
                new NearbyRestaurantsResponse.Restaurant("near", "Synthetic near", "fixture", 37.5, 127, 100, "https://maps.google.com/", List.of(), List.of("korean_restaurant")),
                new NearbyRestaurantsResponse.Restaurant("far", "Synthetic far", "fixture", 37.5, 127, 500, "https://maps.google.com/", List.of(), List.of("restaurant")))));
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                new NearbyRestaurantsResponse.Restaurant("near", "Synthetic near", "fixture", 37.5, 127, 100, "https://maps.google.com/", List.of(), List.of("korean_restaurant")),
                new NearbyRestaurantsResponse.Restaurant("far", "Synthetic far", "fixture", 37.5, 127, 500, "https://maps.google.com/", List.of(), List.of("restaurant")))));
    }

    @Test void requiresAuthenticationOwnershipAndValidLocationBeforeProvider() throws Exception {
        Member owner = member(true), other = member(true);
        mvc.perform(post(path(owner)).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":91,\"longitude\":127}")).andExpect(status().isBadRequest());
        verifyNoInteractions(places);
    }

    @Test void emptyProductionCatalogKeepsActualPlacesAndGuidanceWithoutFabricatedMenusOrZeroIntake() throws Exception {
        Member owner = member(true);
        assertThat(properties.getEntries()).isEmpty();
        search(owner).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.personalization.dailyCalorieGoal").value(1800))
                .andExpect(jsonPath("$.personalization.today.foodRecorded").value(false))
                .andExpect(jsonPath("$.personalization.today.calories").doesNotExist())
                .andExpect(jsonPath("$.personalization.today.protein").doesNotExist())
                .andExpect(jsonPath("$.personalization.recent.foodRecordedDays").value(0))
                .andExpect(jsonPath("$.personalization.recent.averageCaloriesPerRecordedDay").doesNotExist())
                .andExpect(jsonPath("$.personalization.proteinComparisonBasis").value("NONE"))
                .andExpect(jsonPath("$.restaurants[0].menuAvailability").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("DISCOVERY_ONLY"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus").isEmpty())
                .andExpect(jsonPath("$.policy.version").value("3.0"))
                .andExpect(jsonPath("$.policy.verifiedMenuRestaurantCount").value(0))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0))
                .andExpect(jsonPath("$.restaurants[0].typeHints[0]").value(org.hamcrest.Matchers.containsString("한식")));
    }

    @Test void snapshotsTodayRecentWeightAndExerciseLocallyWithoutSendingHealthToGoogleOrChangingRecords() throws Exception {
        Member owner = member(true), other = member(true);
        food(owner, TODAY, false); food(owner, TODAY.minusDays(2), true); food(owner, TODAY.minusDays(6), false);
        food(owner, TODAY.minusDays(7), true); food(other, TODAY, true);
        exercises.save(new ExerciseRecord(owner, TODAY, "Synthetic exercise", 45, 9999));
        weights.save(new WeightRecord(owner, TODAY.minusDays(1), decimal("70")));
        weights.save(new WeightRecord(owner, TODAY.plusDays(1), decimal("100")));
        long foodCount = foods.count(), weightCount = weights.count(), rewardCount = rewards.count(), chatCount = messages.count();
        long memberCount = members.count(), exerciseCount = exercises.count();
        search(owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.personalization.today.calories").value(600))
                .andExpect(jsonPath("$.personalization.today.protein").value(15))
                .andExpect(jsonPath("$.personalization.today.exerciseMinutes").value(45))
                .andExpect(jsonPath("$.personalization.recent.foodRecordedDays").value(3))
                .andExpect(jsonPath("$.personalization.recent.averageCaloriesPerRecordedDay").value(600))
                .andExpect(jsonPath("$.personalization.latestWeight").value(70))
                .andExpect(jsonPath("$.personalization.latestWeightDate").value(TODAY.minusDays(1).toString()))
                .andExpect(jsonPath("$.personalization.dailyCalorieGoal").value(1800));
        var captured = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(places).searchRecommendationCandidates(captured.capture());
        verify(places, never()).search(any());
        assertThat(json.valueToTree(captured.getValue()).size()).isEqualTo(4);
        assertThat(captured.getValue().latitude()).isEqualByComparingTo("37.5");
        assertThat(captured.getValue().longitude()).isEqualByComparingTo("127");
        assertThat(captured.getValue().effectiveRadius()).isEqualTo(1500);
        assertThat(captured.getValue().effectiveMaxResults()).isEqualTo(8);
        assertThat(foods.count()).isEqualTo(foodCount); assertThat(weights.count()).isEqualTo(weightCount);
        assertThat(rewards.count()).isEqualTo(rewardCount); assertThat(messages.count()).isEqualTo(chatCount);
        assertThat(members.count()).isEqualTo(memberCount); assertThat(exercises.count()).isEqualTo(exerciseCount);
    }

    @Test void changedTodayRecordUpdatesLocalContextWithoutChangingGoogleOrderOrClaimingAutomaticMenuComparison() throws Exception {
        Member owner = member(true);
        when(catalog.find("near")).thenReturn(List.of(menu("near", "low", 600, false)));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "high", 600, true)));
        FoodRecord record = food(owner, TODAY, false);
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.personalization.guidance[1]").value(org.hamcrest.Matchers.containsString("음식 기록과 확인된 메뉴")))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("near"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("far"))
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("VERIFIED_MENU_AVAILABLE"))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].reasons[1]").value(org.hamcrest.Matchers.containsString("적합도 순위가 아니에요")))
                .andExpect(jsonPath("$.personalization.today.protein").value(15));
        record.update(TODAY, MealType.LUNCH, "Synthetic changed", decimal("1"), 600, decimal("60"), decimal("45"), decimal("20"));
        foods.flush();
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.restaurants[0].placeId").value("near"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("far"))
                .andExpect(jsonPath("$.personalization.today.protein").value(45))
                .andExpect(jsonPath("$.personalization.guidance[1]").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("단백질 정보도 비교"))));
    }

    @Test void changedSavedGoalDoesNotReorderGoogleCandidatesAndNoExerciseCaloriesAreAdded() throws Exception {
        Member owner = member(true);
        when(catalog.find("near")).thenReturn(List.of(menu("near", "small", 600, false)));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "large", 900, true)));
        exercises.save(new ExerciseRecord(owner, TODAY, "Synthetic", 30, 3000));
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.restaurants[0].placeId").value("near"));
        owner.updateProfile(owner.getName(), Gender.MALE, 30, decimal("175"), decimal("65"), 2700, ActivityLevel.MODERATE);
        members.flush();
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.dailyCalorieGoal").value(2700))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("near"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("far"))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0));
    }

    @Test void recentCompositionNeedsAtLeastThreeRecordedDaysAndUsesOnlyThoseDays() throws Exception {
        Member owner = member(true);
        food(owner, TODAY.minusDays(1), false); food(owner, TODAY.minusDays(2), false);
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.proteinComparisonBasis").value("NONE"));
        food(owner, TODAY.minusDays(3), false);
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.proteinComparisonBasis").value("RECENT_RECORDED_DAYS"))
                .andExpect(jsonPath("$.personalization.recent.averageCaloriesPerRecordedDay").value(600))
                .andExpect(jsonPath("$.personalization.today.calories").doesNotExist());
    }

    @Test void incompleteProfileNeverLeaksPlaceholderGoalAndUnsupportedGoalsDisableAutomaticComparison() throws Exception {
        Member incomplete = member(false);
        search(incomplete).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.status").value("NO_GOAL"))
                .andExpect(jsonPath("$.personalization.dailyCalorieGoal").doesNotExist());
        Member owner = member(true);
        owner.updateProfile(owner.getName(), Gender.MALE, 30, decimal("175"), decimal("65"), 300, ActivityLevel.MODERATE);
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.status").value("GOAL_REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"));
    }

    @Test void sourceMenuWithoutNutritionRemainsNullableAndCannotCreatePersonalizedRanking() throws Exception {
        Member owner = member(true);
        when(catalog.find("near")).thenReturn(List.of(new Entry("near", "unknown", "Synthetic source menu", "1 fixture portion",
                "https://menus.example.com/item", TODAY, TODAY.plusDays(7), null, null, null, null)));
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[0].menuAvailability").value("AVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("VERIFIED_MENU_AVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].nutritionStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].calories").doesNotExist());
    }

    @Test void reviewsAndPhotosPassThroughWithoutChangingGoogleOrderOrInventingPersonalReasons() throws Exception {
        Member owner = member(true);
        var photo = new NearbyRestaurantsResponse.Photo("places/many/photos/fixture", List.of(
                new NearbyRestaurantsResponse.PhotoAuthor("Synthetic author", "https://maps.google.com/")), "https://maps.google.com/");
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                new NearbyRestaurantsResponse.Restaurant("one", "Synthetic single review", "fixture", 37.5, 127, 100,
                        "https://maps.google.com/", List.of(), List.of("salad_shop"), 5.0, 1, List.of()),
                new NearbyRestaurantsResponse.Restaurant("many", "Synthetic reviewed place", "fixture", 37.5, 127, 150,
                        "https://maps.google.com/", List.of(), List.of("restaurant"), 4.7, 500, List.of(photo)))));
        long foodCount = foods.count(), chatCount = messages.count();
        search(owner).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("one"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("many"))
                .andExpect(jsonPath("$.restaurants[1].rating").value(4.7))
                .andExpect(jsonPath("$.restaurants[1].userRatingCount").value(500))
                .andExpect(jsonPath("$.restaurants[1].photos[0].photoName").value("places/many/photos/fixture"))
                .andExpect(jsonPath("$.restaurants[1].photos[0].authorAttributions[0].displayName").value("Synthetic author"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus").isEmpty())
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("DISCOVERY_ONLY"))
                .andExpect(jsonPath("$.restaurants[0].recommendationReasons[0]").value(org.hamcrest.Matchers.containsString("Google이 인기순으로 반환")))
                .andExpect(jsonPath("$.restaurants[0].recommendationReasons[1]").value(org.hamcrest.Matchers.containsString("식당 정보만")))
                .andExpect(jsonPath("$.policy.version").value("3.0"))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0));
        var request = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(places).searchRecommendationCandidates(request.capture());
        assertThat(json.valueToTree(request.getValue()).size()).isEqualTo(4);
        assertThat(foods.count()).isEqualTo(foodCount); assertThat(messages.count()).isEqualTo(chatCount);
    }

    @Test void verifiedMenuFactsStaySeparateFromHighIntakeOrExerciseBasedRestaurantRanking() throws Exception {
        Member owner = member(true);
        when(catalog.find("near")).thenReturn(List.of(menu("near", "normal", 600, true)));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "small", 100, true)));
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Synthetic high recorded intake", decimal("1"), 2400,
                decimal("240"), decimal("180"), decimal("80")));
        exercises.save(new ExerciseRecord(owner, TODAY, "Synthetic exercise", 30, 9000));
        search(owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.restaurants[0].placeId").value("near"))
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("VERIFIED_MENU_AVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendationReasons[1]").value(org.hamcrest.Matchers.containsString("선택한 뒤")))
                .andExpect(jsonPath("$.personalization.today.calories").value(2400))
                .andExpect(jsonPath("$.personalization.dailyCalorieGoal").value(1800))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].calories").value(600));
    }

    @Test void originalEndpointRemainsDistanceOnlyAndSharesQuotaWithRecommendations() throws Exception {
        Member owner = member(true);
        for (int i = 0; i < 5; i++) {
            search(owner).andExpect(status().isOk());
            mvc.perform(post("/api/members/" + owner.getId() + "/nearby-restaurants").with(asMember(owner.getId()))
                            .contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.ranking").value("DISTANCE")).andExpect(jsonPath("$.personalization").doesNotExist());
        }
        search(owner).andExpect(status().isTooManyRequests());
        verify(places, times(5)).search(any());
        verify(places, times(5)).searchRecommendationCandidates(any());
    }

    @Test void providerUnavailableRemainsHonest503() throws Exception {
        when(places.searchRecommendationCandidates(any())).thenThrow(new PlacesUnavailableException());
        search(member(true)).andExpect(status().isServiceUnavailable());
    }

    @Test void absentMemberIs404BeforeAnyProviderAccess() throws Exception {
        long absent = Long.MAX_VALUE - 10;
        mvc.perform(post("/api/members/" + absent + "/nearby-restaurants/recommendations").with(asMember(absent))
                        .contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isNotFound());
        verifyNoInteractions(places);
    }

    @Test void ExplicitZeroNutritionRecordIsNotConfusedWithNoRecordAndDoesNotCreateProteinSignal() throws Exception {
        Member owner = member(true);
        foods.save(new FoodRecord(owner, TODAY, MealType.SNACK, "Synthetic zero-nutrition record", decimal("1"), 0,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
        search(owner).andExpect(status().isOk()).andExpect(jsonPath("$.personalization.today.foodRecorded").value(true))
                .andExpect(jsonPath("$.personalization.today.foodRecordCount").value(1))
                .andExpect(jsonPath("$.personalization.today.calories").value(0))
                .andExpect(jsonPath("$.personalization.today.protein").value(0))
                .andExpect(jsonPath("$.personalization.proteinComparisonBasis").value("NONE"));
    }

    @Test void candidateSearchReturnsAllTwentyInProviderOrderDespiteLegacyEightResultHint() throws Exception {
        Member owner = member(true);
        var candidates = java.util.stream.IntStream.range(0, 20)
                .mapToObj(index -> new NearbyRestaurantsResponse.Restaurant("candidate-" + index,
                        "Synthetic candidate " + index, "fixture", 37.5, 127, 1400 - index * 50,
                        "https://maps.google.com/", List.of(), List.of("restaurant"), 1.0 + index / 5.0, index, List.of()))
                .toList();
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse(
                "GOOGLE_PLACES", "Google Maps", "POPULARITY", candidates));
        var response = search(owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants.length()").value(20))
                .andExpect(jsonPath("$.policy.criteria[0]").value(org.hamcrest.Matchers.containsString("반경 내 모든 식당")))
                .andReturn();
        List<String> actualIds = new java.util.ArrayList<>();
        for (var restaurant : json.readTree(response.getResponse().getContentAsByteArray()).path("restaurants")) {
            actualIds.add(restaurant.path("placeId").asText());
        }
        assertThat(actualIds).containsExactlyElementsOf(candidates.stream().map(NearbyRestaurantsResponse.Restaurant::placeId).toList());
        var captured = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(places).searchRecommendationCandidates(captured.capture());
        assertThat(captured.getValue().effectiveMaxResults()).isEqualTo(8);
        assertThat(captured.getValue().effectiveRadius()).isEqualTo(1500);
        java.util.Set<String> requestFields = new java.util.HashSet<>();
        json.valueToTree(captured.getValue()).fieldNames().forEachRemaining(requestFields::add);
        assertThat(requestFields).containsExactlyInAnyOrder("latitude", "longitude", "radiusMeters", "maxResults");
    }

    @Test void emptyCandidateResultIsSuccessfulWithoutInventedMenusOrNutritionValues() throws Exception {
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse(
                "GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of()));
        search(member(true)).andExpect(status().isOk()).andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants").isEmpty())
                .andExpect(jsonPath("$.policy.verifiedMenuRestaurantCount").value(0))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0));
    }

    private ResultActions search(Member owner) throws Exception { return mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT)); }
    private static String path(Member owner) { return "/api/members/" + owner.getId() + "/nearby-restaurants/recommendations"; }
    private Member member(boolean complete) {
        String email = "dining-" + UUID.randomUUID() + "@example.invalid";
        return members.save(complete ? new Member(email, "fixture", "Synthetic member", Gender.MALE, 30, decimal("175"), decimal("65"), 1800, ActivityLevel.MODERATE)
                : new Member(email, "fixture", "Synthetic member"));
    }
    private FoodRecord food(Member member, LocalDate date, boolean highProtein) {
        return foods.save(new FoodRecord(member, date, MealType.LUNCH, "Synthetic food", decimal("1"), 600,
                decimal(highProtein ? "60" : "90"), decimal(highProtein ? "45" : "15"), decimal("20")));
    }
    private static Entry menu(String place, String menu, int calories, boolean highProtein) {
        BigDecimal factor = BigDecimal.valueOf(calories).divide(decimal("600"), 3, java.math.RoundingMode.HALF_UP);
        return new Entry(place, menu, "Synthetic verified fixture", "1 fixture portion", "https://menus.example.com/" + menu,
                TODAY, TODAY.plusDays(7), calories, decimal(highProtein ? "60" : "90").multiply(factor), decimal(highProtein ? "45" : "15").multiply(factor), decimal("20").multiply(factor));
    }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
