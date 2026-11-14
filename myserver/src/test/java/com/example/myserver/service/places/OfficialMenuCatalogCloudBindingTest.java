package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Brand;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.BrandMenuScope;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.FactsOnlyReview;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Menu;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Source;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

/** Synthetic JSON and explicit environment map only: no host environment, real catalog or providers. */
class OfficialMenuCatalogCloudBindingTest {
    private static final String PREFIX = "app.dining.official-menu-catalog";
    private static final LocalDate DAY = LocalDate.of(2026, 11, 15);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(DAY.atStartOfDay(SEOUL).toInstant(), SEOUL);
    @TempDir Path temporary;

    @Test void actualCloudEnvironmentNamesBindToStrictCatalogAndDoNotMutateTheSource() throws Exception {
        Path file = fixture();
        byte[] before = Files.readAllBytes(file);
        var environment = environment(file, false);
        // A lower-priority setting must not accidentally enable a preview on the cloud host.
        environment.setProperty(PREFIX + ".development-preview-enabled", "true");
        var properties = bind(environment);
        assertThat(properties.getCatalogPath()).isEqualTo(file.toString());
        assertThat(properties.isDevelopmentPreviewEnabled()).isFalse();

        var catalog = new OfficialMenuCatalog(properties, CLOCK, environment);
        assertThat(catalog.isDevelopmentPreviewEnabled()).isFalse();
        assertThat(catalog.find("synthetic-active-place", "합성키친 검증지점"))
                .singleElement().satisfies(menu -> {
                    assertThat(menu.menuId()).isEqualTo("current-menu");
                    assertThat(menu.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY");
                    assertThat(menu.menuScope()).isEqualTo("BRAND_STANDARD");
                    assertThat(menu.developmentPreview()).isFalse();
                });
        assertThat(catalog.find("synthetic-expired-place", "지난키친 검증지점")).isEmpty();
        assertThat(catalog.find("synthetic-other-place", "관계없는 식당")).isEmpty();
        var report = ReviewedMenuCatalogReader.read(file, CLOCK).report();
        assertThat(report.eligibleMenuCount()).isEqualTo(1);
        assertThat(report.expiredMenuCount()).isEqualTo(1);
        assertThat(report.activeBrandMenuScopeCount()).isEqualTo(1);
        assertThat(report.heldBrandMenuScopeReasons()).containsEntry("EXPIRED", 1);
        assertThat(Files.readAllBytes(file)).containsExactly(before);
    }

    @Test void cloudBoundCatalogUsesTheCardMapperWithoutInventingNutritionOrRemovingScopeNotice() throws Exception {
        Path file = fixture();
        var environment = environment(file, false);
        var catalog = new OfficialMenuCatalog(bind(environment), CLOCK, environment);
        var places = new NearbyRestaurantsResponse("SYNTHETIC", "", "POPULARITY", List.of(
                restaurant("synthetic-active-place", "합성키친 검증지점"),
                restaurant("synthetic-expired-place", "지난키친 검증지점")));
        var response = new DiningRecommendationRanker(catalog).rankDiscovery(places, null);
        var active = response.restaurants().stream()
                .filter(card -> card.placeId().equals("synthetic-active-place")).findFirst().orElseThrow();
        assertThat(active.menuAvailability()).isEqualTo("AVAILABLE");
        assertThat(active.menuGuide()).contains("지점 별로 메뉴가 상이할 수 있습니다.");
        assertThat(active.recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.menuId()).isEqualTo("current-menu");
            assertThat(menu.menuScope()).isEqualTo("BRAND_STANDARD");
            assertThat(menu.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(menu.portion()).isNull();
            assertThat(menu.calories()).isNull();
            assertThat(menu.carbohydrate()).isNull();
            assertThat(menu.fat()).isNull();
            assertThat(menu.protein()).isEqualByComparingTo("17.25");
            assertThat(menu.nutritionSourceUrl()).isEqualTo("https://menus.example.com/current-source");
            assertThat(menu.comparisonRef()).isNotBlank();
            assertThat(menu.reasons()).isEmpty();
            assertThat(menu.developmentPreview()).isFalse();
        });
        assertThat(response.restaurants()).filteredOn(card -> card.placeId().equals("synthetic-expired-place"))
                .singleElement().satisfies(card -> assertThat(card.recommendedMenus()).isEmpty());
    }

