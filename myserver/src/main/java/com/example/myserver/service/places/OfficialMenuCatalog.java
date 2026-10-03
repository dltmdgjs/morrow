package com.example.myserver.service.places;

import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
        Set<String> hosts = new HashSet<>();
        for (String host : properties.getAllowedSourceHosts()) {
            if (host == null || !host.equals(host.toLowerCase(Locale.ROOT)) || !publicHostname(host)) invalid();
            hosts.add(host);
        }
        if (properties.getEntries().size() > 500) invalid();
        Map<String, java.util.ArrayList<Entry>> collected = new HashMap<>();
        Set<String> identities = new HashSet<>();
        for (Entry entry : properties.getEntries()) {
            validate(entry, hosts);
            if (!identities.add(entry.placeId() + "/" + entry.menuId())) invalid();
            var menus = collected.computeIfAbsent(entry.placeId(), unused -> new java.util.ArrayList<>());
            if (menus.size() >= 20) invalid();
            menus.add(entry);
        }
        Map<String, List<Entry>> immutable = new HashMap<>();
        collected.forEach((key, value) -> immutable.put(key, List.copyOf(value)));
        byPlace = Map.copyOf(immutable);
    }

    public List<Entry> find(String exactPlaceId) {
        LocalDate today = LocalDate.now(clock);
        return byPlace.getOrDefault(exactPlaceId, List.of()).stream()
                .filter(entry -> !today.isBefore(entry.checkedAt()) && !today.isAfter(entry.expiresAt())).toList();
    }

    private void validate(Entry entry, Set<String> hosts) {
        if (entry == null || !identifier(entry.placeId(), 200) || !identifier(entry.menuId(), 80)
                || !label(entry.name(), 150) || !label(entry.portion(), 120)
                || entry.checkedAt() == null || entry.expiresAt() == null
                || entry.checkedAt().isAfter(LocalDate.now(clock)) || entry.expiresAt().isBefore(entry.checkedAt())) invalid();
        try {
            URI uri = URI.create(entry.sourceUrl());
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || !hosts.contains(uri.getHost().toLowerCase(Locale.ROOT))
                    || uri.getUserInfo() != null || uri.getFragment() != null || uri.getPort() != -1 && uri.getPort() != 443
                    || entry.sourceUrl().length() > 2048) invalid();
        } catch (RuntimeException error) { invalid(); }
        if (entry.calories() != null && (entry.calories() < 0 || entry.calories() > 10000)) invalid();
        for (BigDecimal value : new BigDecimal[]{entry.carbohydrate(), entry.protein(), entry.fat()}) {
            if (value != null && (value.signum() < 0 || value.compareTo(new BigDecimal("2000")) > 0 || value.scale() > 3)) invalid();
        }
    }

    private static boolean identifier(String value, int max) { return value != null && value.length() <= max && value.matches("[A-Za-z0-9_.-]+"); }
    private static boolean label(String value, int max) { return value != null && !value.isBlank() && value.length() <= max && value.chars().noneMatch(Character::isISOControl); }
    private static boolean publicHostname(String host) {
        return host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)+") && !host.matches("[0-9.]+")
                && !host.endsWith(".localhost") && !host.endsWith(".local") && !host.endsWith(".internal");
    }
    private static void invalid() { throw new IllegalArgumentException("공식 메뉴 설정의 출처·식별자·제공량·확인/만료일·영양 단위를 확인해 주세요."); }
}
