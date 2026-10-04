package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.MenuRecommendation;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
    }

    @Test void legacyDefaultsRemainKnownPortionAndOriginalSourceForSuppliedFacts() throws Exception {
        var entry = new Entry("legacy", "legacy-menu", "Synthetic legacy", "1 original portion", "https://menus.example.com/legacy",
                TODAY, TODAY.plusDays(3), 500, null, new BigDecimal("35"), null);
        assertThat(entry.portionStatus()).isEqualTo("KNOWN");
        assertThat(entry.nutritionSourceUrl()).isEqualTo(entry.sourceUrl());
        assertThat(entry.calories()).isEqualByComparingTo("500");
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
}
