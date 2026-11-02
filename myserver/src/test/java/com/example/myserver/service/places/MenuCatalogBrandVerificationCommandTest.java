package com.example.myserver.service.places;

import static org.assertj.core.api.Assertions.assertThat;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Only self-authored synthetic fixtures. No production catalog, Spring context, DB or providers. */
class MenuCatalogBrandVerificationCommandTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 22);
    @TempDir Path temporary;

    @Test void verifiesEveryAliasAcrossBrandsAndRetainsMissingAndPartialNutrients() throws Exception {
        Path path = write(document());
        byte[] before = Files.readAllBytes(path);
        var result = execute(path, "2026-10-22");
        assertThat(result.code()).isZero();
        var json = ReviewedMenuCatalogReader.mapper().readTree(result.output());
        assertThat(json.path("valid").asBoolean()).isTrue();
        assertThat(json.path("mode").asText()).isEqualTo("OFFLINE_ACTIVE_BRAND_COVERAGE_ASSERTION");
        assertThat(json.path("checkedBrandScopeCount").asInt()).isEqualTo(2);
        assertThat(json.path("checkedAliasCount").asInt()).isEqualTo(4);
        assertThat(json.path("activeBrandMenuEntryCount").asInt()).isEqualTo(3);
        assertThat(json.path("brands").get(0).path("activeMenuCount").asInt()).isEqualTo(2);
        assertThat(json.path("brands").get(1).path("activeMenuCount").asInt()).isEqualTo(1);
        assertThat(json.path("sha256").asText()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(before)));
        assertThat(result.output()).doesNotContain("SECRET_UNPUBLISHED", "https://", "검증용지점");
        assertThat(Files.readAllBytes(path)).containsExactly(before);
        assertThat(execute(path, "2026-10-22").output()).isEqualTo(result.output());
    }

    @Test void unreviewedPendingSourcesFailCoverageWithoutChangingApprovalOrGeneralValidation() throws Exception {
        var base = document();
        var source = base.sources().get(0);
        var pending = new Source(source.id(), source.url(), source.publisher(), null, "PUBLIC", "PENDING", DAY, DAY.plusDays(30));
        Path path = write(withSources(base, List.of(pending)));
        byte[] original = Files.readAllBytes(path);
        assertThat(execute(path, "2026-10-22").code()).isEqualTo(2);
        assertThat(MenuCatalogValidationCommand.execute(new String[]{path.toString(), "--as-of", "2026-10-22"}, new PrintStream(new ByteArrayOutputStream()))).isZero();
        assertThat(Files.readAllBytes(path)).containsExactly(original);
    }

    @Test void blockedAndRestrictedEvidenceCannotBeReactivatedByThisCommand() throws Exception {
        var base = document();
        for (String state : List.of("BLOCKED", "RESTRICTED")) {
            var source = base.sources().get(0);
            var blocked = new Source(source.id(), source.url(), source.publisher(), null,
                    "RESTRICTED".equals(state) ? "RESTRICTED" : "PUBLIC", "BLOCKED".equals(state) ? "BLOCKED" : "PENDING",
                    DAY, DAY.plusDays(30), source.factsOnlyReview());
            assertThat(execute(write(withSources(base, List.of(blocked))), "2026-10-22").code()).as(state).isEqualTo(2);
        }
    }

    @Test void expiryIsCoverageFailureWhileGeneralDocumentRemainsValid() throws Exception {
        Path path = write(document());
        assertThat(execute(path, "2026-11-22").code()).isEqualTo(2);
        assertThat(MenuCatalogValidationCommand.execute(new String[]{path.toString(), "--as-of", "2026-11-22"}, new PrintStream(new ByteArrayOutputStream()))).isZero();
    }

    @Test void validButAmbiguousBrandNamesFailOnlyTheExplicitCoverageAssertion() throws Exception {
        var base = document();
        var first = base.brandMenuScopes().get(0);
        var second = new BrandMenuScope("scope-two", "second", List.of("테스트 브랜드 플러스"), List.of(),
                List.of("other-meal"), "official", List.of(), "VERIFIED", DAY, DAY.plusDays(30));
        Path path = write(withScopes(base, List.of(first, second)));
        assertThat(MenuCatalogValidationCommand.execute(new String[]{path.toString(), "--as-of", "2026-10-22"}, new PrintStream(new ByteArrayOutputStream()))).isZero();
        assertThat(execute(path, "2026-10-22").code()).isEqualTo(2);
    }

    @Test void crossBrandMenuReferencesStillFailSharedGlobalValidation() throws Exception {
        var base = document();
        var scope = new BrandMenuScope("scope-one", "first", List.of("테스트 브랜드"), List.of(),
                List.of("other-meal"), "official", List.of(), "VERIFIED", DAY, DAY.plusDays(30));
        assertThat(execute(write(withScopes(base, List.of(scope))), "2026-10-22").code()).isEqualTo(2);
    }

    @Test void duplicateNormalizedAliasesCannotPassCoverage() throws Exception {
        var base = document();
        var second = new BrandMenuScope("scope-two", "second", List.of("TEST BRAND"), List.of(),
                List.of("other-meal"), "official", List.of(), "VERIFIED", DAY, DAY.plusDays(30));
        assertThat(execute(write(withScopes(base, List.of(base.brandMenuScopes().get(0), second))), "2026-10-22").code()).isEqualTo(2);
    }

    @Test void noBrandScopeIsNotMisreportedAsSuccessfulCoverage() throws Exception {
        assertThat(execute(write(withScopes(document(), List.of())), "2026-10-22").code()).isEqualTo(2);
    }

    @Test void malformedAndAccidentalSecretInputAreNeverEchoed() throws Exception {
        Path path = temporary.resolve("SECRET_ARGUMENT.json");
        Files.writeString(path, "{\"SECRET_UNPUBLISHED\":\"token-value\"}");
        var result = execute(path, "2026-10-22");
        assertThat(result.code()).isEqualTo(2);
        assertThat(result.output()).doesNotContain("SECRET_ARGUMENT", "SECRET_UNPUBLISHED", "token-value", path.toString());
        var output = new ByteArrayOutputStream();
        assertThat(MenuCatalogBrandVerificationCommand.execute(new String[]{}, new PrintStream(output))).isEqualTo(2);
        assertThat(output.toString(StandardCharsets.UTF_8)).doesNotContain("Exception");
    }

    private Result execute(Path path, String asOf) {
        var output = new ByteArrayOutputStream();
        int code = MenuCatalogBrandVerificationCommand.execute(new String[]{path.toString(), "--as-of", asOf}, new PrintStream(output));
        return new Result(code, output.toString(StandardCharsets.UTF_8));
    }
    private Path write(ReviewedMenuCatalogDocument document) throws Exception {
        Path path = temporary.resolve("catalog-" + System.nanoTime() + ".json");
        Files.write(path, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(document)); return path;
    }
    private static ReviewedMenuCatalogDocument document() {
        var review = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "synthetic-review", List.of("MENU_FACTS"), "Self-authored synthetic facts only", DAY, DAY.plusDays(30));
        var source = new Source("official", "https://menus.example.com/facts", "Synthetic publisher", null,
                "PUBLIC", "PENDING", DAY, DAY.plusDays(30), review);
        var first = new BrandMenuScope("scope-one", "first", List.of("테스트 브랜드", "Test Brand"), List.of(),
                List.of("unknown-meal", "partial-meal"), "official", List.of(), "VERIFIED", DAY, DAY.plusDays(30));
        var second = new BrandMenuScope("scope-two", "second", List.of("다른 브랜드", "Other Brand"), List.of(),
                List.of("other-meal"), "official", List.of(), "VERIFIED", DAY, DAY.plusDays(30));
        return new ReviewedMenuCatalogDocument(2, "synthetic.brand-coverage.1", List.of("menus.example.com"), List.of(source),
                List.of(new Brand("first", "First Synthetic"), new Brand("second", "Second Synthetic")),
                List.of(menu("unknown-meal", "first", null), menu("partial-meal", "first", new BigDecimal("12.5")), menu("other-meal", "second", null)),
                List.of(), List.of(first, second));
    }
    private static Menu menu(String id, String brand, BigDecimal protein) {
        return new Menu(id, brand, "SECRET_UNPUBLISHED synthetic menu", null, "UNKNOWN", protein == null ? "UNSPECIFIED" : "PER_MENU", "kcal", "g",
                null, null, protein, null, "official", protein == null ? null : "official", "VERIFIED", DAY, DAY.plusDays(30));
    }
    private static ReviewedMenuCatalogDocument withScopes(ReviewedMenuCatalogDocument base, List<BrandMenuScope> scopes) {
        return new ReviewedMenuCatalogDocument(2, base.catalogVersion(), base.allowedSourceHosts(), base.sources(), base.brands(), base.menus(), base.branches(), scopes);
    }
    private static ReviewedMenuCatalogDocument withSources(ReviewedMenuCatalogDocument base, List<Source> sources) {
        return new ReviewedMenuCatalogDocument(2, base.catalogVersion(), base.allowedSourceHosts(), sources, base.brands(), base.menus(), base.branches(), base.brandMenuScopes());
    }
    private record Result(int code, String output) {}
}
