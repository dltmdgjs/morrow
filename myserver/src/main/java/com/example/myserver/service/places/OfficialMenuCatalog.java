package com.example.myserver.service.places;

import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** No network client: health data and location can never leave through this adapter. */
@Component
public class OfficialMenuCatalog {
    private final Map<String, List<Entry>> byPlace;
    private final Clock clock;
    private final boolean developmentPreviewEnabled;

    public OfficialMenuCatalog(OfficialMenuCatalogProperties properties, Clock clock) {
        this(properties, clock, OfficialMenuCatalogMode.strict(properties));
    }

    @Autowired
    public OfficialMenuCatalog(OfficialMenuCatalogProperties properties, Clock clock, Environment environment) {
        this(properties, clock, OfficialMenuCatalogMode.guarded(properties, environment));
    }

    private OfficialMenuCatalog(OfficialMenuCatalogProperties properties, Clock clock, boolean developmentPreviewEnabled) {
        this.clock = clock;
        this.developmentPreviewEnabled = developmentPreviewEnabled;
        if (properties.getAllowedSourceHosts() == null || properties.getEntries() == null) invalid();
        Set<String> hosts = new HashSet<>();
        for (String host : properties.getAllowedSourceHosts()) {
            if (!ReviewedMenuCatalogReader.publicHostname(host) || !hosts.add(host)) invalid();
        }
        if (properties.getEntries().size() > OfficialMenuCatalogLimits.MAX_LEGACY_ENTRIES) invalid();
        Map<String, java.util.ArrayList<Entry>> collected = new HashMap<>();
        Set<String> identities = new HashSet<>();
        for (Entry entry : properties.getEntries()) {
            // Legacy configuration has no approval ledger: it must never impersonate a reviewed preview projection.
            if (entry != null && (entry.developmentPreview() || !"APPROVED_SOURCE".equals(entry.useBasis()))) invalid();
            validate(entry, hosts);
            if (!identities.add(entry.placeId() + "/" + entry.menuId())) invalid();
            add(collected, entry);
        }
        if (properties.getCatalogPath() != null && !properties.getCatalogPath().isBlank()) {
            var reviewed = developmentPreviewEnabled
                    ? ReviewedMenuCatalogReader.readForDevelopmentPreview(Path.of(properties.getCatalogPath()), clock)
                    : ReviewedMenuCatalogReader.read(Path.of(properties.getCatalogPath()), clock);
            // Reserve even held/draft identities: activation must not silently replace legacy configuration later.
            if (reviewed.reservedIdentities().stream().anyMatch(identities::contains))
                throw new IllegalArgumentException("기존 메뉴 설정과 JSON 메뉴 자료의 식당·메뉴 식별자가 충돌합니다.");
            Set<String> reviewedHosts = Set.copyOf(reviewed.document().allowedSourceHosts());
            for (Entry entry : reviewed.activeEntries()) {
                validate(entry, reviewedHosts);
                if (!identities.add(entry.placeId() + "/" + entry.menuId())) invalid();
                add(collected, entry);
            }
            if (identities.size() > OfficialMenuCatalogLimits.MAX_PROJECTED_ENTRIES) invalid();
        }
        Map<String, List<Entry>> immutable = new HashMap<>();
        collected.forEach((key, value) -> immutable.put(key, List.copyOf(value)));
        byPlace = Map.copyOf(immutable);
    }

    private static void add(Map<String, java.util.ArrayList<Entry>> collected, Entry entry) {
        var menus = collected.computeIfAbsent(entry.placeId(), unused -> new java.util.ArrayList<>());
        if (menus.size() >= OfficialMenuCatalogLimits.MAX_MENUS_PER_BRANCH) invalid();
        menus.add(entry);
    }

    public List<Entry> find(String exactPlaceId) {
        LocalDate today = LocalDate.now(clock);
        return byPlace.getOrDefault(exactPlaceId, List.of()).stream()
                .filter(entry -> !today.isBefore(entry.checkedAt()) && !today.isAfter(entry.expiresAt())).toList();
    }

    public boolean isDevelopmentPreviewEnabled() { return developmentPreviewEnabled; }

    /** Fingerprint of our own source facts, never of Google identity, coordinates or search metadata. */
    public static String comparisonRef(Entry entry) {
        if (entry == null || entry.developmentPreview()
                || !("APPROVED_SOURCE".equals(entry.useBasis()) || "PUBLIC_FACTS_ONLY".equals(entry.useBasis()))) return null;
        StringBuilder canonical = new StringBuilder("official-menu-comparison-v1");
        for (Object value : new Object[]{entry.menuId(), entry.name(), entry.portion(), entry.portionStatus(),
                entry.sourceUrl(), entry.nutritionSourceUrl(), entry.checkedAt(), entry.expiresAt(),
                entry.calories(), entry.carbohydrate(), entry.protein(), entry.fat()}) {
            String text = value == null ? "" : value instanceof BigDecimal number
                    ? number.stripTrailingZeros().toPlainString() : value.toString();
            canonical.append('|').append(text.length()).append(':').append(text);
        }
        // Preserve existing references; factual-use selections receive a distinct cache identity.
        if ("PUBLIC_FACTS_ONLY".equals(entry.useBasis())) canonical.append("|PUBLIC_FACTS_ONLY");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Re-resolves references locally on every comparison; expired/preview facts never leave this catalog. */
    public Map<String, Entry> comparisonEntries(List<String> references) {
        Set<String> requested = Set.copyOf(references);
        LocalDate today = LocalDate.now(clock);
        Map<String, Entry> resolved = new LinkedHashMap<>();
        for (List<Entry> menus : byPlace.values()) for (Entry menu : menus) {
            if (menu.developmentPreview() || today.isBefore(menu.checkedAt()) || today.isAfter(menu.expiresAt())) continue;
            String ref = comparisonRef(menu);
            if (ref != null && requested.contains(ref)) resolved.putIfAbsent(ref, menu);
        }
        return Map.copyOf(resolved);
    }

    private void validate(Entry entry, Set<String> hosts) {
        if (entry == null || !identifier(entry.placeId(), 200) || !identifier(entry.menuId(), 80)
                || !Set.of("APPROVED_SOURCE", "PUBLIC_FACTS_ONLY", "DEVELOPMENT_PREVIEW").contains(entry.useBasis())
                || entry.developmentPreview() != "DEVELOPMENT_PREVIEW".equals(entry.useBasis())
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
