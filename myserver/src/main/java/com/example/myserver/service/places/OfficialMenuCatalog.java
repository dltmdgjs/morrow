package com.example.myserver.service.places;

import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** No network client: health data and location can never leave through this adapter. */
@Component
public class OfficialMenuCatalog {
    private final Map<String, List<Entry>> byPlace;
    private final Clock clock;

    public OfficialMenuCatalog(OfficialMenuCatalogProperties properties, Clock clock) {
        this.clock = clock;
        if (properties.getAllowedSourceHosts() == null || properties.getEntries() == null) invalid();
        Set<String> hosts = new HashSet<>();
        for (String host : properties.getAllowedSourceHosts()) {
            if (!ReviewedMenuCatalogReader.publicHostname(host) || !hosts.add(host)) invalid();
        }
        if (properties.getEntries().size() > 500) invalid();
        Map<String, java.util.ArrayList<Entry>> collected = new HashMap<>();
        Set<String> identities = new HashSet<>();
        for (Entry entry : properties.getEntries()) {
            validate(entry, hosts);
            if (!identities.add(entry.placeId() + "/" + entry.menuId())) invalid();
            add(collected, entry);
        }
        if (properties.getCatalogPath() != null && !properties.getCatalogPath().isBlank()) {
            var reviewed = ReviewedMenuCatalogReader.read(Path.of(properties.getCatalogPath()), clock);
            // Reserve even held/draft identities: activation must not silently replace legacy configuration later.
            if (reviewed.reservedIdentities().stream().anyMatch(identities::contains))
                throw new IllegalArgumentException("기존 메뉴 설정과 JSON 메뉴 자료의 식당·메뉴 식별자가 충돌합니다.");
            Set<String> reviewedHosts = Set.copyOf(reviewed.document().allowedSourceHosts());
            for (Entry entry : reviewed.activeEntries()) {
                validate(entry, reviewedHosts);
                if (!identities.add(entry.placeId() + "/" + entry.menuId())) invalid();
                add(collected, entry);
            }
            if (identities.size() > 500) invalid();
        }
        Map<String, List<Entry>> immutable = new HashMap<>();
        collected.forEach((key, value) -> immutable.put(key, List.copyOf(value)));
        byPlace = Map.copyOf(immutable);
    }

    private static void add(Map<String, java.util.ArrayList<Entry>> collected, Entry entry) {
        var menus = collected.computeIfAbsent(entry.placeId(), unused -> new java.util.ArrayList<>());
        if (menus.size() >= 20) invalid();
        menus.add(entry);
    }

    public List<Entry> find(String exactPlaceId) {
        LocalDate today = LocalDate.now(clock);
        return byPlace.getOrDefault(exactPlaceId, List.of()).stream()
                .filter(entry -> !today.isBefore(entry.checkedAt()) && !today.isAfter(entry.expiresAt())).toList();
    }

    private void validate(Entry entry, Set<String> hosts) {
        if (entry == null || !identifier(entry.placeId(), 200) || !identifier(entry.menuId(), 80)
                || !label(entry.name(), 150)
                || !("KNOWN".equals(entry.portionStatus()) || "UNKNOWN".equals(entry.portionStatus()))
                || "KNOWN".equals(entry.portionStatus()) && !label(entry.portion(), 120)
                || "UNKNOWN".equals(entry.portionStatus()) && entry.portion() != null && !entry.portion().isBlank()
                || entry.checkedAt() == null || entry.expiresAt() == null
                || entry.checkedAt().isAfter(LocalDate.now(clock)) || entry.expiresAt().isBefore(entry.checkedAt())) invalid();
        ReviewedMenuCatalogReader.safeUrl(entry.sourceUrl(), hosts);
        if (entry.nutritionSourceUrl() != null) ReviewedMenuCatalogReader.safeUrl(entry.nutritionSourceUrl(), hosts);
        ReviewedMenuCatalogReader.nutrition(entry.calories(), 10000);
        for (BigDecimal value : new BigDecimal[]{entry.carbohydrate(), entry.protein(), entry.fat()}) {
            if (value != null && (value.signum() < 0 || value.compareTo(new BigDecimal("2000")) > 0 || value.scale() > 3)) invalid();
        }
    }

    private static boolean identifier(String value, int max) { return value != null && value.length() <= max && value.matches("[A-Za-z0-9_.-]+"); }
    private static boolean label(String value, int max) { return value != null && !value.isBlank() && value.length() <= max && value.chars().noneMatch(Character::isISOControl); }
    private static void invalid() { throw new IllegalArgumentException("공식 메뉴 설정의 출처·식별자·제공량·확인/만료일·영양 단위를 확인해 주세요."); }
}
