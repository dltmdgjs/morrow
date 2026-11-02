package com.daniel.health.morrow;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure source grouping, no browser, account, provider or network. */
public final class RestaurantMenuSourcesTest {
    @Test public void identicalUrlsAreGroupedOncePerRoleWithTheirMenuNamesInDisplayOrder() {
        var first = menu("첫 메뉴", "https://menu.example.invalid/shared", "https://nutrition.example.invalid/shared");
        var second = menu("둘째 메뉴", "https://menu.example.invalid/other", "https://nutrition.example.invalid/shared");
        var third = menu("셋째 메뉴", "https://menu.example.invalid/shared", "https://nutrition.example.invalid/other");
        var result = RestaurantMenuSources.from(Arrays.asList(first, second, third));
        assertEquals(2, result.menu.size()); assertEquals(2, result.nutrition.size());
        assertEquals(Arrays.asList("첫 메뉴", "셋째 메뉴"), result.menu.get(0).menuNames);
        assertEquals(Arrays.asList("첫 메뉴", "둘째 메뉴"), result.nutrition.get(0).menuNames);
        assertEquals("첫 메뉴 · 셋째 메뉴\nmenu.example.invalid", result.menu.get(0).label());
    }

    @Test public void oneUrlCanStillHaveTwoDifferentSourceRoles() {
        var result = RestaurantMenuSources.from(List.of(menu("메뉴", "https://example.invalid/facts", "https://example.invalid/facts")));
        assertEquals(1, result.menu.size()); assertEquals(1, result.nutrition.size());
        assertEquals(result.menu.get(0).url, result.nutrition.get(0).url);
    }

    @Test public void explicitlyMissingNutritionIsNeverReplacedButAbsentLegacyFieldKeepsItsContract() {
        var missing = RestaurantMenuSources.from(List.of(menu("메뉴", "https://example.invalid/menu", null)));
        assertEquals(1, missing.menu.size()); assertTrue(missing.nutrition.isEmpty());
        JsonObject old = json("예전 메뉴", "https://example.invalid/menu", null); old.remove("nutritionSourceUrl");
        var legacy = RestaurantMenuSources.from(List.of(new NearbyRestaurantsActivity.Menu(old)));
        assertEquals(1, legacy.nutrition.size()); assertEquals(legacy.menu.get(0).url, legacy.nutrition.get(0).url);
    }

    @Test public void hiddenMenusCannotAddSourcesOrNamesToTheVisibleFooter() {
        var first = menu("보이는 메뉴", "https://example.invalid/shared", "https://example.invalid/nutrition");
        var hidden = menu("숨은 메뉴", "https://example.invalid/hidden", "https://example.invalid/hidden-nutrition");
        var result = RestaurantMenuSources.from(Arrays.asList(first, first, first, hidden));
        assertEquals(1, result.menu.size()); assertEquals(List.of("보이는 메뉴"), result.menu.get(0).menuNames);
        assertEquals(1, result.nutrition.size());
    }

    @Test public void unsafeEmptyOrCredentialBearingDestinationsNeverBecomeSourceActions() {
        for (String unsafe : Arrays.asList("javascript:alert(1)", "file:///tmp/menu", "http://example.invalid/menu",
                "https://user:password@example.invalid/menu", "https://example.invalid:8443/menu", "")) {
            var result = RestaurantMenuSources.from(List.of(menu("메뉴", unsafe, unsafe)));
            assertTrue(result.menu.isEmpty()); assertTrue(result.nutrition.isEmpty());
        }
        assertTrue(RestaurantMenuSources.from(null).menu.isEmpty());
        assertTrue(RestaurantMenuSources.from(Arrays.asList((NearbyRestaurantsActivity.Menu) null)).nutrition.isEmpty());
    }

    @Test public void groupedSnapshotsAreImmutableAndDoNotFollowLaterInputListChanges() {
        List<NearbyRestaurantsActivity.Menu> input = new ArrayList<>();
        input.add(menu("  메뉴\n  이름  ", "https://example.invalid/facts", null));
        var result = RestaurantMenuSources.from(input); input.clear();
        assertEquals(List.of("메뉴 이름"), result.menu.get(0).menuNames);
        assertThrows(UnsupportedOperationException.class, () -> result.menu.clear());
        assertThrows(UnsupportedOperationException.class, () -> result.menu.get(0).menuNames.add("다른 메뉴"));
    }

    private static NearbyRestaurantsActivity.Menu menu(String name, String source, String nutrition) {
        return new NearbyRestaurantsActivity.Menu(json(name, source, nutrition));
    }
    private static JsonObject json(String name, String source, String nutrition) {
        JsonObject menu = new JsonObject(); menu.addProperty("name", name); menu.addProperty("portion", "1인분");
        menu.addProperty("nutritionStatus", "PARTIAL"); menu.addProperty("protein", 20);
        menu.addProperty("sourceUrl", source);
        if (nutrition == null) menu.add("nutritionSourceUrl", JsonNull.INSTANCE); else menu.addProperty("nutritionSourceUrl", nutrition);
        return menu;
    }
}
