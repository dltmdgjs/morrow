package com.daniel.health.morrow;

import com.daniel.health.morrow.data.MenuSourceLinks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Displayed-menu sources only. Missing nutrition URLs never acquire another source here. */
final class RestaurantMenuSources {
    final List<Source> menu, nutrition;
    private RestaurantMenuSources(List<Source> menu, List<Source> nutrition) {
        this.menu = menu; this.nutrition = nutrition;
    }

    static RestaurantMenuSources from(List<NearbyRestaurantsActivity.Menu> menus) {
        Map<String, LinkedHashSet<String>> menuSources = new LinkedHashMap<>(), nutritionSources = new LinkedHashMap<>();
        if (menus != null) for (int index = 0; index < Math.min(3, menus.size()); index++) {
            NearbyRestaurantsActivity.Menu menu = menus.get(index);
            if (menu == null) continue;
            add(menuSources, menu.sourceUrl, menu.name);
            // Only a missing field uses the model's existing legacy compatibility rule.
            // Explicit null and invalid URLs remain absent, never a menu-URL fallback.
            add(nutritionSources, menu.nutritionSourceUrl, menu.name);
        }
        return new RestaurantMenuSources(freeze(menuSources), freeze(nutritionSources));
    }

    private static void add(Map<String, LinkedHashSet<String>> sources, String candidate, String name) {
        String safe = MenuSourceLinks.safeUrl(candidate);
        if (safe == null) return;
        String label = name == null ? "" : name.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
        sources.computeIfAbsent(safe, ignored -> new LinkedHashSet<>()).add(label);
    }

    private static List<Source> freeze(Map<String, LinkedHashSet<String>> sources) {
        List<Source> values = new ArrayList<>();
        sources.forEach((url, names) -> values.add(new Source(url, new ArrayList<>(names))));
        return Collections.unmodifiableList(values);
    }

    static final class Source {
        final String url;
        final List<String> menuNames;
        private Source(String url, List<String> menuNames) {
            this.url = url; this.menuNames = Collections.unmodifiableList(menuNames);
        }
        String label() { return String.join(" · ", menuNames) + "\n" + MenuSourceLinks.host(url); }
    }
}
