package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.MenuRecommendation;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.MealGuidance;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.RecommendationPolicy;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.RestaurantRecommendation;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Own-source product comparisons. Literal brand lookup never invents facts or confirms branch sales. */
@Component
public class DiningRecommendationRanker {
    private static final int DISTANCE_BAND_METERS = 250;
    private static final int REVIEW_PRIOR_COUNT = 20;
    private static final double REVIEW_PRIOR_RATING = 4.0;
    private static final Map<String, String> TYPE_LABELS = Map.ofEntries(
            Map.entry("korean_restaurant", "한식"), Map.entry("japanese_restaurant", "일식"),
            Map.entry("chinese_restaurant", "중식"), Map.entry("vegetarian_restaurant", "채식"),
            Map.entry("vegan_restaurant", "비건"), Map.entry("salad_shop", "샐러드"),
            Map.entry("sandwich_shop", "샌드위치"), Map.entry("fast_food_restaurant", "패스트푸드"),
            Map.entry("pizza_restaurant", "피자"), Map.entry("seafood_restaurant", "해산물"), Map.entry("cafe", "카페"),
            Map.entry("mediterranean_restaurant", "지중해식"), Map.entry("steak_house", "스테이크"), Map.entry("barbecue_restaurant", "바비큐"));
    private final OfficialMenuCatalog catalog;

    public DiningRecommendationRanker(OfficialMenuCatalog catalog) { this.catalog = catalog; }

    /** Match a separate own-data meal direction to transient Google categories, never nutrient scores. */
    public NearbyRecommendationsResponse rankWithMealGuidance(NearbyRestaurantsResponse places, Personalization context, MealGuidance guidance) {
        return rankWithMealGuidance(places, context, guidance, GooglePlacesClient.MAX_RECOMMENDATION_CANDIDATES);
    }