    @Test void anEnvironmentPreviewOptInCannotBypassTheCloudGuardEvenAtLoopback() throws Exception {
        Path file = fixture();
        var environment = environment(file, true);
        environment.setProperty("server.address", "127.0.0.1");
        var properties = bind(environment);
        assertThat(properties.isDevelopmentPreviewEnabled()).isTrue();
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK, environment))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("local-dining 단독 프로필");
    }

    private static MockEnvironment environment(Path file, boolean preview) {
        var environment = new MockEnvironment().withProperty("server.address", "0.0.0.0");
        environment.setActiveProfiles("ai", "cloud");
        // Boot selects its environment-name mapper using the canonical source name, as in a real process.
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of(
                "APP_DINING_OFFICIALMENUCATALOG_CATALOGPATH", file.toString(),
                "APP_DINING_OFFICIALMENUCATALOG_DEVELOPMENTPREVIEWENABLED", Boolean.toString(preview))));
        return environment;
    }

    private static OfficialMenuCatalogProperties bind(MockEnvironment environment) {
        return Binder.get(environment).bind(PREFIX, Bindable.of(OfficialMenuCatalogProperties.class))
                .orElseThrow(() -> new AssertionError("Synthetic cloud catalog environment failed to bind"));
    }

    private Path fixture() throws Exception {
        var document = new ReviewedMenuCatalogDocument(2, "synthetic-cloud-binding.1", List.of("menus.example.com"),
                List.of(source("current-source", DAY, DAY.plusDays(6)),
                        source("expired-source", DAY.minusDays(10), DAY.minusDays(1))),
                List.of(new Brand("current-brand", "합성키친"), new Brand("expired-brand", "지난키친")),
                List.of(menu("current-menu", "current-brand", "current-source", DAY, DAY.plusDays(6)),
                        menu("expired-menu", "expired-brand", "expired-source", DAY.minusDays(10), DAY.minusDays(1))),
                List.of(), List.of(
                        scope("current-brand", "합성키친", "current-menu", "current-source", DAY, DAY.plusDays(6)),
                        scope("expired-brand", "지난키친", "expired-menu", "expired-source", DAY.minusDays(10), DAY.minusDays(1))));
        Path file = temporary.resolve("synthetic-cloud-catalog.json");
        Files.write(file, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(document));
        return file;
    }

    private static Source source(String id, LocalDate checked, LocalDate expires) {
        return new Source(id, "https://menus.example.com/" + id, "Synthetic publisher", "synthetic-v1", "PUBLIC", "PENDING",
                checked, expires, new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", id + "-review", List.of("MENU_FACTS"),
                        "Synthetic menu facts only; no original prose or images", checked, expires));
    }

    private static Menu menu(String id, String brand, String source, LocalDate checked, LocalDate expires) {
        return new Menu(id, brand, "합성 단백질 메뉴", null, "UNKNOWN", "PER_MENU", "kcal", "g",
                null, null, new BigDecimal("17.25"), null, source, source, "VERIFIED", checked, expires);
    }

    private static BrandMenuScope scope(String brand, String alias, String menu, String source,
            LocalDate checked, LocalDate expires) {
        return new BrandMenuScope(brand + "-standard", brand, List.of(alias), List.of(), List.of(menu), source,
                List.of(), "VERIFIED", checked, expires);
    }

    private static NearbyRestaurantsResponse.Restaurant restaurant(String id, String name) {
        return new NearbyRestaurantsResponse.Restaurant(id, name, "", 0, 0, 0, "https://maps.google.com/", List.of(),
                List.of("restaurant"));
    }
}
