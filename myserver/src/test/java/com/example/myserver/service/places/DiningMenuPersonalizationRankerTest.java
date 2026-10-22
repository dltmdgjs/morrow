package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** No DB or paid provider: upstream validated choices must change the actual published cards. */
class DiningMenuPersonalizationRankerTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);
    private final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    private final DiningRecommendationRanker ranker = new DiningRecommendationRanker(catalog);

    @Test void approvedNameOnlyMenuChangesRestaurantOrderWithoutInventingNutrition() {
        Entry option = menu("far", "chicken", "치킨 플레이트 샐러드");
        when(catalog.find("far")).thenReturn(List.of(option));
        var sourceReasons = ranker.rankDiscovery(places(place("near", "restaurant", 10), place("far", "restaurant", 900)), context(1800))
                .restaurants().get(1).recommendedMenus().get(0).reasons();
        var selection = selection(option, "오늘 기록한 운동 시간은 45분이에요.", "확인된 메뉴명은 ‘치킨 플레이트 샐러드’예요.");
        var result = ranker.rankWithPersonalization(places(place("near", "restaurant", 10), place("far", "restaurant", 900)),
                context(1800), unavailable(), compared(selection));
        assertThat(result.ranking()).isEqualTo("PERSONALIZED_MENU_CHOICES");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("far", "near");
        var card = result.restaurants().get(0);
        assertThat(card.recommendationBasis()).isEqualTo("RECORD_MENU_GUIDANCE");
        assertThat(card.recommendationTier()).isEqualTo("RECORD_MENU_GUIDANCE");
        assertThat(card.recommendationReasons()).containsExactlyElementsOf(selection.reasons());
        assertThat(card.recommendedMenus()).singleElement().satisfies(value -> {
            assertThat(value.name()).isEqualTo("치킨 플레이트 샐러드");
            assertThat(value.nutritionStatus()).isEqualTo("UNAVAILABLE");
            assertThat(value.calories()).isNull(); assertThat(value.carbohydrate()).isNull();
            assertThat(value.protein()).isNull(); assertThat(value.fat()).isNull();
            assertThat(value.portion()).isNull(); assertThat(value.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(value.reasons()).containsExactlyElementsOf(sourceReasons);
        });
        assertThat(result.menuPersonalization().rankings()).containsExactly(selection);
        assertThat(result.policy().verifiedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.policy().comparedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.restaurants().get(1).recommendationBasis()).isEqualTo("GENERAL_DISCOVERY");
    }

    @Test void changedUpstreamRecordBasedChoicesChangeBothOrderAndReasonsForSameRestaurants() {
        Entry salad = menu("salad", "salad", "치킨 샐러드");
        Entry bowl = menu("bowl", "bowl", "소고기 덮밥");
        when(catalog.find("salad")).thenReturn(List.of(salad));
        when(catalog.find("bowl")).thenReturn(List.of(bowl));
        var candidates = places(place("salad", "restaurant", 10), place("bowl", "restaurant", 200));
        var lower = ranker.rankWithPersonalization(candidates, context(1800), unavailable(),
                compared(selection(salad, "저장한 하루 목표는 1800 kcal예요.", "오늘 입력한 식사 기록을 참고했어요.")));
        var active = ranker.rankWithPersonalization(candidates, context(2400), unavailable(),
                compared(selection(bowl, "저장한 하루 목표는 2400 kcal예요.", "오늘 45분 운동한 기록을 참고했어요.")));
        assertThat(lower.restaurants().get(0).placeId()).isEqualTo("salad");
        assertThat(active.restaurants().get(0).placeId()).isEqualTo("bowl");
        assertThat(lower.restaurants().get(0).recommendationReasons()).isNotEqualTo(active.restaurants().get(0).recommendationReasons());
        assertThat(active.policy().criteria()).noneMatch(value -> value.contains("1/3") || value.contains("50:20:30"));
        assertThat(active.restaurants().get(0).recommendedMenus().get(0).calories()).isNull();
    }

    @Test void renderedRelationshipIsPreferredOnCardWhileOriginalFactsRemainOnComparison() {
        Entry option = menu("far", "chicken", "치킨 플레이트 샐러드");
        when(catalog.find("far")).thenReturn(List.of(option));
        var original = selection(option, "기존 원본 목표 근거", "기존 원본 메뉴 근거");
        var explanation = new MenuComparisonResponse.Explanation("PROTEIN_PLAN_PROGRESS", "계획 목표와의 간격을 줄이는 메뉴예요.",
                List.of("일부 기록만 포함했어요.", "지점 별로 메뉴가 상이할 수 있습니다."));
        var selected = new MenuComparisonResponse.Ranking(original.comparisonRef(), original.reasons(), original.limitations(),
                original.comparisonBasis(), explanation);
        var result = ranker.rankWithPersonalization(places(place("near", "restaurant", 10), place("far", "restaurant", 900)),
                context(1800), unavailable(), compared(selected));
        assertThat(result.restaurants().get(0).recommendationReasons()).containsExactly(explanation.summary(),
                "일부 기록만 포함했어요.", "지점 별로 메뉴가 상이할 수 있습니다.");
        assertThat(result.menuPersonalization().rankings().get(0).reasons()).containsExactlyElementsOf(original.reasons());
        assertThat(result.menuPersonalization().rankings().get(0).explanation()).isEqualTo(explanation);
    }

    @Test void selectedSupplementalBranchAndMenuBeyondFirstThreeAreKeptBeforeFinalTwentyLimit() {
        var candidates = IntStream.range(0, 40).mapToObj(index -> place("place" + index, "restaurant", index * 25)).toList();
        Entry chosen = menu("place25", "z-selected", "확인 메뉴");
        when(catalog.find("place25")).thenReturn(List.of(menu("place25", "a", "기본 A"), menu("place25", "b", "기본 B"),
                menu("place25", "c", "기본 C"), chosen));
        var result = ranker.rankWithPersonalization(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", candidates),
                context(1800), unavailable(), compared(selection(chosen, "오늘 운동 기록을 참고했어요.")));
        assertThat(result.restaurants()).hasSize(20);
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("place25");
        assertThat(result.restaurants().get(0).recommendedMenus()).extracting(MenuRecommendation::menuId).containsExactly("z-selected", "a", "b");
        assertThat(result.restaurants().subList(1, 20)).extracting(RestaurantRecommendation::placeId)
                .containsExactlyElementsOf(IntStream.range(0, 19).mapToObj(index -> "place" + index).toList());
        assertThat(result.menuPersonalization().rankings()).hasSize(1);
    }

    @Test void multipleMenuSelectionsAtOneBranchDoNotDuplicateCardsAndKeepMenuSelectionOrder() {
        Entry first = menu("far", "z", "우선 메뉴");
        Entry second = menu("far", "y", "대안 메뉴");
        Entry other = menu("near", "x", "다른 선택");
        when(catalog.find("far")).thenReturn(List.of(second, first));
        when(catalog.find("near")).thenReturn(List.of(other));
        var result = ranker.rankWithPersonalization(places(place("near", "restaurant", 10), place("far", "restaurant", 200)),
                context(1800), unavailable(), compared(selection(first, "첫 선택 근거"), selection(other, "다른 식당 근거"), selection(second, "대안 근거")));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("far", "near");
        assertThat(result.restaurants().get(0).recommendedMenus()).extracting(MenuRecommendation::menuId).containsExactly("z", "y");
        assertThat(result.restaurants().get(0).recommendationReasons()).containsExactly("첫 선택 근거");
        assertThat(result.policy().comparedMenuRestaurantCount()).isEqualTo(2);
    }

    @Test void wrongBranchExpiredFutureAndPreviewFactsCannotPromoteRestaurant() {
        Entry wrong = menu("different-branch", "wrong", "연결되지 않은 메뉴");
        Entry expired = new Entry("far", "expired", "만료 메뉴", null, "https://menus.example.com/menu",
                TODAY.minusDays(5), TODAY.minusDays(1), null, null, null, null, "UNKNOWN", null);
        Entry future = new Entry("far", "future", "미래 메뉴", null, "https://menus.example.com/menu",
                TODAY.plusDays(1), TODAY.plusDays(2), null, null, null, null, "UNKNOWN", null);
        Entry preview = new Entry("far", "preview", "검토 메뉴", null, "https://menus.example.com/menu",
                TODAY, TODAY.plusDays(5), null, null, null, null, "UNKNOWN", null, true);
        when(catalog.find("far")).thenReturn(List.of(wrong, expired, future, preview));
        var supplied = new MenuComparisonResponse("COMPARED", "OPENAI", 4, 4,
                List.of(selection(wrong, "기록 근거"), selection(expired, "기록 근거"), selection(future, "기록 근거"),
                        new MenuComparisonResponse.Ranking("0".repeat(64), List.of("검토 중 자료"), List.of(), "MENU_NAME")));
        var result = ranker.rankWithPersonalization(places(place("near", "restaurant", 10), place("far", "restaurant", 200)),
                context(1800), unavailable(), supplied);
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far");
        assertThat(result.restaurants()).noneMatch(card -> "RECORD_MENU_GUIDANCE".equals(card.recommendationBasis()));
        assertThat(result.menuPersonalization().status()).isEqualTo("NO_ELIGIBLE_MENUS");
        assertThat(result.menuPersonalization().rankings()).isEmpty();
    }

    @Test void sourceExpiryDuringProviderWorkRemovesStaleSelectedReference() {
        Entry option = menu("far", "fresh", "확인 메뉴");
        // The initial card assembly sees a fact; publication re-resolution no longer does.
        when(catalog.find("far")).thenReturn(List.of(option), List.of(), List.of());
        var result = ranker.rankWithPersonalization(places(place("near", "restaurant", 10), place("far", "restaurant", 200)),
                context(1800), unavailable(), compared(selection(option, "기록 근거")));
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        assertThat(result.menuPersonalization().rankings()).isEmpty();
        assertThat(result.restaurants()).allSatisfy(card -> assertThat(card.recommendedMenus()).isEmpty());
    }

    @Test void sourceExpiryAlsoRemovesUnselectedMenuFromOrdinaryTailWhenAnotherChoiceSucceeds() {
        Entry chosen = menu("selected", "fresh", "유효 메뉴");
        Entry stale = menu("tail", "stale", "만료될 메뉴");
        when(catalog.find("selected")).thenReturn(List.of(chosen));
        when(catalog.find("tail")).thenReturn(List.of(stale), List.of());
        var result = ranker.rankWithPersonalization(places(place("tail", "restaurant", 10), place("selected", "restaurant", 200)),
                context(1800), unavailable(), compared(selection(chosen, "기록 근거")));
        assertThat(result.ranking()).isEqualTo("PERSONALIZED_MENU_CHOICES");
        assertThat(result.restaurants().get(1).recommendedMenus()).isEmpty();
        assertThat(result.restaurants().get(1).menuAvailability()).isEqualTo("UNAVAILABLE");
        assertThat(result.restaurants().get(1).recommendationBasis()).isEqualTo("GENERAL_DISCOVERY");
        assertThat(result.restaurants().get(1).recommendationReasons()).noneMatch(reason -> reason.contains("공식 출처"));
        assertThat(result.policy().verifiedMenuRestaurantCount()).isEqualTo(1);
    }

    @Test void failedComparisonKeepsExistingGuidanceOrderingAndUnknownRestaurants() {
        var candidates = places(place("ordinary", "restaurant", 10), place("related", "korean_restaurant", 100));
        var guidance = balanced();
        var baseline = ranker.rankWithMealGuidance(candidates, context(1800), guidance);
        var failure = MenuComparisonResponse.empty("UNAVAILABLE", 2);
        var result = ranker.rankWithPersonalization(candidates, context(1800), guidance, failure);
        assertThat(result.ranking()).isEqualTo(baseline.ranking());
        assertThat(result.restaurants()).isEqualTo(baseline.restaurants());
        assertThat(result.policy()).isEqualTo(baseline.policy());
        assertThat(result.menuPersonalization()).isEqualTo(failure);
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("related", "ordinary");
    }

    @Test void menuSelectionTakesPriorityThenPreservesUnselectedGuidanceOrder() {
        Entry option = menu("selected", "menu", "공식 선택지");
        when(catalog.find("selected")).thenReturn(List.of(option));
        var candidates = places(place("ordinary", "restaurant", 10), place("related", "korean_restaurant", 100),
                place("selected", "restaurant", 200));
        var result = ranker.rankWithPersonalization(candidates, context(1800), balanced(), compared(selection(option, "개인 기록과 메뉴를 함께 참고했어요.")));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("selected", "related", "ordinary");
        assertThat(result.restaurants().get(1).recommendationBasis()).isEqualTo("TYPE_GUIDANCE");
        assertThat(result.restaurants().get(2).recommendationBasis()).isEqualTo("GENERAL_DISCOVERY");
    }

    @Test void sharedFranchiseMenuPromotesOnlyClosestBranchAndKeepsOtherBranchesInOrdinaryOrder() {
        Entry farther = menu("far", "shared", "공통 확인 메뉴");
        Entry closer = menu("near", "shared", "공통 확인 메뉴");
        Entry middle = menu("middle", "shared", "공통 확인 메뉴");
        assertThat(OfficialMenuCatalog.comparisonRef(closer)).isEqualTo(OfficialMenuCatalog.comparisonRef(farther));
        when(catalog.find("far")).thenReturn(List.of(farther));
        when(catalog.find("near")).thenReturn(List.of(closer));
        when(catalog.find("middle")).thenReturn(List.of(middle));
        var candidates = places(place("far", "restaurant", 900), place("ordinary", "restaurant", 10),
                place("middle", "restaurant", 500), place("near", "restaurant", 100));
        var result = ranker.rankWithPersonalization(candidates, context(1800), unavailable(), compared(selection(farther, "확인 메뉴와 기록을 참고했어요.")));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far", "ordinary", "middle");
        assertThat(result.restaurants().stream().filter(card -> "RECORD_MENU_GUIDANCE".equals(card.recommendationBasis()))).hasSize(1);
        assertThat(result.restaurants().stream().filter(card -> card.placeId().equals("ordinary")).findFirst().orElseThrow()
                .recommendationBasis()).isEqualTo("GENERAL_DISCOVERY");
        assertThat(result.restaurants().stream().filter(card -> card.placeId().equals("far")).findFirst().orElseThrow()
                .recommendedMenus()).hasSize(1);
        assertThat(result.policy().comparedMenuRestaurantCount()).isEqualTo(1);
        assertThat(result.policy().verifiedMenuRestaurantCount()).isEqualTo(3);
        assertThat(result.menuPersonalization().rankings()).hasSize(1);
    }

    @Test void multipleSharedSelectionsDoNotPromoteMoreBranchesAndPreserveSelectedMenuOrder() {
        Entry first = menu("near", "z", "공통 메뉴 Z");
        Entry second = menu("near", "a", "공통 메뉴 A");
        when(catalog.find("near")).thenReturn(List.of(first, second));
        when(catalog.find("far")).thenReturn(List.of(menu("far", "z", "공통 메뉴 Z"), menu("far", "a", "공통 메뉴 A")));
        var result = ranker.rankWithPersonalization(places(place("far", "restaurant", 900), place("near", "restaurant", 100),
                place("ordinary", "restaurant", 10)), context(1800), unavailable(),
                compared(selection(first, "첫 선택 근거"), selection(second, "다음 선택 근거")));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("near", "far", "ordinary");
        assertThat(result.restaurants().get(0).recommendedMenus()).extracting(MenuRecommendation::menuId).containsExactly("z", "a");
        assertThat(result.restaurants().stream().filter(card -> "RECORD_MENU_GUIDANCE".equals(card.recommendationBasis()))).hasSize(1);
        assertThat(result.menuPersonalization().rankings()).hasSize(2);
    }

    @Test void equallyCloseSharedMenuBranchesKeepDiscoveryOrderInsteadOfLexicalIdentityBias() {
        Entry first = menu("z-first", "shared", "공통 메뉴");
        when(catalog.find("z-first")).thenReturn(List.of(first));
        when(catalog.find("a-second")).thenReturn(List.of(menu("a-second", "shared", "공통 메뉴")));
        var result = ranker.rankWithPersonalization(places(place("ordinary", "restaurant", 10), place("z-first", "restaurant", 100),
                place("a-second", "restaurant", 100)), context(1800), unavailable(), compared(selection(first, "기록 근거")));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("z-first", "ordinary", "a-second");
        assertThat(result.policy().comparedMenuRestaurantCount()).isEqualTo(1);
    }

    private static MenuComparisonResponse compared(MenuComparisonResponse.Ranking... choices) {
        return new MenuComparisonResponse("COMPARED", "OPENAI", 5, 5, List.of(choices));
    }
    private static MenuComparisonResponse.Ranking selection(Entry option, String... reasons) {
        return new MenuComparisonResponse.Ranking(OfficialMenuCatalog.comparisonRef(option), List.of(reasons),
                List.of("메뉴명만으로 열량·탄단지·분량·알레르기 안전성을 판단하지 않았어요."), "MENU_NAME");
    }
    private static MealGuidance unavailable() { return new MealGuidance("UNAVAILABLE", "이번 식사 선택", "", List.of(), List.of()); }
    private static MealGuidance balanced() {
        return new MealGuidance("READY", "이번 식사 선택", "한 끼 구성", List.of(new MealDirection("BALANCED_MEAL", "한 끼 구성", "오늘 식사 기록을 참고했어요.")), List.of());
    }
    private static Personalization context(int goal) {
        return new Personalization("READY", TODAY, goal, new BigDecimal("70"), TODAY, new BigDecimal("65"),
                new Today(true, 1, 600L, new BigDecimal("90"), new BigDecimal("15"), new BigDecimal("20"), true, 45L),
                new Recent(TODAY.minusDays(6), TODAY, 7, 3, new BigDecimal("600"), new BigDecimal("90"),
                        new BigDecimal("15"), new BigDecimal("20"), 3, 135), "NONE", List.of(), List.of());
    }
    private static Entry menu(String place, String id, String name) {
        return new Entry(place, id, name, null, "https://menus.example.com/" + id,
                TODAY, TODAY.plusDays(5), null, null, null, null, "UNKNOWN", null);
    }
    private static NearbyRestaurantsResponse places(NearbyRestaurantsResponse.Restaurant... values) {
        return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(values));
    }
    private static NearbyRestaurantsResponse.Restaurant place(String id, String type, long distance) {
        return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic " + id, "Fixture", 37.5, 127, distance,
                "https://maps.google.com/", List.of(), List.of(type));
    }
}
