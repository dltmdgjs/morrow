package com.example.myserver.service.places;

import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class OfficialMenuCatalogTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 29);
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul"));

    @Test void defaultProductionCatalogIsEmpty() {
        assertThat(new OfficialMenuCatalog(new OfficialMenuCatalogProperties(), CLOCK).find("any-place")).isEmpty();
    }
    @Test void matchesOnlyExactPlaceIdAndKeepsUnknownNutritionNull() {
        var catalog = catalog(entry("exact-place", "menu", "https://menus.example.com/item", TODAY, TODAY.plusDays(1), null));
        assertThat(catalog.find("exact-place")).singleElement().satisfies(menu -> {
            assertThat(menu.calories()).isNull(); assertThat(menu.protein()).isNull();
        });
        assertThat(catalog.find("exact-place-branch")).isEmpty();
        assertThat(catalog.find("EXACT-PLACE")).isEmpty();
    }
    @Test void expiredEntriesAreUnavailableRatherThanSilentlyRevalidated() {
        var catalog = catalog(entry("exact-place", "menu", "https://menus.example.com/item", TODAY.minusDays(4), TODAY.minusDays(1), 500));
        assertThat(catalog.find("exact-place")).isEmpty();
    }
    @Test void rejectsFutureVerificationAndInvalidExpiry() {
        assertThatThrownBy(() -> catalog(entry("p", "m", "https://menus.example.com/item", TODAY.plusDays(1), TODAY.plusDays(2), 500))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog(entry("p", "m", "https://menus.example.com/item", TODAY, TODAY.minusDays(1), 500))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void rejectsUntrustedOrUnsafeSourcesWithoutAnyNetworkFetch() {
        for (String source : List.of("http://menus.example.com/a", "https://other.example.com/a", "https://menus.example.com.evil.example/a",
                "https://person@menus.example.com/a", "https://menus.example.com:8443/a", "https://127.0.0.1/a", "file:///etc/passwd")) {
            assertThatThrownBy(() -> catalog(entry("p", "m", source, TODAY, TODAY.plusDays(1), 500))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsMissingProvenancePortionAndDuplicateMenuIdentity() {
        Entry missingPortion = new Entry("p", "m", "Synthetic fixture", null, "https://menus.example.com/a", TODAY, TODAY.plusDays(1), 500, null, null, null);
        assertThatThrownBy(() -> catalog(missingPortion)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog(entry("p", "m", "https://menus.example.com/a", null, TODAY, 500))).isInstanceOf(IllegalArgumentException.class);
        Entry same = entry("p", "m", "https://menus.example.com/a", TODAY, TODAY.plusDays(1), 500);
        var properties = properties(List.of(same, same));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void suppliedNutritionMustBeNonNegativeAndBoundedButPartialValuesAreAllowed() {
        assertThat(catalog(entry("p", "m", "https://menus.example.com/a", TODAY, TODAY.plusDays(1), 0)).find("p")).hasSize(1);
        assertThatThrownBy(() -> catalog(entry("p", "m", "https://menus.example.com/a", TODAY, TODAY.plusDays(1), -1))).isInstanceOf(IllegalArgumentException.class);
        Entry bad = new Entry("p", "m", "Synthetic", "1 serving", "https://menus.example.com/a", TODAY, TODAY.plusDays(1), 500, null, new BigDecimal("-1"), null);
        assertThatThrownBy(() -> catalog(bad)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void privateIpAndWildcardAllowlistEntriesAreRejected() {
        for (String host : List.of("localhost", "127.0.0.1", "service.local", "metadata.internal", "*.example.com")) {
            var properties = new OfficialMenuCatalogProperties(); properties.setAllowedSourceHosts(List.of(host));
            assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    private OfficialMenuCatalog catalog(Entry entry) { return new OfficialMenuCatalog(properties(List.of(entry)), CLOCK); }
    private static OfficialMenuCatalogProperties properties(List<Entry> entries) {
        var properties = new OfficialMenuCatalogProperties(); properties.setAllowedSourceHosts(List.of("menus.example.com")); properties.setEntries(entries); return properties;
    }
    private static Entry entry(String place, String menu, String url, LocalDate checked, LocalDate expiry, Integer calories) {
        return new Entry(place, menu, "Synthetic official fixture", "1 fixture serving", url, checked, expiry, calories, null, null, null);
    }
}
