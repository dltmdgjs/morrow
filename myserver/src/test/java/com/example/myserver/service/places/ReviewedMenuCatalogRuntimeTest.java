package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.MenuRecommendation;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.*;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;

class ReviewedMenuCatalogRuntimeTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));
    @TempDir Path temporary;

    @Test void optionalLocalJsonUsesActualCatalogAndRequiresExactPlaceId() {
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath("dining/example-catalog.json");
        var catalog = new OfficialMenuCatalog(properties, CLOCK);
        assertThat(catalog.find("synthetic-fixture-place")).hasSize(3);
        assertThat(catalog.find("synthetic-fixture-place-other")).isEmpty();
        assertThat(catalog.find("synthetic-fixture-place").get(0).calories()).isEqualByComparingTo("600.5");
        assertThat(catalog.find("synthetic-fixture-place").get(1).portion()).isNull();
    }

    @Test void collisionWithLegacySettingsFailsRatherThanOverwritingEvenWhenJsonSourcesArePending() throws Exception {
        Path pending = temporary.resolve("pending.json");
        Files.writeString(pending, Files.readString(Path.of("dining/example-catalog.json")).replace("\"APPROVED\"", "\"PENDING\""));
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(pending.toString());
        properties.setAllowedSourceHosts(List.of("menus.example.com"));
        properties.setEntries(List.of(new Entry("synthetic-fixture-place", "fixture-full", "Synthetic legacy", "1 legacy portion",
                "https://menus.example.com/legacy", TODAY, TODAY.plusDays(2), 500, null, null, null)));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("충돌");
        properties.setDevelopmentPreviewEnabled(true);
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK, localEnvironment("127.0.0.1")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("충돌");
    }

    @Test void developmentPreviewDefaultsOffAndTwoArgumentConstructorCannotEnableIt() {
        var properties = new OfficialMenuCatalogProperties();
        assertThat(properties.isDevelopmentPreviewEnabled()).isFalse();
        assertThat(new OfficialMenuCatalog(properties, CLOCK).isDevelopmentPreviewEnabled()).isFalse();
        properties.setDevelopmentPreviewEnabled(true);
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("로컬 실행 조건");
    }

    @Test void localProfileAndExactLoopbackAreRequiredBeforeReadingAnyCatalogFile() {
        var properties = new OfficialMenuCatalogProperties(); properties.setDevelopmentPreviewEnabled(true);
        properties.setCatalogPath("this-file-must-not-be-read.json");
        var missingProfile = new MockEnvironment().withProperty("server.address", "127.0.0.1");
        assertInvalidGuard(properties, missingProfile);
        var defaultProfileOnly = new MockEnvironment().withProperty("server.address", "127.0.0.1");
        defaultProfileOnly.setDefaultProfiles("local-dining");
        assertInvalidGuard(properties, defaultProfileOnly);
        var missingAddress = new MockEnvironment(); missingAddress.setActiveProfiles("local-dining");
        assertInvalidGuard(properties, missingAddress);
        assertInvalidGuard(properties, null);
        for (String address : List.of("localhost", "0.0.0.0", "::", "192.168.0.2", "[::1]", " 127.0.0.1", "127.0.0.1 "))
            assertInvalidGuard(properties, localEnvironment(address));
    }

    @Test void mixedProductionOrAnyAdditionalActiveProfileCannotEnableLocalPreview() {
        var properties = new OfficialMenuCatalogProperties(); properties.setDevelopmentPreviewEnabled(true);
        for (String[] profiles : List.of(new String[]{"prod", "local-dining"}, new String[]{"local-dining", "production"},
                new String[]{"local-dining", "dev"}, new String[]{"local-dining", "test"})) {
            var environment = new MockEnvironment().withProperty("server.address", "127.0.0.1"); environment.setActiveProfiles(profiles);
            assertInvalidGuard(properties, environment);
        }
    }

    @Test void guardedPreviewUsesExactBindingsWithoutChangingApprovalAndModeIsAnImmutableSnapshot() throws Exception {
        var properties = pendingProperties();
        assertThat(new OfficialMenuCatalog(properties, CLOCK, localEnvironment("127.0.0.1")).find("synthetic-fixture-place")).isEmpty();
        properties.setDevelopmentPreviewEnabled(true);
        for (String address : List.of("127.0.0.1", "::1")) {
            var catalog = new OfficialMenuCatalog(properties, CLOCK, localEnvironment(address));
            assertThat(catalog.isDevelopmentPreviewEnabled()).isTrue();
            assertThat(catalog.find("synthetic-fixture-place")).hasSize(3).allSatisfy(entry -> assertThat(entry.developmentPreview()).isTrue());
            assertThat(catalog.find("synthetic-fixture-place-other")).isEmpty();
            assertThat(catalog.find("SYNTHETIC-FIXTURE-PLACE")).isEmpty();
            assertThat(ReviewedMenuCatalogReader.read(Path.of(properties.getCatalogPath()), CLOCK).activeEntries()).isEmpty();
            properties.setDevelopmentPreviewEnabled(false);
            assertThat(catalog.isDevelopmentPreviewEnabled()).isTrue();
            assertThat(catalog.find("synthetic-fixture-place")).hasSize(3);
            properties.setDevelopmentPreviewEnabled(true);
        }
    }

    @Test void invalidPreviewGuardFailsSpringStartupWhileDefaultStrictNeedsNoLocalEnvironment() {
        var properties = new OfficialMenuCatalogProperties(); properties.setDevelopmentPreviewEnabled(true);
        new ApplicationContextRunner().withBean(OfficialMenuCatalogProperties.class, () -> properties)
                .withBean(Clock.class, () -> CLOCK).withBean(OfficialMenuCatalog.class)
                .withPropertyValues("server.address=0.0.0.0")
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("local-dining"))
                .run(context -> assertThat(context).hasFailed());
        properties.setDevelopmentPreviewEnabled(false);
        new ApplicationContextRunner().withBean(OfficialMenuCatalogProperties.class, () -> properties)
                .withBean(Clock.class, () -> CLOCK).withBean(OfficialMenuCatalog.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OfficialMenuCatalog.class).isDevelopmentPreviewEnabled()).isFalse();
                });
    }

    @Test void legacyConfigurationCannotImpersonatePreviewProjectionInEitherMode() {
        var entry = new Entry("legacy", "legacy-menu", "Synthetic legacy", "1 portion", "https://menus.example.com/legacy",
                TODAY, TODAY.plusDays(3), new BigDecimal("500"), null, null, null, "KNOWN", null, true);
        var properties = new OfficialMenuCatalogProperties(); properties.setAllowedSourceHosts(List.of("menus.example.com")); properties.setEntries(List.of(entry));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
        properties.setDevelopmentPreviewEnabled(true);
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK, localEnvironment("127.0.0.1"))).isInstanceOf(IllegalArgumentException.class);
        var compatibleEntry = new Entry("legacy", "legacy-menu", "Synthetic legacy", "1 portion", "https://menus.example.com/legacy",
                TODAY, TODAY.plusDays(3), new BigDecimal("500"), null, null, null, "KNOWN", null);
        assertThat(compatibleEntry.developmentPreview()).isFalse();
    }

    @Test void runtimeSharesExpandedPerBranchBoundsAndPreservesLegacyTotalBound() {
        var properties = new OfficialMenuCatalogProperties(); properties.setAllowedSourceHosts(List.of("menus.example.com"));
        properties.setEntries(legacyEntries(200, true));
        assertThat(new OfficialMenuCatalog(properties, CLOCK).find("legacy-place-0")).hasSize(200);
        properties.setEntries(legacyEntries(201, true));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
        properties.setEntries(legacyEntries(500, false));
        assertThat(new OfficialMenuCatalog(properties, CLOCK).find("legacy-place-2")).hasSize(100);
        properties.setEntries(legacyEntries(501, false));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void runtimeCombinedLegacyAndJsonProjectionCannotExceedGlobalBound() throws Exception {
        var menus = IntStream.range(0, 200).mapToObj(index -> new Menu("menu-" + index, "brand", "Synthetic menu " + index, "1 portion", "KNOWN",
                "PER_PORTION", "kcal", "g", new BigDecimal("500"), null, null, null, "source", "source", "VERIFIED", TODAY, TODAY.plusDays(30))).toList();
        var branches = IntStream.range(0, 50).mapToObj(index -> new Branch("branch-" + index, "brand", "Synthetic branch " + index, "exact-place-" + index,
                "source", menus.stream().map(Menu::id).toList(), "VERIFIED", TODAY, TODAY.plusDays(30))).toList();
        var document = new ReviewedMenuCatalogDocument(1, "runtime-bounds.1", List.of("menus.example.com"),
                List.of(new Source("source", "https://menus.example.com/facts", "Synthetic publisher", "v1", "PUBLIC", "APPROVED", TODAY, TODAY.plusDays(30))),
                List.of(new Brand("brand", "Synthetic brand")), menus, branches);
        Path file = temporary.resolve("runtime-bounds.json"); ReviewedMenuCatalogReader.mapper().writeValue(file.toFile(), document);
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(file.toString());
        assertThat(new OfficialMenuCatalog(properties, CLOCK).find("exact-place-49")).hasSize(200);
        properties.setAllowedSourceHosts(List.of("menus.example.com")); properties.setEntries(legacyEntries(1, true));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void legacyDefaultsRemainKnownPortionAndOriginalSourceForSuppliedFacts() throws Exception {
        var entry = new Entry("legacy", "legacy-menu", "Synthetic legacy", "1 original portion", "https://menus.example.com/legacy",
                TODAY, TODAY.plusDays(3), 500, null, new BigDecimal("35"), null);
        assertThat(entry.portionStatus()).isEqualTo("KNOWN");
        assertThat(entry.nutritionSourceUrl()).isEqualTo(entry.sourceUrl());
        assertThat(entry.calories()).isEqualByComparingTo("500");
        assertThat(entry.developmentPreview()).isFalse();
        var response = new MenuRecommendation("legacy-menu", "Synthetic legacy", "1 original portion", 500,
                null, new BigDecimal("35"), null, "PARTIAL", entry.sourceUrl(), TODAY, TODAY.plusDays(3), List.of());
        var json = ReviewedMenuCatalogReader.mapper().valueToTree(response);
        assertThat(json.path("portionStatus").asText()).isEqualTo("KNOWN");
        assertThat(json.path("nutritionSourceUrl").asText()).isEqualTo(entry.sourceUrl());
    }

    @Test void nullableNutritionSourceIsOmittedAndUnknownPortionIsExplicitlyRepresented() {
        var response = new MenuRecommendation("no-facts", "Synthetic menu", null, (BigDecimal) null,
                null, null, null, "UNAVAILABLE", "https://menus.example.com/item", TODAY, TODAY.plusDays(1), List.of(), "UNKNOWN", null);
        var json = ReviewedMenuCatalogReader.mapper().valueToTree(response);
        assertThat(json.has("nutritionSourceUrl")).isFalse();
        assertThat(json.path("portionStatus").asText()).isEqualTo("UNKNOWN");
        assertThat(json.path("portion").isNull()).isTrue();
        assertThat(json.path("calories").isNull()).isTrue();
    }

    private OfficialMenuCatalogProperties pendingProperties() throws Exception {
        Path pending = temporary.resolve("pending.json");
        Files.writeString(pending, Files.readString(Path.of("dining/example-catalog.json")).replace("\"APPROVED\"", "\"PENDING\""));
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(pending.toString()); return properties;
    }
    private static MockEnvironment localEnvironment(String address) {
        var environment = new MockEnvironment().withProperty("server.address", address); environment.setActiveProfiles("local-dining"); return environment;
    }
    private static void assertInvalidGuard(OfficialMenuCatalogProperties properties, MockEnvironment environment) {
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK, environment)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("local-dining").hasMessageNotContaining("자료 파일");
    }
    private static List<Entry> legacyEntries(int count, boolean onePlace) {
        return IntStream.range(0, count).mapToObj(index -> new Entry("legacy-place-" + (onePlace ? 0 : index / 200), "legacy-menu-" + index,
                "Synthetic legacy " + index, "1 portion", "https://menus.example.com/legacy", TODAY, TODAY.plusDays(30), 500, null, null, null)).toList();
    }
}