    /**
     * Apply an upstream validated own-record/menu selection locally. The model never sees these
     * restaurant identities. Re-resolve each menu against its reviewed applicability scope before publishing;
     * missing nutrition stays unknown and never produces a numerical restaurant health score.
     */
    public NearbyRecommendationsResponse rankWithPersonalization(NearbyRestaurantsResponse places,
            Personalization context, MealGuidance guidance, MenuComparisonResponse comparison) {
        if (comparison == null || !"COMPARED".equals(comparison.status()) || comparison.rankings() == null
                || comparison.rankings().isEmpty()) {
            return withComparison(rankWithMealGuidance(places, context, guidance), comparison);
        }
        // A supplemental search can bring the eventual selected branch after the original top 20.
        var all = rankWithMealGuidance(places, context, guidance, GooglePlacesClient.MAX_RECOMMENDATION_CANDIDATES * 2);
        Map<String, MenuComparisonResponse.Ranking> selections = new LinkedHashMap<>();
        for (var selection : comparison.rankings()) {
            if (selection != null && selection.comparisonRef() != null)
                selections.putIfAbsent(selection.comparisonRef(), selection);
        }
        Map<String, List<Entry>> branchMenus = new LinkedHashMap<>();
        List<RestaurantRecommendation> refreshedCards = new ArrayList<>();
        for (var card : all.restaurants()) {
            // Catalog filtering also checks its current clock, including expiry during provider I/O.
            var currentMenus = OfficialMenuCatalog.menusFor(catalog, card.placeId(), card.name()).stream()
                    .filter(menu -> card.placeId().equals(menu.placeId())
                            && !context.asOfDate().isBefore(menu.checkedAt())
                            && !context.asOfDate().isAfter(menu.expiresAt()))
                    .sorted(Comparator.comparing(Entry::menuId)).toList();
            branchMenus.put(card.placeId(), currentMenus.stream().filter(menu -> !menu.developmentPreview()).toList());
            // Revalidate unselected cards too: source expiry must not leak through the fallback tail.
            refreshedCards.add(refreshDiscoveryCard(card, currentMenus));
        }
        Map<String, RestaurantRecommendation> promoted = new LinkedHashMap<>();
        LinkedHashSet<String> validRefs = new LinkedHashSet<>();
        for (var selection : selections.values()) {
            // Shared franchise facts must not promote every linked branch. Pick one closest valid
            // branch per selected menu; equal distances keep the existing discovery order.
            var card = refreshedCards.stream().filter(value -> branchMenus.get(value.placeId()).stream()
                    .anyMatch(menu -> selection.comparisonRef().equals(OfficialMenuCatalog.comparisonRef(menu))))
                    .min(Comparator.comparingLong(RestaurantRecommendation::distanceMeters)).orElse(null);
            if (card == null) continue;
            validRefs.add(selection.comparisonRef());
            if (promoted.containsKey(card.placeId())) continue;
            var menus = branchMenus.get(card.placeId());
            List<Entry> selectedMenus = new ArrayList<>();
            for (String ref : selections.keySet()) {
                menus.stream().filter(menu -> ref.equals(OfficialMenuCatalog.comparisonRef(menu)))
                        .forEach(menu -> { if (!selectedMenus.contains(menu)) selectedMenus.add(menu); });
            }
            menus.stream().filter(menu -> !selectedMenus.contains(menu)).forEach(selectedMenus::add);
            promoted.put(card.placeId(), new RestaurantRecommendation(card.placeId(), card.name(), card.address(),
                    card.latitude(), card.longitude(), card.distanceMeters(), card.googleMapsUri(), card.attributions(),
                    card.types(), card.typeHints(), "AVAILABLE", card.menuGuide(),
                    selectedMenus.stream().limit(3).map(DiningRecommendationRanker::discoveryMenu).toList(),
                    card.rating(), card.userRatingCount(), card.photos(), "RECORD_MENU_GUIDANCE",
                    recommendationExplanation(selection), "RECORD_MENU_GUIDANCE", card.orderingTips()));
        }
        if (promoted.isEmpty()) return withComparison(rankWithMealGuidance(places, context, guidance),
                MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", comparison.inputMenuCount()));
        var ordered = new ArrayList<>(promoted.values());
        refreshedCards.stream().filter(card -> !promoted.containsKey(card.placeId())).forEach(ordered::add);
        List<RestaurantRecommendation> published = ordered.stream().limit(GooglePlacesClient.MAX_RECOMMENDATION_CANDIDATES).toList();
        var publishedRefs = published.stream().flatMap(card -> card.recommendedMenus().stream())
                .map(MenuRecommendation::comparisonRef).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        var effective = new MenuComparisonResponse(comparison.status(), comparison.provider(), comparison.inputMenuCount(),
                comparison.comparedMenuCount(), selections.values().stream()
                        .filter(selection -> validRefs.contains(selection.comparisonRef()) && publishedRefs.contains(selection.comparisonRef())).toList());
        List<String> criteria = List.of(
                "목표·식사·운동 기록과 확인된 메뉴를 함께 살펴본 선택지를 먼저 보여드려요. 식당의 건강 점수 순위는 아니에요.",
                "같은 확인 메뉴 정보가 연결된 식당은 가장 가까운 한 곳만 우선하고, 다른 식당도 일반 탐색에 남겨요. 지점별 판매 메뉴는 다를 수 있어요.",
                "영양정보가 없는 확인 메뉴도 메뉴명 기준으로 비교하며, 미공개 영양값·재료·조리법은 만들어내지 않아요.",
                "개인화 선택 뒤의 식당은 기존 식사 방향·거리·평점 탐색 순서를 유지하고, 메뉴 미확인 식당도 살펴볼 수 있어요.",
                "메뉴 출처·적용 범위·유효기간을 다시 확인한 뒤 최대 20곳을 표시해요. 매장의 현재 판매 여부는 확인해 주세요.",
                "Google 식당·사진·리뷰·현재 위치는 메뉴 비교 AI에 보내거나 캐시하지 않아요.");
        int verifiedCount = (int) published.stream().filter(card -> card.recommendedMenus().stream().anyMatch(menu -> !menu.developmentPreview())).count();
        int comparedCount = (int) published.stream().filter(card -> "RECORD_MENU_GUIDANCE".equals(card.recommendationBasis())).count();
        return new NearbyRecommendationsResponse(all.provider(), all.attribution(), "PERSONALIZED_MENU_CHOICES", context,
                published, new RecommendationPolicy("5.0", criteria, verifiedCount, comparedCount), guidance, effective);
    }

    private static NearbyRecommendationsResponse withComparison(NearbyRecommendationsResponse response, MenuComparisonResponse comparison) {
        return new NearbyRecommendationsResponse(response.provider(), response.attribution(), response.ranking(), response.personalization(),
                response.restaurants(), response.policy(), response.mealGuidance(), comparison);
    }

    private static List<String> recommendationExplanation(MenuComparisonResponse.Ranking selection) {
        if (selection.explanation() == null) return selection.reasons();
        var reasons = new ArrayList<String>();
        reasons.add(selection.explanation().summary());
        reasons.addAll(selection.explanation().tradeoffs());
        return List.copyOf(reasons);
    }

    private static RestaurantRecommendation refreshDiscoveryCard(RestaurantRecommendation card, List<Entry> current) {
        List<MenuRecommendation> menus = current.stream().limit(3).map(DiningRecommendationRanker::discoveryMenu).toList();
        boolean expired = !card.recommendedMenus().isEmpty() && menus.isEmpty();
        boolean typeGuidance = "TYPE_GUIDANCE".equals(card.recommendationBasis());
        String basis = expired && !typeGuidance ? "GENERAL_DISCOVERY" : card.recommendationBasis();
        String tier = expired && !typeGuidance ? "DISCOVERY_ONLY" : card.recommendationTier();
        List<String> reasons = expired && !typeGuidance
                ? List.of("선택한 반경 안에서 찾은 식당이에요. 사진·거리·평점을 참고해 살펴보세요.") : card.recommendationReasons();
        return new RestaurantRecommendation(card.placeId(), card.name(), card.address(), card.latitude(), card.longitude(),
                card.distanceMeters(), card.googleMapsUri(), card.attributions(), card.types(), card.typeHints(),
                menus.isEmpty() ? "UNAVAILABLE" : "AVAILABLE", menus.isEmpty() ? "" : scopeGuide(menus, card.menuGuide()), menus,
                card.rating(), card.userRatingCount(), card.photos(), tier, reasons, basis, card.orderingTips());
    }

    private NearbyRecommendationsResponse rankWithMealGuidance(NearbyRestaurantsResponse places, Personalization context, MealGuidance guidance,
            int candidateLimit) {
        List<String> relatedTypes = MealGuidanceService.searchTypes(guidance);
        List<NearbyRestaurantsResponse.Restaurant> ordered = places.restaurants();
        boolean hasRelated = ordered.stream().anyMatch(place -> matchesTypes(place.types(), relatedTypes));
        if (hasRelated) {
            boolean compareRatings = ordered.stream().anyMatch(place -> hasReviewEvidence(place.rating(), place.userRatingCount()));
            Comparator<NearbyRestaurantsResponse.Restaurant> comparator = Comparator
                    .comparingLong((NearbyRestaurantsResponse.Restaurant place) -> compareRatings ? place.distanceMeters() / DISTANCE_BAND_METERS : place.distanceMeters())
                    .thenComparingDouble(place -> compareRatings ? -confidenceAdjustedRating(place.rating(), place.userRatingCount()) : 0d)
                    .thenComparingInt(place -> compareRatings && hasReviewEvidence(place.rating(), place.userRatingCount()) ? -place.userRatingCount() : 0)
                    .thenComparingLong(NearbyRestaurantsResponse.Restaurant::distanceMeters)
                    .thenComparing(NearbyRestaurantsResponse.Restaurant::placeId);
            List<NearbyRestaurantsResponse.Restaurant> related = ordered.stream().filter(place -> matchesTypes(place.types(), relatedTypes)).sorted(comparator).toList();
            List<NearbyRestaurantsResponse.Restaurant> ordinary = ordered.stream().filter(place -> !matchesTypes(place.types(), relatedTypes)).sorted(comparator).toList();
            List<NearbyRestaurantsResponse.Restaurant> merged = new ArrayList<>();
            merged.addAll(mixTypes(related, List.of())); merged.addAll(mixTypes(ordinary, merged)); ordered = List.copyOf(merged);
        }
        // Select the final 20 only AFTER type prioritization, retaining related rows from the one supplemental search.
        var discovery = rankDiscovery(new NearbyRestaurantsResponse(places.provider(), places.attribution(), places.ranking(), ordered), context, candidateLimit);
        if (!"READY".equals(guidance.status())) return new NearbyRecommendationsResponse(discovery.provider(), discovery.attribution(),
                discovery.ranking(), context, discovery.restaurants(), discovery.policy(), guidance);
        List<RestaurantRecommendation> cards = new ArrayList<>();
        for (var card : discovery.restaurants()) {
            var direction = guidance.directions().stream().filter(value -> matchesTypes(card.types(), MealGuidanceDirections.ALL.get(value.id()).searchTypes())).findFirst().orElse(null);
            boolean verifiedMenu = card.recommendedMenus().stream().anyMatch(menu -> !menu.developmentPreview());
            String basis = direction != null ? "TYPE_GUIDANCE" : verifiedMenu ? "VERIFIED_MENU" : "GENERAL_DISCOVERY";
            List<String> reasons = direction == null ? List.of(verifiedMenu ? "공식 출처가 확인된 메뉴를 함께 살펴볼 수 있어요."
                    : "선택한 반경 안에서 찾은 식당이에요. 사진·거리·평점을 참고해 살펴보세요.")
                    : List.of(direction.title() + " 방향으로 살펴볼 식당 유형이에요. " + direction.reason(),
                            "Google 업종 분류를 연결했어요. 실제 메뉴·영양정보나 건강 적합성의 근거는 아니에요.");
            cards.add(new RestaurantRecommendation(card.placeId(), card.name(), card.address(), card.latitude(), card.longitude(),
                    card.distanceMeters(), card.googleMapsUri(), card.attributions(), card.types(), card.typeHints(), card.menuAvailability(),
                    card.recommendedMenus().isEmpty() ? "" : card.menuGuide(), card.recommendedMenus(), card.rating(), card.userRatingCount(),
                    card.photos(), direction != null ? "TYPE_GUIDANCE" : card.recommendationTier(), reasons, basis,
                    direction == null ? List.of() : MealGuidanceDirections.ALL.get(direction.id()).orderingTips()));
        }
        List<String> criteria = List.of("내 목표와 기록에서 고른 식사 방향에 관련된 Google 식당 유형을 먼저 보여드려요. 건강 점수 순위는 아니에요.",
                "메뉴 비교에 동의했고 확인된 메뉴 범위가 2개 미만이면 샐러드·샌드위치·패스트푸드 유형으로 후보를 한 번 더 찾아요. 그렇지 않고 관련 유형이 3곳 미만이면 관련 유형을 추가로 찾아요. 같은 위치·반경에서 Google 검색은 최대 두 번이에요.",
                "같은 그룹에서는 250m 거리 구간과 평가 수를 반영한 평점·거리를 비교하고, 가능하면 같은 유형이 세 번 연속 나오지 않도록 섞어요.",
                "미확인 업종도 일반 탐색으로 남겨요. 실제 메뉴와 미공개 영양값을 만들어내지 않아요.",
                "Google 식당·사진·리뷰·현재 위치는 식사 방향 AI에 보내거나 캐시하지 않아요.");
        return new NearbyRecommendationsResponse(discovery.provider(), discovery.attribution(), hasRelated ? "MEAL_GUIDANCE_TYPES" : "POPULARITY",
                context, List.copyOf(cards), new RecommendationPolicy("4.0", criteria, discovery.policy().verifiedMenuRestaurantCount(), 0), guidance);
    }

    private static boolean matchesTypes(List<String> types, List<String> related) {
        return types != null && types.stream().anyMatch(related::contains);
    }
    private static double confidenceAdjustedRating(Double rating, Integer count) {
        if (!hasReviewEvidence(rating, count)) return REVIEW_PRIOR_RATING;
        return (count.doubleValue() * rating + REVIEW_PRIOR_COUNT * REVIEW_PRIOR_RATING) / (count.doubleValue() + REVIEW_PRIOR_COUNT);
    }
    private static List<NearbyRestaurantsResponse.Restaurant> mixTypes(List<NearbyRestaurantsResponse.Restaurant> sorted,
            List<NearbyRestaurantsResponse.Restaurant> prefix) {
        List<NearbyRestaurantsResponse.Restaurant> remaining = new ArrayList<>(sorted), result = new ArrayList<>();
        String previous = ""; int consecutive = 0;
        for (int index = prefix.size() - 1; index >= 0; index--) {
            String type = primaryType(prefix.get(index));
            if (consecutive == 0) previous = type;
            if (!previous.equals(type)) break;
            consecutive++;
        }
        while (!remaining.isEmpty()) {
            int selected = 0;
            if (consecutive >= 2 && primaryType(remaining.get(0)).equals(previous)) {
                for (int index = 1; index < remaining.size(); index++) {
                    if (!primaryType(remaining.get(index)).equals(previous)) { selected = index; break; }
                }
            }
            var place = remaining.remove(selected); String type = primaryType(place);
            consecutive = type.equals(previous) ? consecutive + 1 : 1; previous = type; result.add(place);
        }
        return List.copyOf(result);
    }
    private static String primaryType(NearbyRestaurantsResponse.Restaurant place) {
        if (place.types() == null) return "restaurant";
        String guidanceType = place.types().stream().filter(MealGuidanceDirections.allowedTypes()::contains).findFirst().orElse(null);
        if (guidanceType != null) return guidanceType;
        return place.types().stream().filter(type -> !SetHolder.GENERAL_TYPES.contains(type)).findFirst().orElse("restaurant");
    }
    private static final class SetHolder {
        private static final java.util.Set<String> GENERAL_TYPES = java.util.Set.of("restaurant", "food", "point_of_interest", "establishment");
    }

    /**
     * Discovery preserves Google's returned popularity order. Menu facts are attached locally;
     * personalized menu comparison is an explicit, separate action, never a restaurant health score.
     */
    public NearbyRecommendationsResponse rankDiscovery(NearbyRestaurantsResponse places, Personalization context) {
        return rankDiscovery(places, context, GooglePlacesClient.MAX_RECOMMENDATION_CANDIDATES);
    }

    private NearbyRecommendationsResponse rankDiscovery(NearbyRestaurantsResponse places, Personalization context, int candidateLimit) {
        List<RestaurantRecommendation> restaurants = new ArrayList<>();
        boolean anyPreview = false;
        for (var place : places.restaurants().stream().limit(candidateLimit).toList()) {
            List<MenuRecommendation> menus = OfficialMenuCatalog.menusFor(catalog, place.placeId(), place.name()).stream()
                    .sorted(Comparator.comparing(Entry::menuId)).limit(3)
                    .map(DiningRecommendationRanker::discoveryMenu).toList();
            boolean preview = menus.stream().anyMatch(MenuRecommendation::developmentPreview);
            anyPreview |= preview;
            List<String> types = place.types() == null ? List.of() : List.copyOf(place.types());
            List<String> hints = types.stream().filter(TYPE_LABELS::containsKey)
                    .map(type -> "Google에 " + TYPE_LABELS.get(type) + " 유형으로 분류되어 있어요. 메뉴와 영양정보의 근거는 아니에요.")
                    .distinct().limit(3).toList();
            List<String> reasons = new ArrayList<>();
            reasons.add("선택한 반경 안에서 Google이 인기순으로 반환한 식당이에요. 실제 이동 거리는 직선거리와 다를 수 있어요.");
            reasons.add(menus.isEmpty() ? "메뉴가 아직 확인되지 않아 식당 정보만 보여드려요."
                    : preview ? "개발용 메뉴 미리보기예요. 자료 사용 검토가 아직 끝나지 않았어요."
                    : "공식 출처가 확인된 메뉴를 함께 보여드려요. 목표와 기록 비교는 메뉴를 선택한 뒤 확인해 주세요.");
            restaurants.add(new RestaurantRecommendation(place.placeId(), place.name(), place.address(),
                    place.latitude(), place.longitude(), place.distanceMeters(), place.googleMapsUri(), place.attributions(),
                    types, hints, menus.isEmpty() ? "UNAVAILABLE" : "AVAILABLE",
                    menus.isEmpty() ? "확인된 메뉴가 아직 없어요. 식당의 공식 메뉴를 확인해 주세요."
                            : preview ? "개발용 · 사용 검토 중인 브랜드 표준 메뉴예요. 매장의 현재 판매 여부는 확인해 주세요."
                            : scopeGuide(menus, "공식 메뉴 정보예요. 제공량·확인일과 매장의 현재 판매 여부를 함께 확인해 주세요."),
                    menus, validRating(place.rating()) ? place.rating() : null,
                    place.userRatingCount() != null && place.userRatingCount() >= 0 ? place.userRatingCount() : null,
                    place.photos() == null ? List.of() : List.copyOf(place.photos()),
                    menus.isEmpty() ? "DISCOVERY_ONLY" : "VERIFIED_MENU_AVAILABLE", List.copyOf(reasons)));
        }
        List<String> criteria = new ArrayList<>();
        criteria.add("선택한 반경 안에서 Google 인기순 검색 결과를 최대 20곳까지 가져와 반환 순서를 유지해요. 반경 내 모든 식당을 조회한 결과는 아니에요.");
        criteria.add("식당 순서는 건강 점수나 목표·기록 기반 적합도 순위가 아니에요. 평점·사진·업종으로 영양정보를 추정하지 않아요.");
        criteria.add("정확한 지점 자료를 먼저 연결하고, 없으면 별도 검수된 브랜드 공식 표준 메뉴를 참고해요. 지점 별로 메뉴가 상이할 수 있습니다. 미공개 영양값은 비워 둬요. 표시 메뉴 순서는 개인화 순위가 아니에요.");
        criteria.add("목표·기록과의 메뉴 비교는 별도 요청으로 진행해요. Google 식당 정보는 메뉴 비교 AI에 보내지 않아요.");
        if (anyPreview) criteria.add("개발용 미리보기에는 자료 사용 검토 중인 공식 사실이 포함돼요. 공개 서비스 사용 승인을 의미하지 않아요.");
        int menuRestaurantCount = (int) restaurants.stream().filter(place -> !place.recommendedMenus().isEmpty()).count();
        return new NearbyRecommendationsResponse(places.provider(), places.attribution(), "POPULARITY", context,
                List.copyOf(restaurants), new RecommendationPolicy("3.0", List.copyOf(criteria), menuRestaurantCount, 0));
    }

    private static MenuRecommendation discoveryMenu(Entry menu) {
        List<String> reasons = new ArrayList<>();
        if (menu.developmentPreview()) reasons.add("개발용 · 사용 검토 중인 자료예요. 운영용으로 승인된 메뉴 비교가 아니에요.");
        reasons.add("KNOWN".equals(menu.portionStatus())
                ? "공식 출처의 '" + menu.portion() + "' 기준 정보예요. 미공개 영양값은 추정하지 않아요."
                : "공식 메뉴는 확인됐지만 제공량은 공개되지 않았어요. 미공개 분량이나 영양값은 추정하지 않아요.");
        reasons.add("표시 순서는 목표나 기록과의 적합도 순위가 아니에요. 매장의 현재 판매 여부는 확인해 주세요.");
        boolean complete = menu.calories() != null && menu.carbohydrate() != null && menu.protein() != null && menu.fat() != null;
        boolean anyNutrition = menu.calories() != null || menu.carbohydrate() != null || menu.protein() != null || menu.fat() != null;
        return new MenuRecommendation(menu.menuId(), menu.name(), menu.portion(), menu.calories(), menu.carbohydrate(),
                menu.protein(), menu.fat(), complete ? "SOURCE_REPORTED" : anyNutrition ? "PARTIAL" : "UNAVAILABLE",
                menu.sourceUrl(), menu.checkedAt(), menu.expiresAt(), factOnlyReasons(menu) ? List.of() : List.copyOf(reasons), menu.portionStatus(),
                menu.nutritionSourceUrl(), menu.developmentPreview(), OfficialMenuCatalog.comparisonRef(menu), menu.useBasis(), menu.menuScope(), menu.brandId());
    }

    private static boolean factOnlyReasons(Entry menu) {
        return "PUBLIC_FACTS_ONLY".equals(menu.useBasis()) || "BRAND_STANDARD".equals(menu.menuScope());
    }

    private static String scopeGuide(List<MenuRecommendation> menus, String branchGuide) {
        return menus.stream().anyMatch(menu -> "BRAND_STANDARD".equals(menu.menuScope()))
                ? "브랜드 공식 표준 메뉴 · 지점 별로 메뉴가 상이할 수 있습니다." : branchGuide;
    }

    public NearbyRecommendationsResponse rank(NearbyRestaurantsResponse places, Personalization context) {
        List<RankedRestaurant> ranked = new ArrayList<>();
        for (var place : places.restaurants()) {
            List<RankedMenu> menus = OfficialMenuCatalog.menusFor(catalog, place.placeId(), place.name()).stream().map(menu -> compare(menu, context))
                    .sorted(Comparator.comparing((RankedMenu menu) -> menu.score() == null)
                            .thenComparing(menu -> menu.score() == null ? Double.POSITIVE_INFINITY : menu.score())
                            .thenComparing(menu -> menu.response().menuId())).toList();
            List<String> types = place.types() == null ? List.of() : List.copyOf(place.types());
            List<String> hints = types.stream().filter(TYPE_LABELS::containsKey).map(type -> "Google에 " + TYPE_LABELS.get(type)
                    + " 유형으로 분류되어 있어요. 실제 메뉴·조리법·제공량은 식당에서 확인해 주세요.").distinct().limit(3).toList();
            if (!hints.isEmpty()) {
                hints = new ArrayList<>(hints);
                hints.add("업종 분류는 건강식 인증이나 메뉴·영양정보의 근거가 아니에요.");
            }
            Double menuScore = menus.isEmpty() ? null : menus.get(0).score();
            boolean preview = menus.stream().anyMatch(menu -> menu.response().developmentPreview());
            String tier = menuScore != null ? "VERIFIED_MENU_MATCH" : menus.isEmpty() ? "DISCOVERY_ONLY" : "VERIFIED_MENU_AVAILABLE";
            RestaurantRecommendation restaurant = new RestaurantRecommendation(place.placeId(), place.name(), place.address(),
                    place.latitude(), place.longitude(), place.distanceMeters(), place.googleMapsUri(), place.attributions(),
                    types, List.copyOf(hints), menus.isEmpty() ? "UNAVAILABLE" : "AVAILABLE",
                    menus.isEmpty() ? "메뉴 출처가 아직 확인되지 않았어요. 식당의 공식 메뉴를 확인하면 음식과 영양 정보를 함께 비교할 수 있어요."
                            : preview ? "개발용 메뉴 미리보기예요. 자료 사용 검토 중이며 공개 서비스에 승인된 자료가 아니에요. 현재 판매 여부는 식당에서 확인해 주세요."
                            : scopeGuide(menus.stream().map(RankedMenu::response).toList(),
                                    "공식 출처와 해당 식당을 확인한 메뉴예요. 제공량·확인일과 현재 판매 여부를 함께 확인해 주세요."),
                    menus.stream().limit(3).map(RankedMenu::response).toList(), validRating(place.rating()) ? place.rating() : null,
                    place.userRatingCount() != null && place.userRatingCount() >= 0 ? place.userRatingCount() : null,
                    place.photos() == null ? List.of() : List.copyOf(place.photos()), tier,
                    restaurantReasons(place, menus, context, tier));
            ranked.add(new RankedRestaurant(restaurant, menuScore));
        }
        boolean personalized = ranked.stream().anyMatch(item -> item.score() != null);
        boolean ratingComparison = ranked.stream().anyMatch(item -> hasReviewEvidence(item.response()));
        ranked.sort(Comparator.comparing((RankedRestaurant item) -> personalized && item.score() == null)
                .thenComparing(item -> personalized && item.score() != null ? item.score() : 0d)
                .thenComparingLong(item -> ratingComparison ? item.response().distanceMeters() / DISTANCE_BAND_METERS : item.response().distanceMeters())
                .thenComparingDouble(item -> ratingComparison ? -confidenceAdjustedRating(item.response()) : 0d)
                .thenComparingInt(item -> ratingComparison && hasReviewEvidence(item.response()) ? -item.response().userRatingCount() : 0)
                .thenComparingLong(item -> item.response().distanceMeters())
                .thenComparing(item -> item.response().placeId()));
        int verifiedCount = (int) ranked.stream().filter(item -> !item.response().recommendedMenus().isEmpty()).count();
        int comparedCount = (int) ranked.stream().filter(item -> item.score() != null).count();
        List<String> criteria = new ArrayList<>();
        if (ranked.stream().anyMatch(item -> item.response().recommendedMenus().stream().anyMatch(MenuRecommendation::developmentPreview))) {
            criteria.add("개발용 미리보기에는 자료 사용 검토 중인 공식 사실이 포함돼요. 공개 서비스 활성화나 사용 승인 완료를 의미하지 않아요.");
        }
        if (personalized) {
            criteria.add("공식 메뉴의 열량을 저장 목표의 1/3과 비교한 뒤, 비교 가능한 기록과 공식 탄단지 구성 차이를 참고해요.");
            criteria.add("비교 가능한 메뉴가 먼저예요. 공식 영양값이 없는 메뉴와 미확인 메뉴에는 건강 순위를 부여하지 않아요.");
        }
        if (ratingComparison) {
            criteria.add((personalized ? "메뉴 비교가 같은 경우 " : "") + "비슷한 거리(250m 구간) 안에서는 평가 수를 반영한 Google 평점을 참고하고, 이어 평가 수·실제 거리를 비교해요.");
            criteria.add("평점은 4.0점·20개 평가의 중립 기준과 실제 평가를 함께 계산해, 소수의 높은 평점이 과대 반영되지 않게 해요.");
        } else criteria.add((personalized ? "메뉴 비교가 같은 경우 " : "") + "평가 수가 확인된 평점이 없어 실제 거리가 가까운 순으로 비교해요.");
        criteria.add("평점·사진·업종은 메뉴의 영양이나 건강 적합성을 판단하는 근거로 쓰지 않아요.");
        criteria.add("음식 기록이 없는 날을 0으로 계산하거나 운동 열량을 식사 목표에 더하지 않아요.");
        return new NearbyRecommendationsResponse(places.provider(), places.attribution(),
                personalized ? "PERSONALIZED_MENU_REFERENCE" : ratingComparison ? "DISCOVERY_BALANCED" : "DISTANCE", context,
                ranked.stream().map(RankedRestaurant::response).toList(),
                new RecommendationPolicy("2.0", List.copyOf(criteria), verifiedCount, comparedCount));
    }

    private static RankedMenu compare(Entry menu, Personalization context) {
        List<String> reasons = new ArrayList<>();
        if (menu.developmentPreview()) reasons.add("개발용 · 사용 검토 중인 자료예요. 운영용으로 승인된 추천이 아니에요.");
        boolean knownPortion = "KNOWN".equals(menu.portionStatus());
        reasons.add(knownPortion ? "공식 출처의 '" + menu.portion() + "' 기준 정보예요. 미공개 영양값은 추정하지 않아요."
                : "공식 메뉴는 확인됐지만 제공량은 공개되지 않았어요. 영양값을 실제 한 끼의 제공량 기준으로 비교하지 않아요.");
        boolean complete = menu.calories() != null && menu.carbohydrate() != null && menu.protein() != null && menu.fat() != null;
        boolean anyNutrition = menu.calories() != null || menu.carbohydrate() != null || menu.protein() != null || menu.fat() != null;
        Double score = null;
        if (usableGoal(context) && menu.calories() != null && knownPortion) {
            double reference = context.dailyCalorieGoal() / 3.0;
            score = Math.abs(menu.calories().doubleValue() - reference) / reference;
            reasons.add("저장된 일일 목표 " + context.dailyCalorieGoal() + " kcal의 1/3과 메뉴 열량의 차이를 비교했어요. 한 끼 권장량이나 섭취 제한이 아니에요.");
            double[] observed = observedMacros(context);
            if (observed != null && complete && PersonalDiningContextService.positiveMacroEnergy(menu.carbohydrate(), menu.protein(), menu.fat())) {
                double menuEnergy = macroEnergy(menu.carbohydrate(), menu.protein(), menu.fat());
                double combinedEnergy = observed[0] + menuEnergy;
                double carbohydrateShare = (observed[1] * 4 + menu.carbohydrate().doubleValue() * 4) / combinedEnergy;
                double proteinShare = (observed[2] * 4 + menu.protein().doubleValue() * 4) / combinedEnergy;
                double fatShare = (observed[3] * 9 + menu.fat().doubleValue() * 9) / combinedEnergy;
                score += (Math.abs(carbohydrateShare - 0.50) + Math.abs(proteinShare - 0.20) + Math.abs(fatShare - 0.30)) / 2;
                reasons.add(("TODAY_RECORDS".equals(context.proteinComparisonBasis()) ? "오늘 입력한 기록" : "최근 7일 중 기록한 날의 평균 구성")
                        + "과 이 메뉴의 탄단지 구성을 함께 비교했어요. 50:20:30 에너지 비율은 제품의 비교 참고값이며 부족 여부 판단이 아니에요.");
            } else if (observed != null) {
                // Unknown nutrition must not obtain a better score by having a missing penalty.
                score += 1;
                reasons.add("영양 정보가 일부 없거나 비교 가능한 영양 에너지가 없어 기록과의 탄단지 구성 비교는 하지 않았어요.");
            }
        } else reasons.add("저장 목표, 공식 열량 또는 제공량 기준이 확인되지 않아 개인화 순위 비교 없이 공식 메뉴 정보만 보여드려요.");
        return new RankedMenu(new MenuRecommendation(menu.menuId(), menu.name(), menu.portion(), menu.calories(),
                menu.carbohydrate(), menu.protein(), menu.fat(), complete ? "SOURCE_REPORTED" : anyNutrition ? "PARTIAL" : "UNAVAILABLE",
                menu.sourceUrl(), menu.checkedAt(), menu.expiresAt(), factOnlyReasons(menu) ? List.of() : List.copyOf(reasons), menu.portionStatus(), menu.nutritionSourceUrl(),
                menu.developmentPreview(), null, menu.useBasis(), menu.menuScope(), menu.brandId()), score);
    }

    private static double[] observedMacros(Personalization context) {
        BigDecimal carbohydrate, protein, fat;
        if ("TODAY_RECORDS".equals(context.proteinComparisonBasis()) && context.today().foodRecorded() && context.today().foodRecordCount() > 0) {
            carbohydrate = context.today().carbohydrate(); protein = context.today().protein(); fat = context.today().fat();
        } else if ("RECENT_RECORDED_DAYS".equals(context.proteinComparisonBasis()) && context.recent().foodRecordedDays() >= 3) {
            carbohydrate = context.recent().averageCarbohydratePerRecordedDay(); protein = context.recent().averageProteinPerRecordedDay(); fat = context.recent().averageFatPerRecordedDay();
        } else return null;
        return PersonalDiningContextService.positiveMacroEnergy(carbohydrate, protein, fat)
                ? new double[]{macroEnergy(carbohydrate, protein, fat), carbohydrate.doubleValue(), protein.doubleValue(), fat.doubleValue()} : null;
    }

    private static boolean usableGoal(Personalization context) {
        return "READY".equals(context.status()) && context.dailyCalorieGoal() != null
                && context.dailyCalorieGoal() >= 1200 && context.dailyCalorieGoal() <= 5000;
    }

    private static List<String> restaurantReasons(NearbyRestaurantsResponse.Restaurant place, List<RankedMenu> menus,
            Personalization context, String tier) {
        if ("DISCOVERY_ONLY".equals(tier)) return discoveryReasons(place, context);
        List<String> reasons = new ArrayList<>();
        if (menus.stream().anyMatch(menu -> menu.response().developmentPreview()))
            reasons.add("개발용 메뉴 미리보기예요. 공식 자료의 사용 검토가 아직 끝나지 않았어요.");
        if ("VERIFIED_MENU_MATCH".equals(tier)) {
            reasons.add("공식 열량이 확인된 '" + menus.get(0).response().name() + "'를 하루 목표 " + context.dailyCalorieGoal() + " kcal 기준으로 비교했어요.");
        } else if ("VERIFIED_MENU_AVAILABLE".equals(tier)) {
            reasons.add(usableGoal(context) ? "공식 메뉴는 확인됐지만 열량 또는 제공량 기준이 없어 공개된 메뉴 정보만 참고해 주세요."
                    : "공식 메뉴는 확인됐어요. 저장 목표 확인이 필요해 개인화 순위 대신 메뉴명과 제공량을 보여드려요.");
        }
        if (context.today().foodRecorded()) {
            String protein = context.today().protein() == null ? "" : " · 단백질 " + decimalLabel(context.today().protein()) + " g";
            reasons.add(context.today().calories() == null ? "오늘 음식 기록은 있지만 열량 정보가 확인되지 않았어요. 기록 유무와 미확인 영양값을 구분했어요."
                    : "오늘 기록 " + context.today().calories() + " kcal" + protein + ". 입력된 기록만 참고했어요.");
            if (context.dailyCalorieGoal() != null && context.today().calories() != null && context.today().calories() >= context.dailyCalorieGoal())
                reasons.add("오늘 기록이 목표 이상이어도 끼니 생략이나 운동 열량 상쇄 기준으로 사용하지 않아요.");
        } else if ("RECENT_RECORDED_DAYS".equals(context.proteinComparisonBasis()) && context.recent().foodRecordedDays() >= 3) {
            reasons.add("오늘 음식 기록은 없고 최근 7일 중 " + context.recent().foodRecordedDays() + "일의 기록 평균을 참고했어요. 무기록일은 제외했어요.");
        } else reasons.add("오늘 음식 기록이 없어 섭취량을 0으로 계산하지 않았어요.");
        reasons.add("현재 위치에서 직선거리 " + Math.max(0, place.distanceMeters()) + "m예요. 실제 이동 거리는 다를 수 있어요.");
        if (hasReviewEvidence(place.rating(), place.userRatingCount())) {
            reasons.add("Google 평점 " + String.format(Locale.ROOT, "%.1f", place.rating()) + "/5 · " + place.userRatingCount() + "개 평가. 비슷한 거리 안에서는 평가 수도 함께 참고했어요.");
        } else if (validRating(place.rating())) {
            reasons.add("Google 평점 " + String.format(Locale.ROOT, "%.1f", place.rating()) + "/5. 평가 수가 확인되지 않아 평점 순위 비교에는 쓰지 않았어요.");
        }
        return List.copyOf(reasons);
    }

    /** Keep the first two card-visible reasons useful: practical choice first, personal record context second. */
    private static List<String> discoveryReasons(NearbyRestaurantsResponse.Restaurant place, Personalization context) {
        List<String> reasons = new ArrayList<>();
        String distance = "현재 위치에서 직선거리 " + Math.max(0, place.distanceMeters()) + "m";
        if (hasReviewEvidence(place.rating(), place.userRatingCount())) {
            reasons.add(distance + " · Google 평점 " + String.format(Locale.ROOT, "%.1f", place.rating()) + "/5(" + place.userRatingCount()
                    + "개 평가). 비슷한 거리 안에서 평가 수도 함께 참고했어요.");
        } else if (validRating(place.rating())) {
            reasons.add(distance + " · Google 평점 " + String.format(Locale.ROOT, "%.1f", place.rating())
                    + "/5. 평가 수가 확인되지 않아 평점 순위 비교에는 쓰지 않았어요.");
        } else reasons.add(distance + "라 가까운 거리의 식당 탐색 결과에 포함했어요. 실제 이동 거리는 다를 수 있어요.");

        String record;
        if (context.today().foodRecorded()) {
            String protein = context.today().protein() == null ? "" : " · 단백질 " + decimalLabel(context.today().protein()) + " g";
            record = context.today().calories() == null ? "오늘 음식 기록은 있지만 열량 정보가 확인되지 않았어요."
                    : "오늘 기록 " + context.today().calories() + " kcal" + protein + ".";
        } else if ("RECENT_RECORDED_DAYS".equals(context.proteinComparisonBasis()) && context.recent().foodRecordedDays() >= 3) {
            record = "오늘 음식 기록은 없고 최근 7일 중 " + context.recent().foodRecordedDays() + "일의 기록 평균을 참고했어요. 무기록일은 제외했어요.";
        } else record = "오늘 음식 기록이 없어 섭취량을 0으로 계산하지 않았어요.";
        String goal = context.dailyCalorieGoal() == null ? "" : " 저장 목표는 하루 " + context.dailyCalorieGoal() + " kcal예요.";
        reasons.add(record + goal + " 메뉴 영양이 확인되기 전에는 목표와의 적합도를 판단하지 않아요.");
        reasons.add("확인된 메뉴가 없어 음식·영양 추천이 아닌 식당 탐색 결과예요.");
        if (context.dailyCalorieGoal() != null && context.today().foodRecorded() && context.today().calories() != null
                && context.today().calories() >= context.dailyCalorieGoal())
            reasons.add("오늘 기록이 목표 이상이어도 끼니 생략이나 운동 열량 상쇄 기준으로 사용하지 않아요.");
        if (hasReviewEvidence(place.rating(), place.userRatingCount())) reasons.add("직선거리 기준이라 실제 이동 거리는 다를 수 있어요.");
        return List.copyOf(reasons);
    }

    private static String decimalLabel(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }

    private static boolean validRating(Double rating) { return rating != null && Double.isFinite(rating) && rating >= 1 && rating <= 5; }

    private static boolean hasReviewEvidence(Double rating, Integer count) { return validRating(rating) && count != null && count > 0; }

    private static boolean hasReviewEvidence(RestaurantRecommendation place) { return hasReviewEvidence(place.rating(), place.userRatingCount()); }

    private static double confidenceAdjustedRating(RestaurantRecommendation place) {
        // Unknown ratings use a neutral prior only; they are never displayed as a made-up rating.
        if (!hasReviewEvidence(place)) return REVIEW_PRIOR_RATING;
        double reviews = place.userRatingCount().doubleValue();
        return (reviews * place.rating() + REVIEW_PRIOR_COUNT * REVIEW_PRIOR_RATING) / (reviews + REVIEW_PRIOR_COUNT);
    }

    private static double macroEnergy(BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
        return carbohydrate.add(protein).doubleValue() * 4 + fat.doubleValue() * 9;
    }
    private record RankedMenu(MenuRecommendation response, Double score) {}
    private record RankedRestaurant(RestaurantRecommendation response, Double score) {}
}
