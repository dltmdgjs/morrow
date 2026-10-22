package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Fully synthetic, offline source/identity checks. No production files, DB, GPS or provider calls. */
class BrandStandardMenuCatalogTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 22);
    private static final Clock CLOCK = Clock.fixed(DAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
    @TempDir Path temporary;
    private int sequence;

    @Test void optionalSchemaTwoScopesProjectStandardFactsWithoutAnyBranchClaimAndLeaveExactLookupUnchanged() throws Exception {
        var document = document();
        Path file = write(document); byte[] original = Files.readAllBytes(file);
        var read = ReviewedMenuCatalogReader.read(file, CLOCK);
        assertThat(read.activeEntries()).isEmpty();
        assertThat(read.report().activeBranchCount()).isZero();
        assertThat(read.report().activePlaceMenuEntryCount()).isZero();
        assertThat(read.report().collectedBrandMenuScopeCount()).isEqualTo(1);
        assertThat(read.report().activeBrandMenuScopeCount()).isEqualTo(1);
        assertThat(read.report().activeBrandMenuEntryCount()).isEqualTo(2);
        var catalog = catalog(file, CLOCK);
        assertThat(catalog.find("unknown-place")).isEmpty();
        assertThat(catalog.find("unknown-place", "샐러디 상봉점")).hasSize(2).allSatisfy(menu -> {
            assertThat(menu.placeId()).isEqualTo("unknown-place");
            assertThat(menu.menuScope()).isEqualTo("BRAND_STANDARD");
            assertThat(menu.brandId()).isEqualTo("brand");
            assertThat(menu.developmentPreview()).isFalse();
        });
        assertThat(Files.readAllBytes(file)).containsExactly(original);
    }

    @Test void exactReviewedBranchTakesPrecedenceOverBrandFallbackAndKeepsOldReference() throws Exception {
        var base = document();
        var branch = new Branch("exact", "brand", "Synthetic branch", "exact-place", "scope", List.of("meal"), "VERIFIED", DAY, DAY.plusDays(30));
        var withBranch = new ReviewedMenuCatalogDocument(2, base.catalogVersion(), base.allowedSourceHosts(), base.sources(), base.brands(), base.menus(), List.of(branch), base.brandMenuScopes());
        var catalog = catalog(write(withBranch), CLOCK);
        var exact = catalog.find("exact-place");
        assertThat(exact).hasSize(1);
        assertThat(catalog.find("exact-place", "샐러디 다른지점")).containsExactlyElementsOf(exact);
        assertThat(exact.get(0).menuScope()).isEqualTo("BRANCH_REVIEWED");
        assertThat(exact.get(0).brandId()).isEqualTo("brand");
        var standard = catalog.find("other-place", "샐러디 다른지점").stream().filter(menu -> menu.menuId().equals("meal")).findFirst().orElseThrow();
        assertThat(OfficialMenuCatalog.comparisonRef(standard)).isEqualTo(OfficialMenuCatalog.comparisonRef(exact.get(0)));
        assertThat(catalog.comparisonEntries(List.of(OfficialMenuCatalog.comparisonRef(standard))).values()).singleElement()
                .satisfies(menu -> assertThat(menu.menuScope()).isEqualTo("BRAND_STANDARD"));
    }

    @Test void aliasMatchingIsAnchoredNormalizedAndRequiresExplicitBoundary() throws Exception {
        var catalog = catalog(write(document()), CLOCK);
        for (String accepted : List.of("샐러디", "샐러디 상봉점", "  SALADY   Sangbong  ", "ＳＡＬＡＤＹ 상봉점", "샐러디(상봉점)", "샐러디-상봉점", "샐러디 [상봉점]"))
            assertThat(catalog.find("some-place", accepted)).as(accepted).hasSize(2);
        for (String rejected : Arrays.asList(null, "", "오늘의 샐러디 상봉점", "샐러디쉬", "샐러디공릉점", "SALADYish", "샐러디.example", "샐러디\u200b 상봉점", "샐러디\n상봉점"))
            assertThat(catalog.find("some-place", rejected)).as(rejected).isEmpty();
        assertThat(catalog.find("not/a/place", "샐러디 상봉점")).isEmpty();
    }

    @Test void excludedSubBrandsAreRejectedBeforePositiveAliasMatching() throws Exception {
        var catalog = catalog(write(document()), CLOCK);
        for (String rejected : List.of("샐러디키친 상봉점", "샐러디 앤 샌드위치 상봉점", "샐러디&샌드위치", "SALADY KITCHEN Sangbong", "ＳＡＬＡＤＹ ＫＩＴＣＨＥＮ Sangbong"))
            assertThat(catalog.find("some-place", rejected)).as(rejected).isEmpty();
    }

    @Test void apostrophesAreCanonicalizedNotRemovedAndNormalizedDuplicatesFail() throws Exception {
        var base = document();
        var scope = scope("standard", "brand", List.of("McDonald's", "McDonalds", "MOM'S TOUCH", "MOMS TOUCH"), "VERIFIED", "scope", List.of("meal"));
        var catalog = catalog(write(withScopes(base, List.of(scope))), CLOCK);
        for (String name : List.of("ＭｃＤｏｎａｌｄ’ｓ 상봉점", "MCDONALDS Sangbong", "Mom’s Touch 상봉점", "MOMS TOUCH Sangbong"))
            assertThat(catalog.find("place", name)).hasSize(1);
        var duplicate = scope("standard", "brand", List.of("McDonald's", "McDonald’s"), "VERIFIED", "scope", List.of("meal"));
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(duplicate))), CLOCK))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate normalized brand alias");
    }

    @Test void duplicateAliasesAcrossScopesAndAmbiguousLongerMatchesFailClosed() throws Exception {
        var base = document();
        var duplicate = scope("other", "other", List.of("salady"), "VERIFIED", "scope", List.of("other-meal"));
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(base.brandMenuScopes().get(0), duplicate))), CLOCK))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate normalized brand alias");
        var longer = scope("other", "other", List.of("샐러디 플러스"), "PENDING", "scope", List.of("other-meal"));
        var catalog = catalog(write(withScopes(base, List.of(base.brandMenuScopes().get(0), longer))), CLOCK);
        assertThat(catalog.find("place", "샐러디 플러스 상봉점")).isEmpty();
        assertThat(catalog.find("place", "샐러디 상봉점")).hasSize(2);
    }

    @Test void scopeSourceMustBeIndependentlyApprovedForMenuFactsAndEverySupportingSourceIsRequired() throws Exception {
        var base = document();
        for (String target : List.of("scope", "support", "sale")) {
            var sources = base.sources().stream().map(source -> target.equals(source.id()) ? pending(source.id(), List.of("BRANCH_FACTS")) : source).toList();
            var draft = withSources(base, sources);
            assertThat(ReviewedMenuCatalogReader.read(write(draft), CLOCK).report().activeBrandMenuEntryCount()).as(target).isZero();
            assertThat(ReviewedMenuCatalogReader.readForDevelopmentPreview(write(draft), CLOCK).report().activeBrandMenuEntryCount()).as(target).isZero();
        }
        var factual = withSources(base, base.sources().stream().map(source -> pending(source.id(), List.of("MENU_FACTS"))).toList());
        var read = ReviewedMenuCatalogReader.read(write(factual), CLOCK);
        assertThat(read.report().factsOnlyActiveBrandMenuEntryCount()).isEqualTo(2);
        assertThat(read.report().approvedSourceCount()).isZero();
        assertThat(catalog(write(factual), CLOCK).find("place", "샐러디 상봉점")).allSatisfy(menu -> {
            assertThat(menu.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY"); assertThat(menu.developmentPreview()).isFalse();
        });
    }

    @Test void blockedRestrictedUnknownSourcesCannotBeBypassedByFactsReview() throws Exception {
        var base = document();
        for (String state : List.of("BLOCKED", "RESTRICTED", "UNKNOWN")) {
            Source original = pending("scope", List.of("MENU_FACTS"));
            Source forbidden = new Source(original.id(), original.url(), original.publisher(), original.publicationVersion(),
                    "BLOCKED".equals(state) ? "PUBLIC" : state, "BLOCKED".equals(state) ? "BLOCKED" : "PENDING", DAY, DAY.plusDays(30), original.factsOnlyReview());
            var draft = withSources(base, base.sources().stream().map(source -> source.id().equals("scope") ? forbidden : source).toList());
            assertThat(catalog(write(draft), CLOCK).find("place", "샐러디 상봉점")).as(state).isEmpty();
            assertThat(ReviewedMenuCatalogReader.readForDevelopmentPreview(write(draft), CLOCK).report().activeBrandMenuEntryCount()).isZero();
        }
    }

    @Test void scopeMenuAndFactReviewExpiryEachRemoveStandardMenusIncludingAfterLoad() throws Exception {
        var base = document();
        var expired = new BrandMenuScope("standard", "brand", List.of("샐러디"), List.of(), List.of("meal"), "scope", List.of("support"),
                "VERIFIED", DAY.minusDays(2), DAY.minusDays(1));
        var read = ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(expired))), CLOCK);
        assertThat(read.report().heldBrandMenuScopeReasons()).containsEntry("EXPIRED", 1);
        var source = pending("scope", List.of("MENU_FACTS"));
        var expiredReview = new Source(source.id(), source.url(), source.publisher(), source.publicationVersion(), "PUBLIC", "PENDING", DAY, DAY.plusDays(30),
                new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Synthetic facts review", DAY.minusDays(2), DAY.minusDays(1)));
        assertThat(ReviewedMenuCatalogReader.read(write(withSources(base, base.sources().stream().map(value -> value.id().equals("scope") ? expiredReview : value).toList())), CLOCK)
                .report().heldBrandMenuScopeReasons()).containsEntry("FACT_REVIEW_EXPIRED", 1);
        var clock = new MutableClock(CLOCK.instant());
        var catalog = catalog(write(base), clock);
        var menu = catalog.find("place", "샐러디 상봉점").get(0);
        String ref = OfficialMenuCatalog.comparisonRef(menu);
        clock.now = CLOCK.instant().plus(Duration.ofDays(31));
        assertThat(catalog.find("place", "샐러디 상봉점")).isEmpty();
        assertThat(catalog.comparisonEntries(List.of(ref))).isEmpty();
    }

    @Test void pendingScopeMenuAndInvalidCrossBrandReferencesNeverBecomeActive() throws Exception {
        var base = document();
        var pendingScope = scope("standard", "brand", List.of("샐러디"), "PENDING", "scope", List.of("meal"));
        assertThat(ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(pendingScope))), CLOCK).report().heldBrandMenuScopeReasons())
                .containsEntry("BRAND_SCOPE_UNVERIFIED", 1);
        var cross = scope("standard", "brand", List.of("샐러디"), "VERIFIED", "scope", List.of("other-meal"));
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(cross))), CLOCK))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cross-brand standard menu reference");
        Menu first = base.menus().get(0);
        var pendingMenu = new Menu(first.id(), first.brandId(), first.name(), first.portion(), first.portionStatus(), first.nutritionBasis(),
                first.calorieUnit(), first.macronutrientUnit(), first.calories(), first.carbohydrate(), first.protein(), first.fat(),
                first.sourceId(), first.nutritionSourceId(), "PENDING", first.checkedAt(), first.expiresAt());
        var document = new ReviewedMenuCatalogDocument(2, base.catalogVersion(), base.allowedSourceHosts(), base.sources(), base.brands(),
                List.of(pendingMenu, base.menus().get(1), base.menus().get(2)), base.branches(), base.brandMenuScopes());
        assertThat(catalog(write(document), CLOCK).find("place", "샐러디 상봉점")).extracting(OfficialMenuCatalogProperties.Entry::menuId).containsExactly("partial");
    }

    @Test void newFieldRequiresSchemaTwoAndUnknownContentRemainsRejected() throws Exception {
        var base = document();
        var oldSchema = new ReviewedMenuCatalogDocument(1, base.catalogVersion(), base.allowedSourceHosts(), base.sources(), base.brands(), base.menus(), base.branches(), List.of());
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(write(oldSchema), CLOCK)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("schemaVersion 2");
        var node = ReviewedMenuCatalogReader.mapper().valueToTree(base);
        ((com.fasterxml.jackson.databind.node.ObjectNode) node.path("brandMenuScopes").get(0)).put("originalDescription", "Do not ship original prose");
        Path file = temporary.resolve("unknown.json"); Files.write(file, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(node));
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(file, CLOCK)).isInstanceOf(IllegalArgumentException.class);
        var legacy = new ReviewedMenuCatalogDocument(1, "old-compatible", base.allowedSourceHosts(), base.sources(), base.brands(), base.menus(), List.of());
        assertThat(ReviewedMenuCatalogReader.read(write(legacy), CLOCK).report().collectedBrandMenuScopeCount()).isZero();
    }

    @Test void malformedAliasReferencesDuplicatesAndDatesAreRejectedOffline() throws Exception {
        var base = document();
        for (BrandMenuScope invalid : List.of(
                scope("standard", "brand", List.of(), "VERIFIED", "scope", List.of("meal")),
                scope("standard", "brand", List.of("샐러디", " 샐러디 "), "VERIFIED", "scope", List.of("meal")),
                scope("standard", "brand", List.of("a"), "VERIFIED", "scope", List.of("meal")),
                scope("standard", "brand", List.of("샐러디"), "VERIFIED", "missing", List.of("meal")),
                scope("standard", "brand", List.of("샐러디"), "VERIFIED", "scope", List.of("meal", "meal")),
                new BrandMenuScope("standard", "brand", List.of("샐러디"), List.of(), List.of("meal"), "scope", List.of("missing"), "VERIFIED", DAY, DAY.plusDays(30)),
                new BrandMenuScope("standard", "brand", List.of("샐러디"), List.of(), List.of("meal"), "scope", List.of(), "VERIFIED", DAY, DAY.plusDays(31)))) {
            assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(write(withScopes(base, List.of(invalid))), CLOCK)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void fallbackResponseShowsScopeBrandAndWarningButNoOriginalProseOrInventedValues() throws Exception {
        var catalog = catalog(write(document()), CLOCK);
        var ranker = new DiningRecommendationRanker(catalog);
        var result = ranker.rankDiscovery(places("SECRET_GOOGLE_NAME", "샐러디 상봉점"), context());
        var card = result.restaurants().get(0);
        assertThat(card.menuGuide()).contains("브랜드 공식 표준 메뉴", "지점 별로 메뉴가 상이할 수 있습니다.");
        assertThat(card.recommendedMenus()).hasSize(2).allSatisfy(menu -> {
            assertThat(menu.menuScope()).isEqualTo("BRAND_STANDARD"); assertThat(menu.brandId()).isEqualTo("brand");
            assertThat(menu.reasons()).isEmpty(); assertThat(menu.comparisonRef()).isNotBlank();
        });
        var partial = card.recommendedMenus().stream().filter(menu -> menu.menuId().equals("partial")).findFirst().orElseThrow();
        assertThat(partial.portion()).isNull(); assertThat(partial.calories()).isNull(); assertThat(partial.carbohydrate()).isNull();
        assertThat(partial.fat()).isNull(); assertThat(partial.protein()).isEqualByComparingTo("8");
    }

    @Test void automaticComparisonSendsOnlyOwnMenuFactsAndUncertaintyEnumThenPromotesOneClosestBranch() throws Exception {
        var catalog = catalog(write(document()), CLOCK);
        var model = mock(MenuComparisonGenerator.class);
        when(model.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}");
        try (var service = new ComparisonHandle(new AutomaticMenuPersonalizationService(catalog, model, new ObjectMapper(), CLOCK, true, Duration.ofSeconds(1)))) {
            var places = new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                    restaurant("SECRET_GOOGLE_FAR", "샐러디 Far", 900), restaurant("ordinary", "Ordinary", 10), restaurant("SECRET_GOOGLE_NEAR", "샐러디 Near", 100)));
            var comparison = service.value().compare(98123L, 2, context(), places);
            assertThat(comparison.status()).isEqualTo("COMPARED");
            assertThat(comparison.inputMenuCount()).isEqualTo(2);
            assertThat(comparison.rankings().get(0).limitations()).anyMatch(value -> value.contains("지점 별로 메뉴가 상이할 수 있습니다."));
            var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class); verify(model).generate(capture.capture());
            String payload = new ObjectMapper().writeValueAsString(capture.getValue());
            assertThat(payload).contains("BRAND_STANDARD", "Synthetic official meal", "지점 별로 메뉴가 상이할 수 있습니다.")
                    .doesNotContain("SECRET_GOOGLE", "샐러디 Far", "샐러디 Near", "latitude", "longitude", "placeId", "98123", "sourceUrl", "publisher", "photos", "review");
            assertThat(capture.getValue().menus()).hasSize(2);
            var ranker = new DiningRecommendationRanker(catalog);
            var response = ranker.rankWithPersonalization(places, context(), new MealGuidance("UNAVAILABLE", "", "", List.of(), List.of()), comparison);
            assertThat(response.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("SECRET_GOOGLE_NEAR", "SECRET_GOOGLE_FAR", "ordinary");
            assertThat(response.policy().comparedMenuRestaurantCount()).isEqualTo(1);
            assertThat(response.restaurants().get(0).recommendedMenus()).allMatch(menu -> "BRAND_STANDARD".equals(menu.menuScope()));
        }
    }

    @Test void validatorReportsSeparateBrandCoverageDeterministicallyAndVersionRollbackUsesOriginalBytes() throws Exception {
        Path file = write(document()); byte[] original = Files.readAllBytes(file);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertThat(MenuCatalogValidationCommand.execute(new String[]{file.toString(), "--as-of", DAY.toString()}, new PrintStream(bytes))).isZero();
        var report = new ObjectMapper().readTree(bytes.toString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(report.path("activeBrandMenuEntryCount").asInt()).isEqualTo(2);
        assertThat(report.path("activePlaceMenuEntryCount").asInt()).isZero();
        assertThat(ReviewedMenuCatalogReader.read(file, CLOCK)).isEqualTo(ReviewedMenuCatalogReader.read(file, CLOCK));
        var base = document();
        Path old = write(new ReviewedMenuCatalogDocument(1, "previous", base.allowedSourceHosts(), base.sources(), base.brands(), base.menus(), List.of()));
        assertThat(catalog(old, CLOCK).find("place", "샐러디 상봉점")).isEmpty();
        assertThat(catalog(file, CLOCK).find("place", "샐러디 상봉점")).hasSize(2);
        assertThat(Files.readAllBytes(file)).containsExactly(original);
    }

    private Path write(ReviewedMenuCatalogDocument document) throws Exception {
        Path path = temporary.resolve("catalog-" + sequence++ + ".json");
        Files.write(path, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(document)); return path;
    }
    private static OfficialMenuCatalog catalog(Path path, Clock clock) {
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(path.toString());
        return new OfficialMenuCatalog(properties, clock);
    }
    private static ReviewedMenuCatalogDocument document() {
        return new ReviewedMenuCatalogDocument(2, "synthetic-standard.1", List.of("menus.example.com"),
                List.of(approved("sale"), approved("scope"), approved("support")), List.of(new Brand("brand", "Synthetic Brand"), new Brand("other", "Other Brand")),
                List.of(menu("meal", "brand", "Synthetic official meal", false), menu("partial", "brand", "Synthetic partial meal", true), menu("other-meal", "other", "Other meal", true)),
                List.of(), List.of(scope("standard", "brand", List.of("샐러디", "SALADY"), "VERIFIED", "scope", List.of("meal", "partial"))));
    }
    private static Source approved(String id) { return new Source(id, "https://menus.example.com/" + id, "Synthetic publisher", "synthetic.1", "PUBLIC", "APPROVED", DAY, DAY.plusDays(30)); }
    private static Source pending(String id, List<String> roles) {
        return new Source(id, "https://menus.example.com/" + id, "Synthetic publisher", "synthetic.1", "PUBLIC", "PENDING", DAY, DAY.plusDays(30),
                new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review-" + id, roles, "Synthetic facts-only review", DAY, DAY.plusDays(30)));
    }
    private static Menu menu(String id, String brandId, String name, boolean partial) {
        return new Menu(id, brandId, name, partial ? null : "150 g", partial ? "UNKNOWN" : "KNOWN", partial ? "PER_MENU" : "PER_PORTION", "kcal", "g",
                partial ? null : new BigDecimal("300"), partial ? null : new BigDecimal("30"), new BigDecimal(partial ? "8" : "20"), partial ? null : new BigDecimal("10"),
                "sale", "sale", "VERIFIED", DAY, DAY.plusDays(30));
    }
    private static BrandMenuScope scope(String id, String brandId, List<String> aliases, String status, String source, List<String> menuIds) {
        return new BrandMenuScope(id, brandId, aliases, List.of("샐러디키친", "샐러디 앤 샌드위치", "샐러디&샌드위치", "SALADY KITCHEN"),
                menuIds, source, List.of("support"), status, DAY, DAY.plusDays(30));
    }
    private static ReviewedMenuCatalogDocument withScopes(ReviewedMenuCatalogDocument source, List<BrandMenuScope> scopes) {
        return new ReviewedMenuCatalogDocument(source.schemaVersion(), source.catalogVersion(), source.allowedSourceHosts(), source.sources(), source.brands(), source.menus(), source.branches(), scopes);
    }
    private static ReviewedMenuCatalogDocument withSources(ReviewedMenuCatalogDocument source, List<Source> sources) {
        return new ReviewedMenuCatalogDocument(source.schemaVersion(), source.catalogVersion(), source.allowedSourceHosts(), sources, source.brands(), source.menus(), source.branches(), source.brandMenuScopes());
    }
    private static Personalization context() {
        var base = AutomaticMenuPersonalizationServiceTest.context("계란", true);
        return new Personalization(base.status(), DAY, base.dailyCalorieGoal(), base.latestWeight(), DAY, base.goalWeight(), base.today(), base.recent(),
                base.proteinComparisonBasis(), base.guidance(), base.limitations(), base.diningRecordContext());
    }
    private static NearbyRestaurantsResponse places(String id, String name) { return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(restaurant(id, name, 100))); }
    private static NearbyRestaurantsResponse.Restaurant restaurant(String id, String name, long meters) {
        return new NearbyRestaurantsResponse.Restaurant(id, name, "SECRET_ADDRESS", 37.5, 127, meters, "https://maps.google.com/", List.of(), List.of("restaurant"));
    }
    private record ComparisonHandle(AutomaticMenuPersonalizationService value) implements AutoCloseable { @Override public void close() { value.close(); } }
    private static class MutableClock extends Clock {
        Instant now; MutableClock(Instant now) { this.now = now; }
        @Override public ZoneId getZone() { return ZoneId.of("Asia/Seoul"); }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
