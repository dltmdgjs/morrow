package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Offline provider/model doubles: menu coverage can only reuse the existing second search. */
class NearbyMenuCoverageServiceTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 4);
    private final PersonalDiningContextService contexts = mock(PersonalDiningContextService.class);
    private final GooglePlacesClient google = mock(GooglePlacesClient.class);
    private final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    private final MealGuidanceService guidance = mock(MealGuidanceService.class);
    private final MenuComparisonGenerator model = mock(MenuComparisonGenerator.class);
    private AutomaticMenuPersonalizationService menus;
    private NearbyRecommendationService service;

    @BeforeEach void setup() {
        menus = comparison(true);
        service = new NearbyRecommendationService(contexts, google, new DiningRecommendationRanker(catalog), guidance, menus);
        when(contexts.createForMenuDiscovery(1L)).thenReturn(context());
        when(guidance.generate(eq(1L), any(), any())).thenReturn(readyGuidance());
        when(google.searchRecommendationCandidates(any())).thenReturn(original());
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenReturn(places(List.of()));
        when(google.searchMenuCoverageCandidates(any())).thenReturn(places(List.of()));
        when(model.generate(any())).thenReturn("{\"selections\":[]}");
    }

    @AfterEach void close() { menus.close(); }

    @Test void threeRelatedRowsWithoutMenusUseOneSameRadiusSupplementAndCompareOnlyExactConfirmedMenu() {
        Entry menu = menu("confirmed");
        String ref = OfficialMenuCatalog.comparisonRef(menu);
        when(catalog.find("confirmed")).thenReturn(List.of(menu));
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, menu));
        when(google.searchMenuCoverageCandidates(any())).thenReturn(places(List.of(
                place("one", "korean_restaurant", 100), place("confirmed", "japanese_restaurant", 200),
                place("unverified-same-brand", "japanese_restaurant", 300))));
        var response = service.recommend(1L, request(500, 2));
        assertThat(response.restaurants()).hasSize(5);
        assertThat(response.restaurants().stream().filter(card -> card.placeId().equals("confirmed")).findFirst().orElseThrow()
                .recommendedMenus()).singleElement().satisfies(value -> {
                    assertThat(value.name()).isEqualTo("Synthetic confirmed meal");
                    assertThat(value.calories()).isNull();
                });
        assertThat(response.restaurants().stream().filter(card -> card.placeId().equals("unverified-same-brand"))
                .findFirst().orElseThrow().recommendedMenus()).isEmpty();
        assertThat(response.menuPersonalization().status()).isEqualTo("NO_USEFUL_SELECTION");
        assertThat(response.menuPersonalization().inputMenuCount()).isEqualTo(1);
        var sentLocation = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(google).searchRecommendationCandidates(sentLocation.capture());
        verify(google).searchMenuCoverageCandidates(sentLocation.capture());
        assertThat(sentLocation.getAllValues()).allSatisfy(value -> {
            assertThat(value.latitude()).isEqualByComparingTo("37.5");
            assertThat(value.longitude()).isEqualByComparingTo("127");
            assertThat(value.effectiveRadius()).isEqualTo(500);
            assertThat(value.mealGuidanceConsentVersion()).isNull();
        });
        var sentMenus = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(model).generate(sentMenus.capture());
        assertThat(sentMenus.getValue().menus()).hasSize(1);
        verifyNoMoreInteractions(google);
    }

    @Test void twoIndependentExactCurrentScopesAvoidCoverageSupplementWhenRelatedTypesAreAlreadySufficient() {
        Entry menu = menu("one");
        when(catalog.find("one")).thenReturn(List.of(menu));
        when(catalog.find("two")).thenReturn(List.of(menu("two")));
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(OfficialMenuCatalog.comparisonRef(menu), menu));
        service.recommend(1L, request(500, 2));
        verify(google).searchRecommendationCandidates(any());
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
        verify(google, never()).searchMenuCoverageCandidates(any());
        verify(model).generate(any());
        verifyNoMoreInteractions(google);
    }

    @Test void v1AbsentUnsupportedConsentAndMissingDetailedRecordsDoNotAddCoverageCalls() {
        for (Integer consent : new Integer[]{null, 0, 1, 3}) service.recommend(1L, request(500, consent));
        when(contexts.createForMenuDiscovery(1L)).thenReturn(MenuComparisonServiceTest.context(true, 4, "READY"));
        service.recommend(1L, request(500, 2));
        verify(google, times(5)).searchRecommendationCandidates(any());
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
        verify(google, never()).searchMenuCoverageCandidates(any());
        verifyNoInteractions(model);
        verifyNoMoreInteractions(google);
    }

    @Test void disabledMenuFeatureDoesNotAddCoverageCalls() {
        try (var unused = new CloseableComparison(comparison(false))) {
            var disabled = new NearbyRecommendationService(contexts, google, new DiningRecommendationRanker(catalog), guidance, unused.value());
            disabled.recommend(1L, request(500, 2));
        }
        verify(google).searchRecommendationCandidates(any());
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
        verify(google, never()).searchMenuCoverageCandidates(any());
        verifyNoInteractions(model);
    }

    @Test void noValidatedGuidanceTypesCannotInventBrandSearchTypesOrAddProviderCalls() {
        when(guidance.generate(eq(1L), any(), any())).thenReturn(new MealGuidance("UNAVAILABLE", "", "", List.of(), List.of()));
        var result = service.recommend(1L, request(500, 2));
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        assertThat(result.menuPersonalization().status()).isEqualTo("NO_ELIGIBLE_MENUS");
        verify(google).searchRecommendationCandidates(any());
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
        verify(google, never()).searchMenuCoverageCandidates(any());
        verifyNoInteractions(model);
    }

    @Test void menuCoverageSupplementFailureNeverReplacesSuccessfulBaseSearchOrRetries() {
        when(google.searchMenuCoverageCandidates(any())).thenThrow(new PlacesUnavailableException());
        var result = service.recommend(1L, request(500, 2));
        assertThat(result.restaurants()).hasSize(3);
        assertThat(result.menuPersonalization().status()).isEqualTo("NO_ELIGIBLE_MENUS");
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchMenuCoverageCandidates(any());
        verifyNoMoreInteractions(google);
        verifyNoInteractions(model);
    }

    @Test void coverageCheckRejectsPreviewWrongBranchExpiredAndFutureFactsWithoutModelCall() {
        var current = menu("one");
        var preview = new Entry("one", current.menuId(), current.name(), null, current.sourceUrl(), DAY, DAY.plusDays(7),
                null, null, null, null, "UNKNOWN", null, true);
        var expired = new Entry("one", current.menuId(), current.name(), null, current.sourceUrl(), DAY.minusDays(7), DAY.minusDays(1),
                null, null, null, null, "UNKNOWN", null);
        var future = new Entry("one", current.menuId(), current.name(), null, current.sourceUrl(), DAY.plusDays(1), DAY.plusDays(7),
                null, null, null, null, "UNKNOWN", null);
        when(catalog.find("two")).thenReturn(List.of(menu("two")));
        for (Entry invalid : List.of(preview, expired, future, menu("different-branch"))) {
            when(catalog.find("one")).thenReturn(List.of(invalid));
            assertThat(menus.needsMenuDiscovery(2, context(), original())).isTrue();
        }
        when(catalog.find("one")).thenReturn(List.of(current));
        when(catalog.find("two")).thenReturn(List.of());
        assertThat(menus.needsMenuDiscovery(2, context(), original())).isTrue();
        when(catalog.find("two")).thenReturn(List.of(menu("two")));
        assertThat(menus.needsMenuDiscovery(2, context(), original())).isFalse();
        verifyNoInteractions(model, google);
    }

    @Test void deficientTypeAndMenuCoverageTogetherStillShareOnlyOneSupplement() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("ordinary", "restaurant", 20))));
        service.recommend(1L, request(500, 2));
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchMenuCoverageCandidates(any());
        verifyNoMoreInteractions(google);
    }

    @Test void multipleMenuItemsAndBranchesOfOneStandardBrandStillNeedOnlyOneCoverageSupplement() {
        when(catalog.find("one")).thenReturn(List.of(standard("one", "shared-brand", "first"), standard("one", "shared-brand", "second")));
        when(catalog.find("two")).thenReturn(List.of(standard("two", "shared-brand", "first")));
        when(catalog.find("three")).thenReturn(List.of(standard("three", "shared-brand", "first")));
        assertThat(menus.needsMenuDiscovery(2, context(), original())).isTrue();
        service.recommend(1L, request(500, 2));
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchMenuCoverageCandidates(any());
        verifyNoMoreInteractions(google);
        when(catalog.find("three")).thenReturn(List.of(standard("three", "other-brand", "first")));
        assertThat(menus.needsMenuDiscovery(2, context(), original())).isFalse();
    }

    @Test void expiredOrFutureSecondStandardBrandDoesNotCountTowardDiversity() {
        when(catalog.find("one")).thenReturn(List.of(standard("one", "first-brand", "first")));
        var second = standard("two", "second-brand", "second");
        for (var interval : List.of(List.of(DAY.minusDays(7), DAY.minusDays(1)), List.of(DAY.plusDays(1), DAY.plusDays(7)))) {
            when(catalog.find("two")).thenReturn(List.of(new Entry(second.placeId(), second.menuId(), second.name(), null,
                    second.sourceUrl(), interval.get(0), interval.get(1), null, null, null, null, "UNKNOWN", null,
                    false, "PUBLIC_FACTS_ONLY", "BRAND_STANDARD", second.brandId())));
            assertThat(menus.needsMenuDiscovery(2, context(), original())).isTrue();
        }
        when(catalog.find("two")).thenReturn(List.of(second));
        assertThat(menus.needsMenuDiscovery(2, context(), original())).isFalse();
        verifyNoInteractions(model, google);
    }

    @Test void twoDiverseStandardBrandsStillUseOnlyOldRelatedSearchIfTypeCoverageIsDeficient() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(
                place("first", "fast_food_restaurant", 100), place("second", "sandwich_shop", 200))));
        when(catalog.find("first")).thenReturn(List.of(standard("first", "first-brand", "meal")));
        when(catalog.find("second")).thenReturn(List.of(standard("second", "second-brand", "meal")));
        service.recommend(1L, request(500, 2));
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchRelatedRecommendationCandidates(any(), eq(List.of(
                "korean_restaurant", "japanese_restaurant", "mediterranean_restaurant")));
        verifyNoMoreInteractions(google);
    }

    @Test void coverageCandidatesOutsideAiTypeGroupsAreRetainedWithoutPretendingTheyArePersonalized() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("ordinary", "restaurant", 20))));
        when(google.searchMenuCoverageCandidates(any())).thenReturn(places(List.of(
                place("ordinary", "restaurant", 30), place("culinary", "fast_food_restaurant", 200))));
        var result = service.recommend(1L, request(500, 2));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("ordinary", "culinary");
        assertThat(result.restaurants()).allSatisfy(card -> {
            assertThat(card.recommendationBasis()).isEqualTo("GENERAL_DISCOVERY");
            assertThat(card.recommendedMenus()).isEmpty();
        });
        assertThat(result.restaurants().get(0).distanceMeters()).isEqualTo(20);
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchMenuCoverageCandidates(any());
        verifyNoMoreInteractions(google);
        verifyNoInteractions(model);
    }

    @Test void absentBrandsInCoverageResponseKeepBaseOrdinarySearchWithoutInventingBranchesOrRetrying() {
        var result = service.recommend(1L, request(500, 2));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("one", "two", "three");
        assertThat(result.restaurants()).allSatisfy(card -> assertThat(card.recommendedMenus()).isEmpty());
        assertThat(result.menuPersonalization().status()).isEqualTo("NO_ELIGIBLE_MENUS");
        verify(google).searchRecommendationCandidates(any());
        verify(google).searchMenuCoverageCandidates(any());
        verifyNoMoreInteractions(google);
        verifyNoInteractions(model);
    }

    @Test void unreadyContextDoesNotAddCoverageSearchOrSendMenusToModel() {
        var base = context();
        when(contexts.createForMenuDiscovery(1L)).thenReturn(new Personalization("REVIEW_REQUIRED", base.asOfDate(), base.dailyCalorieGoal(),
                base.latestWeight(), base.latestWeightDate(), base.goalWeight(), base.today(), base.recent(),
                base.proteinComparisonBasis(), base.guidance(), base.limitations(), base.diningRecordContext()));
        service.recommend(1L, request(500, 2));
        verify(google).searchRecommendationCandidates(any());
        verifyNoMoreInteractions(google);
        verifyNoInteractions(model);
    }

    private AutomaticMenuPersonalizationService comparison(boolean enabled) {
        return new AutomaticMenuPersonalizationService(catalog, model, new ObjectMapper(),
                Clock.fixed(DAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")), enabled, Duration.ofSeconds(1));
    }
    private static Personalization context() { return AutomaticMenuPersonalizationServiceTest.context("계란", true); }
    private static MealGuidance readyGuidance() {
        return new MealGuidance("READY", "이번 식사 선택", "", List.of(new MealDirection("BALANCED_MEAL", "한 끼 구성", "저장한 목표를 참고했어요.")), List.of());
    }
    private static Entry menu(String placeId) {
        return new Entry(placeId, "confirmed-meal", "Synthetic confirmed meal", null, "https://menus.example.com/item", DAY, DAY.plusDays(7),
                null, null, null, null, "UNKNOWN", null);
    }
    private static Entry standard(String placeId, String brandId, String menuId) {
        return new Entry(placeId, menuId, "Synthetic standard meal", null, "https://menus.example.com/item", DAY, DAY.plusDays(7),
                null, null, null, null, "UNKNOWN", null, false, "PUBLIC_FACTS_ONLY", "BRAND_STANDARD", brandId);
    }
    private static NearbyRestaurantsResponse original() {
        return places(List.of(place("one", "korean_restaurant", 100), place("two", "japanese_restaurant", 150), place("three", "korean_restaurant", 200)));
    }
    private static NearbyRestaurantsResponse places(List<NearbyRestaurantsResponse.Restaurant> values) {
        return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", values);
    }
    private static NearbyRestaurantsResponse.Restaurant place(String id, String type, long distance) {
        return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic " + id, "Fixture", 37.5, 127, distance, "https://maps.google.com/", List.of(), List.of(type));
    }
    private static NearbyRestaurantsRequest request(int radius, Integer consent) {
        return new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), radius, 8, consent);
    }
    private record CloseableComparison(AutomaticMenuPersonalizationService value) implements AutoCloseable {
        @Override public void close() { value.close(); }
    }
}
