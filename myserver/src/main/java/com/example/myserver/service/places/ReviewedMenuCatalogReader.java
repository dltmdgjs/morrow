package com.example.myserver.service.places;

import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Branch;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.BrandMenuScope;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Menu;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Source;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Offline validation and projection only. No Spring context, database, credentials or provider requests. */
public final class ReviewedMenuCatalogReader {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final String MENU_FACTS = "MENU_FACTS", BRANCH_FACTS = "BRANCH_FACTS";
    private ReviewedMenuCatalogReader() {}

    public static Result read(Path path, Clock clock) {
        return read(path, clock, false);
    }

    /** Explicit local caller only. Pending evidence stays pending in the returned document and on disk. */
    public static Result readForDevelopmentPreview(Path path, Clock clock) {
        return read(path, clock, true);
    }

    private static Result read(Path path, Clock clock, boolean developmentPreview) {
        try {
            if (!Files.isRegularFile(path) || Files.size(path) > MAX_BYTES) fail("catalog must be a local JSON file <= 4 MiB");
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length > MAX_BYTES) fail("catalog file exceeds size limit");
            var document = mapper().readValue(bytes, ReviewedMenuCatalogDocument.class);
            return validate(document, clock, sha256(bytes), developmentPreview);
        } catch (IOException error) {
            // Do not echo document contents: accidentally supplied secrets must never reach command output.
            throw new IllegalArgumentException("메뉴 자료 파일을 읽거나 JSON 형식을 해석할 수 없습니다.");
        }
    }

    static ObjectMapper mapper() {
        return new ObjectMapper().registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    }

    static Result validate(ReviewedMenuCatalogDocument document, Clock clock, String hash) {
        return validate(document, clock, hash, false);
    }

    private static Result validate(ReviewedMenuCatalogDocument document, Clock clock, String hash, boolean developmentPreview) {
        LocalDate today = LocalDate.now(clock);
        if (document == null || !(document.schemaVersion() == 1 || document.schemaVersion() == 2)
                || document.catalogVersion() == null || !document.catalogVersion().matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}"))
            fail("unsupported schemaVersion or invalid catalogVersion");
        requireList(document.allowedSourceHosts(), 100, "allowedSourceHosts");
        Set<String> hosts = new HashSet<>();
        for (String host : document.allowedSourceHosts()) {
            if (!publicHostname(host) || !hosts.add(host)) fail("invalid or duplicate allowed source host");
        }
        requireList(document.sources(), 1000, "sources");
        requireList(document.brands(), 100, "brands");
        requireList(document.menus(), 5000, "menus");
        requireList(document.branches(), 1000, "branches");
        if (document.brandMenuScopes() != null && document.schemaVersion() != 2)
            fail("brandMenuScopes requires schemaVersion 2");
        var brandScopes = document.brandMenuScopes() == null ? List.<BrandMenuScope>of() : document.brandMenuScopes();
        requireList(brandScopes, 200, "brandMenuScopes");
        Map<String, Source> sources = new HashMap<>();
        for (Source source : document.sources()) {
            if (source == null || !identifier(source.id(), 80) || sources.putIfAbsent(source.id(), source) != null)
                fail("invalid or duplicate source id");
            safeUrl(source.url(), hosts);
            if (!label(source.publisher(), 150)
                    || source.publicationVersion() != null && !label(source.publicationVersion(), 200)) fail("source publisher/version");
            state(source.publicAccessibility(), Set.of("PUBLIC", "UNKNOWN", "RESTRICTED"), "publicAccessibility");
            state(source.useApproval(), Set.of("PENDING", "APPROVED", "BLOCKED"), "useApproval");
            dates(source.checkedAt(), source.expiresAt(), today);
            var review = source.factsOnlyReview();
            if (review != null) {
                if (document.schemaVersion() != 2) fail("facts-only review requires schemaVersion 2");
                if (!"PUBLIC_FACTUAL_INFORMATION".equals(review.basis()) || !identifier(review.reviewId(), 80)
                        || !label(review.rationale(), 300)) fail("facts-only review basis, id or rationale");
                requireList(review.scopes(), 2, "facts-only review scopes");
                if (review.scopes().isEmpty() || new HashSet<>(review.scopes()).size() != review.scopes().size()
                        || review.scopes().stream().anyMatch(scope -> !MENU_FACTS.equals(scope) && !BRANCH_FACTS.equals(scope)))
                    fail("unsupported or duplicate facts-only review scope");
                dates(review.checkedAt(), review.expiresAt(), today);
            }
        }
        Map<String, ReviewedMenuCatalogDocument.Brand> brands = new LinkedHashMap<>();
        for (var brand : document.brands()) {
            if (brand == null || !identifier(brand.id(), 80) || !label(brand.name(), 150)
                    || brands.putIfAbsent(brand.id(), brand) != null) fail("invalid or duplicate brand id");
        }
        Map<String, Menu> menus = new HashMap<>();
        for (Menu menu : document.menus()) {
            if (menu == null || !identifier(menu.id(), 80) || menus.putIfAbsent(menu.id(), menu) != null
                    || !brands.containsKey(menu.brandId()) || !label(menu.name(), 150)) fail("invalid menu id, name or brand reference");
            state(menu.verificationStatus(), Set.of("PENDING", "VERIFIED"), "menu verificationStatus");
            state(menu.portionStatus(), Set.of("KNOWN", "UNKNOWN"), "portionStatus");
            state(menu.nutritionBasis(), Set.of("PER_PORTION", "PER_MENU", "UNSPECIFIED"), "nutritionBasis");
            if ("KNOWN".equals(menu.portionStatus()) && !label(menu.portion(), 120)
                    || "UNKNOWN".equals(menu.portionStatus()) && menu.portion() != null && !menu.portion().isBlank())
                fail("menu portion/status mismatch");
            if ("KNOWN".equals(menu.portionStatus()) && !"PER_PORTION".equals(menu.nutritionBasis()))
                fail("known portions require explicit PER_PORTION nutrition basis");
            if (!"kcal".equals(menu.calorieUnit()) || !"g".equals(menu.macronutrientUnit())) fail("nutrition units must be kcal and g");
            nutrition(menu.calories(), 10000);
            nutrition(menu.carbohydrate(), 2000); nutrition(menu.protein(), 2000); nutrition(menu.fat(), 2000);
            if (!sources.containsKey(menu.sourceId())) fail("unknown menu source reference");
            if (anyNutrition(menu) && !sources.containsKey(menu.nutritionSourceId())
                    || menu.nutritionSourceId() != null && !sources.containsKey(menu.nutritionSourceId())) fail("unknown nutrition source reference");
            requireList(menu.supportingSourceIds(), 10, "supportingSourceIds");
            Set<String> supporting = new HashSet<>();
            for (String sourceId : menu.supportingSourceIds()) {
                if (!sources.containsKey(sourceId) || !supporting.add(sourceId)) fail("unknown or duplicate supporting source reference");
            }
            dates(menu.checkedAt(), menu.expiresAt(), today);
        }
        Set<String> branchIds = new HashSet<>(), placeIds = new HashSet<>(), reservedIdentities = new HashSet<>();
        List<Entry> projected = new ArrayList<>();
        Map<String, Integer> heldBranchReasons = new LinkedHashMap<>();
        int verifiedBranches = 0, activeBranches = 0;
        for (Branch branch : document.branches()) {
            if (branch == null || !identifier(branch.id(), 80) || !branchIds.add(branch.id())
                    || !brands.containsKey(branch.brandId()) || !label(branch.name(), 150)
                    || !sources.containsKey(branch.sourceId())) fail("invalid branch id, name, brand or source reference");
            state(branch.verificationStatus(), Set.of("PENDING", "VERIFIED"), "branch verificationStatus");
            if (branch.placeId() != null && (!identifier(branch.placeId(), 200) || !placeIds.add(branch.placeId()))) fail("invalid or duplicate exact branch placeId");
            if ("VERIFIED".equals(branch.verificationStatus()) && branch.placeId() == null) fail("verified branches require exact placeId");
            requireList(branch.supportingSourceIds(), 10, "branch supportingSourceIds");
            Set<String> branchSupporting = new HashSet<>();
            for (String sourceId : branch.supportingSourceIds()) {
                if (!sources.containsKey(sourceId) || !branchSupporting.add(sourceId)) fail("unknown or duplicate branch supporting source reference");
            }
            requireList(branch.menuIds(), OfficialMenuCatalogLimits.MAX_MENUS_PER_BRANCH, "branch menuIds");
            Set<String> branchMenus = new HashSet<>();
            for (String id : branch.menuIds()) {
                Menu menu = menus.get(id);
                if (menu == null || !branchMenus.add(id) || !menu.brandId().equals(branch.brandId())) fail("duplicate, missing or cross-brand branch menu reference");
                if (branch.placeId() != null) reservedIdentities.add(branch.placeId() + "/" + id);
            }
            dates(branch.checkedAt(), branch.expiresAt(), today);
            if ("VERIFIED".equals(branch.verificationStatus())) verifiedBranches++;
            String branchReason = branchReason(branch, sources, today, developmentPreview);
            if (branchReason != null) {
                heldBranchReasons.merge(branchReason, 1, Integer::sum);
                continue;
            }
            int before = projected.size();
            for (String id : branch.menuIds()) {
                Menu menu = menus.get(id);
                if (menuReason(menu, sources, today, developmentPreview) != null) continue;
                Source saleSource = sources.get(menu.sourceId());
                Source nutritionSource = menu.nutritionSourceId() == null ? null : sources.get(menu.nutritionSourceId());
                var menuEvidence = menuSources(menu, sources);
                var branchEvidence = branchSources(branch, sources);
                var evidence = new ArrayList<>(menuEvidence); evidence.addAll(branchEvidence);
                boolean preview = developmentPreview && (unreviewedPending(menuEvidence, MENU_FACTS, today)
                        || unreviewedPending(branchEvidence, BRANCH_FACTS, today));
                boolean factsOnly = menuEvidence.stream().anyMatch(source -> usesFactsReview(source, MENU_FACTS, today))
                        || branchEvidence.stream().anyMatch(source -> usesFactsReview(source, BRANCH_FACTS, today));
                LocalDate checked = max(branch.checkedAt(), menu.checkedAt());
                LocalDate expiry = min(branch.expiresAt(), menu.expiresAt());
                for (Source source : evidence) {
                    checked = max(checked, source.checkedAt()); expiry = min(expiry, source.expiresAt());
                }
                for (var role : List.of(new RoleEvidence(menuEvidence, MENU_FACTS), new RoleEvidence(branchEvidence, BRANCH_FACTS))) {
                    for (Source source : role.sources()) if (usesFactsReview(source, role.scope(), today)) {
                        checked = max(checked, source.factsOnlyReview().checkedAt());
                        expiry = min(expiry, source.factsOnlyReview().expiresAt());
                    }
                }
                if (expiry.isBefore(checked)) continue; // Independently current facts must also share a valid evidence interval.
                if (projected.size() >= OfficialMenuCatalogLimits.MAX_PROJECTED_ENTRIES)
                    fail("active catalog exceeds " + OfficialMenuCatalogLimits.MAX_PROJECTED_ENTRIES + " place/menu entries");
                projected.add(new Entry(branch.placeId(), menu.id(), menu.name(), blankToNull(menu.portion()), saleSource.url(),
                        checked, expiry, menu.calories(), menu.carbohydrate(), menu.protein(), menu.fat(), menu.portionStatus(),
                        nutritionSource == null ? null : nutritionSource.url(),
                        preview, preview ? "DEVELOPMENT_PREVIEW" : factsOnly ? "PUBLIC_FACTS_ONLY" : "APPROVED_SOURCE",
                        "BRANCH_REVIEWED", branch.brandId()));
            }
            if (projected.size() > before) activeBranches++;
            else heldBranchReasons.merge("NO_ELIGIBLE_MENU", 1, Integer::sum);
        }
        Set<String> scopeIds = new HashSet<>(), aliases = new HashSet<>();
        List<BrandScopeProjection> standardMenus = new ArrayList<>();
        Map<String, Integer> heldScopeReasons = new LinkedHashMap<>();
        int activeScopes = 0, activeStandardEntries = 0;
        for (var scope : brandScopes) {
            if (scope == null || !identifier(scope.id(), 80) || !scopeIds.add(scope.id())
                    || !brands.containsKey(scope.brandId()) || !sources.containsKey(scope.sourceId()))
                fail("invalid brand menu scope id, brand or source reference");
            requireList(scope.nameAliases(), 20, "brand scope nameAliases");
            if (scope.nameAliases().isEmpty()) fail("brand scope requires aliases");
            for (String alias : scope.nameAliases()) {
                if (!BrandMenuNameMatcher.validAlias(alias) || !aliases.add(BrandMenuNameMatcher.normalize(alias)))
                    fail("invalid or duplicate normalized brand alias");
            }
            requireList(scope.excludedNamePrefixes(), 30, "brand scope excludedNamePrefixes");
            Set<String> exclusions = new HashSet<>();
            for (String prefix : scope.excludedNamePrefixes()) {
                if (!BrandMenuNameMatcher.validAlias(prefix) || !exclusions.add(BrandMenuNameMatcher.normalize(prefix)))
                    fail("invalid or duplicate excluded brand prefix");
            }
            state(scope.verificationStatus(), Set.of("PENDING", "VERIFIED"), "brand menu scope verificationStatus");
            dates(scope.checkedAt(), scope.expiresAt(), today);
            requireList(scope.supportingSourceIds(), 10, "brand scope supportingSourceIds");
            Set<String> support = new HashSet<>();
            for (String source : scope.supportingSourceIds())
                if (!sources.containsKey(source) || !support.add(source)) fail("unknown or duplicate brand scope supporting source");
            requireList(scope.menuIds(), OfficialMenuCatalogLimits.MAX_MENUS_PER_BRANCH, "brand scope menuIds");
            Set<String> scopedIds = new HashSet<>();
            for (String id : scope.menuIds()) {
                Menu menu = menus.get(id);
                if (menu == null || !scopedIds.add(id) || !scope.brandId().equals(menu.brandId()))
                    fail("duplicate, missing or cross-brand standard menu reference");
            }
            String reason = brandScopeReason(scope, sources, today);
            List<Entry> entries = new ArrayList<>();
            if (reason == null) for (String id : scope.menuIds()) {
                Menu menu = menus.get(id);
                // Brand fallbacks are never a preview: every menu and scope source must pass strict use gates.
                if (menuReason(menu, sources, today, false) != null) continue;
                var evidence = menuSources(menu, sources); evidence.addAll(scopeSources(scope, sources));
                boolean facts = evidence.stream().anyMatch(source -> usesFactsReview(source, MENU_FACTS, today));
                LocalDate checked = max(scope.checkedAt(), menu.checkedAt()), expiry = min(scope.expiresAt(), menu.expiresAt());
                for (Source source : evidence) {
                    checked = max(checked, source.checkedAt()); expiry = min(expiry, source.expiresAt());
                    if (usesFactsReview(source, MENU_FACTS, today)) {
                        checked = max(checked, source.factsOnlyReview().checkedAt());
                        expiry = min(expiry, source.factsOnlyReview().expiresAt());
                    }
                }
                if (expiry.isBefore(checked)) continue;
                if (projected.size() + activeStandardEntries + entries.size() >= OfficialMenuCatalogLimits.MAX_PROJECTED_ENTRIES)
                    fail("active branch/brand catalog exceeds projection limit");
                Source sale = sources.get(menu.sourceId());
                Source nutrition = menu.nutritionSourceId() == null ? null : sources.get(menu.nutritionSourceId());
                entries.add(new Entry("brand-standard." + scope.id(), menu.id(), menu.name(), blankToNull(menu.portion()),
                        sale.url(), checked, expiry, menu.calories(), menu.carbohydrate(), menu.protein(), menu.fat(),
                        menu.portionStatus(), nutrition == null ? null : nutrition.url(), false,
                        facts ? "PUBLIC_FACTS_ONLY" : "APPROVED_SOURCE", "BRAND_STANDARD", scope.brandId()));
            }
            if (entries.isEmpty()) heldScopeReasons.merge(reason == null ? "NO_ELIGIBLE_MENU" : reason, 1, Integer::sum);
            else { activeScopes++; activeStandardEntries += entries.size(); }
            // Retain even held scope aliases, so ambiguous/pending sub-brands cannot fall through to a broader brand.
            standardMenus.add(new BrandScopeProjection(scope, List.copyOf(entries)));
        }
        Map<String, Integer> heldMenuReasons = new LinkedHashMap<>();
        List<BrandReport> brandReports = new ArrayList<>();
        int eligibleMenus = 0, expiredMenus = 0, factsOnlyMenus = 0;
        for (var brand : brands.values()) {
            int total = 0, eligible = 0, expired = 0, held = 0, branchesForBrand = 0, exact = 0;
            for (Menu menu : document.menus()) if (brand.id().equals(menu.brandId())) {
                total++;
                String reason = menuReason(menu, sources, today, developmentPreview);
                if (reason == null) {
                    eligible++; eligibleMenus++;
                    var evidence = menuSources(menu, sources);
                    if (!unreviewedPending(evidence, MENU_FACTS, today)
                            && evidence.stream().anyMatch(source -> usesFactsReview(source, MENU_FACTS, today))) factsOnlyMenus++;
                }
                else {
                    heldMenuReasons.merge(reason, 1, Integer::sum);
                    if ("EXPIRED".equals(reason)) { expired++; expiredMenus++; } else held++;
                }
            }
            for (Branch branch : document.branches()) if (brand.id().equals(branch.brandId())) {
                branchesForBrand++;
                if ("VERIFIED".equals(branch.verificationStatus())) exact++;
            }
            brandReports.add(new BrandReport(brand.id(), brand.name(), total, eligible, held, expired, branchesForBrand, exact));
        }
        ValidationReport report = new ValidationReport(true, document.schemaVersion(), document.catalogVersion(), today, hash,
                document.sources().size(), document.brands().size(), document.menus().size(), eligibleMenus,
                document.menus().size() - eligibleMenus - expiredMenus, expiredMenus, document.branches().size(), verifiedBranches,
                activeBranches, projected.size(), orderedSnapshot(heldMenuReasons), orderedSnapshot(heldBranchReasons), List.copyOf(brandReports),
                (int) document.sources().stream().filter(source -> "APPROVED".equals(source.useApproval())).count(),
                (int) document.sources().stream().filter(source -> usesFactsReview(source, MENU_FACTS, today)
                        || usesFactsReview(source, BRANCH_FACTS, today)).count(), factsOnlyMenus,
                (int) projected.stream().filter(entry -> "PUBLIC_FACTS_ONLY".equals(entry.useBasis())).count(),
                brandScopes.size(), activeScopes, activeStandardEntries,
                (int) standardMenus.stream().flatMap(scope -> scope.entries().stream())
                        .filter(entry -> "PUBLIC_FACTS_ONLY".equals(entry.useBasis())).count(), orderedSnapshot(heldScopeReasons));
        return new Result(document, List.copyOf(projected), Set.copyOf(reservedIdentities), report, List.copyOf(standardMenus));
    }

    private static String menuReason(Menu menu, Map<String, Source> sources, LocalDate today, boolean developmentPreview) {
        var evidence = menuSources(menu, sources);
        if (!current(menu.checkedAt(), menu.expiresAt(), today)
                || evidence.stream().anyMatch(source -> !current(source.checkedAt(), source.expiresAt(), today))) return "EXPIRED";
        if (!"VERIFIED".equals(menu.verificationStatus())) return "MENU_UNVERIFIED";
        if (evidence.stream().anyMatch(source -> factReviewExpired(source, MENU_FACTS, today))) return "FACT_REVIEW_EXPIRED";
        if (evidence.stream().anyMatch(source -> !allowed(source, MENU_FACTS, today, developmentPreview))) return "SOURCE_NOT_APPROVED";
        return null;
    }
    private static ArrayList<Source> menuSources(Menu menu, Map<String, Source> sources) {
        var evidence = new ArrayList<Source>(); evidence.add(sources.get(menu.sourceId()));
        if (menu.nutritionSourceId() != null) evidence.add(sources.get(menu.nutritionSourceId()));
        for (String sourceId : menu.supportingSourceIds()) evidence.add(sources.get(sourceId));
        return evidence;
    }
    private static ArrayList<Source> branchSources(Branch branch, Map<String, Source> sources) {
        var evidence = new ArrayList<Source>(); evidence.add(sources.get(branch.sourceId()));
        for (String sourceId : branch.supportingSourceIds()) evidence.add(sources.get(sourceId));
        return evidence;
    }
    private static ArrayList<Source> scopeSources(BrandMenuScope scope, Map<String, Source> sources) {
        var evidence = new ArrayList<Source>(); evidence.add(sources.get(scope.sourceId()));
        for (String id : scope.supportingSourceIds()) evidence.add(sources.get(id));
        return evidence;
    }
    private static String brandScopeReason(BrandMenuScope scope, Map<String, Source> sources, LocalDate today) {
        var evidence = scopeSources(scope, sources);
        if (!current(scope.checkedAt(), scope.expiresAt(), today)
                || evidence.stream().anyMatch(source -> !current(source.checkedAt(), source.expiresAt(), today))) return "EXPIRED";
        if (!"VERIFIED".equals(scope.verificationStatus())) return "BRAND_SCOPE_UNVERIFIED";
        if (evidence.stream().anyMatch(source -> factReviewExpired(source, MENU_FACTS, today))) return "FACT_REVIEW_EXPIRED";
        if (evidence.stream().anyMatch(source -> !allowed(source, MENU_FACTS, today, false))) return "SOURCE_NOT_APPROVED";
        return null;
    }
    private static String branchReason(Branch branch, Map<String, Source> sources, LocalDate today, boolean developmentPreview) {
        var evidence = branchSources(branch, sources);
        if (!current(branch.checkedAt(), branch.expiresAt(), today)
                || evidence.stream().anyMatch(source -> !current(source.checkedAt(), source.expiresAt(), today))) return "EXPIRED";
        if (!"VERIFIED".equals(branch.verificationStatus()) || branch.placeId() == null) return "BRANCH_UNVERIFIED";
        if (evidence.stream().anyMatch(source -> factReviewExpired(source, BRANCH_FACTS, today))) return "FACT_REVIEW_EXPIRED";
        if (evidence.stream().anyMatch(source -> !allowed(source, BRANCH_FACTS, today, developmentPreview))) return "SOURCE_NOT_APPROVED";
        return null;
    }
    private static boolean allowed(Source source, String scope, LocalDate today, boolean developmentPreview) {
        if (!"PUBLIC".equals(source.publicAccessibility()) || "BLOCKED".equals(source.useApproval())) return false;
        if ("APPROVED".equals(source.useApproval())) return true;
        if (factReviewExpired(source, scope, today)) return false;
        return usesFactsReview(source, scope, today) || developmentPreview && "PENDING".equals(source.useApproval());
    }
    private static boolean usesFactsReview(Source source, String scope, LocalDate today) {
        var review = source.factsOnlyReview();
        return "PUBLIC".equals(source.publicAccessibility()) && "PENDING".equals(source.useApproval()) && review != null
                && review.scopes().contains(scope) && current(review.checkedAt(), review.expiresAt(), today);
    }
    private static boolean factReviewExpired(Source source, String scope, LocalDate today) {
        var review = source.factsOnlyReview();
        return "PENDING".equals(source.useApproval()) && review != null && review.scopes().contains(scope)
                && !current(review.checkedAt(), review.expiresAt(), today);
    }
    private static boolean unreviewedPending(List<Source> sources, String scope, LocalDate today) {
        return sources.stream().anyMatch(source -> "PENDING".equals(source.useApproval()) && !usesFactsReview(source, scope, today));
    }
    private record RoleEvidence(List<Source> sources, String scope) {}
    private static boolean current(LocalDate checked, LocalDate expiry, LocalDate today) { return !today.isBefore(checked) && !today.isAfter(expiry); }
    private static LocalDate min(LocalDate... dates) { return java.util.Arrays.stream(dates).min(LocalDate::compareTo).orElseThrow(); }
    private static LocalDate max(LocalDate... dates) { return java.util.Arrays.stream(dates).max(LocalDate::compareTo).orElseThrow(); }
    private static boolean anyNutrition(Menu menu) { return menu.calories() != null || menu.carbohydrate() != null || menu.protein() != null || menu.fat() != null; }
    static void nutrition(BigDecimal value, int max) {
        if (value != null && (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(max)) > 0 || value.scale() > 3)) fail("nutrition value must be non-negative, bounded and <= 3 decimal places");
    }
    private static void dates(LocalDate checked, LocalDate expires, LocalDate today) {
        if (checked == null || expires == null || checked.isAfter(today) || expires.isBefore(checked) || expires.isAfter(checked.plusDays(30)))
            fail("checked/expiry dates must be past-or-current and within a 30-day review window");
    }
    static void safeUrl(String value, Set<String> hosts) {
        try {
            URI uri = URI.create(value);
            if (value.length() > 2048 || !"https".equals(uri.getScheme()) || uri.getHost() == null
                    || !hosts.contains(uri.getHost().toLowerCase(Locale.ROOT)) || uri.getUserInfo() != null
                    || uri.getFragment() != null || uri.getPort() != -1 && uri.getPort() != 443) fail("unsafe or unapproved source URL");
        } catch (RuntimeException error) { fail("unsafe or unapproved source URL"); }
    }
    static boolean publicHostname(String value) {
        return value != null && value.equals(value.toLowerCase(Locale.ROOT))
                && value.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)+") && !value.matches("[0-9.]+")
                && !value.endsWith(".localhost") && !value.endsWith(".local") && !value.endsWith(".internal");
    }
    private static void requireList(List<?> list, int max, String name) { if (list == null || list.size() > max) fail(name + " missing or exceeds limit"); }
    private static boolean identifier(String value, int max) { return value != null && value.length() <= max && value.matches("[A-Za-z0-9_.-]+"); }
    private static boolean label(String value, int max) { return value != null && !value.isBlank() && value.length() <= max && value.chars().noneMatch(Character::isISOControl); }
    private static void state(String value, Set<String> states, String name) { if (value == null || !states.contains(value)) fail("unsupported " + name); }
    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
    private static Map<String, Integer> orderedSnapshot(Map<String, Integer> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException("SHA-256 unavailable", error); }
    }
    private static void fail(String detail) { throw new IllegalArgumentException("메뉴 자료 검증 실패: " + detail); }

    public record BrandScopeProjection(BrandMenuScope scope, List<Entry> entries) {}
    public record Result(ReviewedMenuCatalogDocument document, List<Entry> activeEntries, Set<String> reservedIdentities,
                         ValidationReport report, List<BrandScopeProjection> brandScopes) {}
    public record BrandReport(String brandId, String name, int collectedMenus, int eligibleMenus, int heldMenus,
                              int expiredMenus, int collectedBranches, int verifiedIdentityBranches) {}
    public record ValidationReport(boolean valid, int schemaVersion, String catalogVersion, LocalDate asOfDate, String sha256,
                                   int sourceCount, int brandCount, int collectedMenuCount, int eligibleMenuCount, int heldMenuCount,
                                   int expiredMenuCount, int collectedBranchCount, int verifiedIdentityBranchCount, int activeBranchCount,
                                   int activePlaceMenuEntryCount, Map<String, Integer> heldMenuReasons, Map<String, Integer> heldBranchReasons,
                                   List<BrandReport> brands, int approvedSourceCount, int factsOnlyReviewedSourceCount,
                                   int factsOnlyEligibleMenuCount, int factsOnlyActivePlaceMenuEntryCount,
                                   int collectedBrandMenuScopeCount, int activeBrandMenuScopeCount, int activeBrandMenuEntryCount,
                                   int factsOnlyActiveBrandMenuEntryCount, Map<String, Integer> heldBrandMenuScopeReasons) {}
}
