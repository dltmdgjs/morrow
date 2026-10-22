package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.Menu;
import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Explicit coverage assertion for a catalog expected to have every declared brand scope active.
 * Unlike the general validator, an empty or ambiguous alias is a coverage failure, not an invalid
 * document. Uses synthetic branch names only; never starts Spring or contacts DB/Google/AI.
 */
public final class MenuCatalogBrandVerificationCommand {
    private static final String DISCLAIMER = "지점 별로 메뉴가 상이할 수 있습니다.";
    private MenuCatalogBrandVerificationCommand() {}
    public static void main(String[] args) { System.exit(execute(args, System.out)); }

    static int execute(String[] args, PrintStream output) {
        try {
            if (args.length != 1 && !(args.length == 3 && "--as-of".equals(args[1])))
                throw new IllegalArgumentException("Expected local JSON path and optional --as-of date");
            ZoneId zone = ZoneId.of("Asia/Seoul");
            Clock clock = args.length == 3
                    ? Clock.fixed(LocalDate.parse(args[2]).atStartOfDay(zone).toInstant(), zone) : Clock.system(zone);
            Path path = Path.of(args[0]);
            var read = ReviewedMenuCatalogReader.read(path, clock);
            require(!read.brandScopes().isEmpty());
            var properties = new OfficialMenuCatalogProperties();
            properties.setCatalogPath(path.toString());
            var catalog = new OfficialMenuCatalog(properties, clock);
            var ranker = new DiningRecommendationRanker(catalog);
            Map<String, Menu> originals = new LinkedHashMap<>();
            read.document().menus().forEach(menu -> originals.put(menu.id(), menu));
            Set<String> exactPlaceIds = new HashSet<>();
            read.document().branches().forEach(branch -> exactPlaceIds.add(branch.placeId()));
            List<BrandCoverage> brands = new ArrayList<>();
            int aliasChecks = 0;
            for (var projection : read.brandScopes()) {
                var scope = projection.scope();
                require(!projection.entries().isEmpty());
                Set<String> expectedIds = new HashSet<>();
                projection.entries().forEach(entry -> expectedIds.add(entry.menuId()));
                int scopeAliasChecks = 0;
                for (String alias : scope.nameAliases()) {
                    String placeId = "offline-brand-check-" + brands.size() + "-" + scopeAliasChecks;
                    while (exactPlaceIds.contains(placeId)) placeId += "-synthetic";
                    String syntheticName = alias + " 검증용지점";
                    List<Entry> resolved = catalog.find(placeId, syntheticName);
                    require(resolved.size() == expectedIds.size());
                    require(resolved.stream().map(Entry::menuId).collect(java.util.stream.Collectors.toSet()).equals(expectedIds));
                    for (Entry entry : resolved) {
                        require(scope.brandId().equals(entry.brandId()) && "BRAND_STANDARD".equals(entry.menuScope()));
                        require(placeId.equals(entry.placeId()) && !entry.developmentPreview());
                        require(OfficialMenuCatalog.comparisonRef(entry) != null);
                        preserveFacts(originals.get(entry.menuId()), entry);
                    }
                    // Exercise the same card mapper as the API, with no provider or personal data.
                    var restaurant = new NearbyRestaurantsResponse.Restaurant(placeId, syntheticName, "", 0, 0,
                            0, "https://maps.google.com/", List.of(), List.of("restaurant"));
                    var cards = ranker.rankDiscovery(new NearbyRestaurantsResponse("SYNTHETIC", "", "POPULARITY", List.of(restaurant)), null);
                    require(cards.restaurants().size() == 1);
                    var card = cards.restaurants().get(0);
                    require("AVAILABLE".equals(card.menuAvailability()) && card.menuGuide().contains(DISCLAIMER));
                    require(!card.recommendedMenus().isEmpty());
                    for (var menu : card.recommendedMenus()) {
                        require(scope.brandId().equals(menu.brandId()) && "BRAND_STANDARD".equals(menu.menuScope()));
                        Menu original = originals.get(menu.menuId());
                        require(original != null && Objects.equals(original.portion(), menu.portion())
                                && Objects.equals(original.portionStatus(), menu.portionStatus())
                                && Objects.equals(original.calories(), menu.calories())
                                && Objects.equals(original.carbohydrate(), menu.carbohydrate())
                                && Objects.equals(original.protein(), menu.protein()) && Objects.equals(original.fat(), menu.fat()));
                    }
                    scopeAliasChecks++; aliasChecks++;
                }
                String brandName = read.document().brands().stream().filter(brand -> scope.brandId().equals(brand.id()))
                        .map(ReviewedMenuCatalogDocument.Brand::name).findFirst().orElseThrow();
                brands.add(new BrandCoverage(scope.brandId(), brandName, expectedIds.size(), scopeAliasChecks));
            }
            // Detect a file replacement while catalog construction/lookup was in progress.
            require(read.report().sha256().equals(ReviewedMenuCatalogReader.read(path, clock).report().sha256()));
            var report = new Report(true, "OFFLINE_ACTIVE_BRAND_COVERAGE_ASSERTION", read.document().catalogVersion(),
                    LocalDate.now(clock), read.report().sha256(), brands.size(), aliasChecks,
                    brands.stream().mapToInt(BrandCoverage::activeMenuCount).sum(), List.copyOf(brands));
            output.println(ReviewedMenuCatalogReader.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
            return 0;
        } catch (Exception error) {
            // Catalog data, file paths, supplied values and accidental secrets never enter failure output.
            output.println("{\"valid\":false,\"mode\":\"OFFLINE_ACTIVE_BRAND_COVERAGE_ASSERTION\",\"error\":\"Brand menu coverage verification failed\"}");
            return 2;
        }
    }

    private static void preserveFacts(Menu original, Entry entry) {
        require(original != null && Objects.equals(original.name(), entry.name())
                && Objects.equals(original.portion(), entry.portion()) && Objects.equals(original.portionStatus(), entry.portionStatus())
                && Objects.equals(original.calories(), entry.calories()) && Objects.equals(original.carbohydrate(), entry.carbohydrate())
                && Objects.equals(original.protein(), entry.protein()) && Objects.equals(original.fat(), entry.fat()));
    }
    private static void require(boolean condition) { if (!condition) throw new IllegalArgumentException("Brand coverage assertion failed"); }
    record BrandCoverage(String brandId, String brandName, int activeMenuCount, int checkedAliasCount) {}
    record Report(boolean valid, String mode, String catalogVersion, LocalDate asOfDate, String sha256,
                  int checkedBrandScopeCount, int checkedAliasCount, int activeBrandMenuEntryCount, List<BrandCoverage> brands) {}
}
