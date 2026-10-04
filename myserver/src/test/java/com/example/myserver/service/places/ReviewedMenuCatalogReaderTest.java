package com.example.myserver.service.places;

import com.example.myserver.service.places.ReviewedMenuCatalogDocument.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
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

class ReviewedMenuCatalogReaderTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);
    private static final Clock CLOCK = clock(TODAY);
    @TempDir Path temporary;

    @Test void approvedExactBindingProjectsSharedMenuWithoutDuplicatingSourceRecordsAndPreservesDecimalFacts() throws Exception {
        var menu = menu("KNOWN", "225 g · dressing excluded", "PER_PORTION", "322.9", "35.1");
        var original = document(source("APPROVED", TODAY), menu, branch("VERIFIED", "exact-place", TODAY));
        var result = read(original);
        assertThat(result.activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.calories()).isEqualByComparingTo("322.9");
            assertThat(entry.carbohydrate()).isNull();
            assertThat(entry.protein()).isEqualByComparingTo("35.1");
            assertThat(entry.nutritionSourceUrl()).isEqualTo("https://menus.example.com/facts");
            assertThat(entry.portionStatus()).isEqualTo("KNOWN");
        });
        assertThat(result.report().activePlaceMenuEntryCount()).isEqualTo(1);
        assertThat(result.report().eligibleMenuCount()).isEqualTo(1);
        assertThat(result.report().verifiedIdentityBranchCount()).isEqualTo(1);
    }

    @Test void unknownPortionAndOnlyOfficialProteinStayAvailableWithOtherValuesNull() throws Exception {
        var result = read(document(source("APPROVED", TODAY), menu("UNKNOWN", null, "PER_MENU", null, "35"), branch("VERIFIED", "exact-place", TODAY)));
        assertThat(result.activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.portion()).isNull(); assertThat(entry.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(entry.calories()).isNull(); assertThat(entry.carbohydrate()).isNull(); assertThat(entry.fat()).isNull();
            assertThat(entry.protein()).isEqualByComparingTo("35");
        });
    }

    @Test void accessiblePendingSourceIsCollectedAndHeldWithoutBeingActivated() throws Exception {
        var result = read(document(source("PENDING", TODAY), menu("KNOWN", "1 unit", "PER_PORTION", "500", null), branch("VERIFIED", "exact-place", TODAY)));
        assertThat(result.activeEntries()).isEmpty();
        assertThat(result.report().collectedMenuCount()).isEqualTo(1);
        assertThat(result.report().heldMenuCount()).isEqualTo(1);
        assertThat(result.report().heldMenuReasons()).containsEntry("SOURCE_NOT_APPROVED", 1);
        assertThat(result.reservedIdentities()).containsExactly("exact-place/menu");
    }

    @Test void pendingBranchWithoutGoogleIdentityIsValidDraftNotAnActiveRestaurant() throws Exception {
        var result = read(document(source("APPROVED", TODAY), menu("KNOWN", "1 unit", "PER_PORTION", "500", null), branch("PENDING", null, TODAY)));
        assertThat(result.activeEntries()).isEmpty();
        assertThat(result.report().eligibleMenuCount()).isEqualTo(1);
        assertThat(result.report().activeBranchCount()).isZero();
        assertThat(result.report().verifiedIdentityBranchCount()).isZero();
        assertThat(result.report().heldBranchReasons()).containsEntry("BRANCH_UNVERIFIED", 1);
    }

    @Test void futureChecksInvalidIntervalsAndMissingVerifiedIdentityFailEvenForPendingSource() {
        assertInvalid(document(source("PENDING", TODAY.plusDays(1)), defaultMenu(), branch("PENDING", null, TODAY)));
        assertInvalid(document(source("PENDING", TODAY), defaultMenu(), branch("VERIFIED", null, TODAY)));
        var tooLong = new Source("source", "https://menus.example.com/facts", "Synthetic publisher", null, "PUBLIC", "PENDING", TODAY, TODAY.plusDays(31));
        assertInvalid(document(tooLong, defaultMenu(), branch("PENDING", null, TODAY)));
        var backwards = new Source("source", "https://menus.example.com/facts", "Synthetic publisher", null, "PUBLIC", "PENDING", TODAY, TODAY.minusDays(1));
        assertInvalid(document(backwards, defaultMenu(), branch("PENDING", null, TODAY)));
    }

    @Test void expiredEvidenceCannotReenterRuntimeAfterRestartAndCountsRemainExplicit() throws Exception {
        var doc = document(source("APPROVED", TODAY.minusDays(8)), defaultMenu(), branch("VERIFIED", "exact-place", TODAY));
        var expired = new Source("source", "https://menus.example.com/facts", "Synthetic publisher", "v1", "PUBLIC", "APPROVED", TODAY.minusDays(8), TODAY.minusDays(1));
        doc = document(expired, defaultMenu(), branch("VERIFIED", "exact-place", TODAY));
        var result = read(doc);
        assertThat(result.activeEntries()).isEmpty();
        assertThat(result.report().expiredMenuCount()).isEqualTo(1);
        assertThat(result.report().heldMenuCount()).isZero();
        assertThat(result.report().heldBranchReasons()).containsEntry("EXPIRED", 1);
    }

    @Test void separateNutritionSourceMustAlsoBeApprovedAndCurrent() throws Exception {
        var menu = new Menu("menu", "brand", "Synthetic menu", "1 portion", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("500.5"), null, new BigDecimal("35"), null, "source", "nutrition", "VERIFIED", TODAY, TODAY.plusDays(30));
        var pendingNutrition = new Source("nutrition", "https://nutrition.example.com/item", "Synthetic publisher", "v2", "PUBLIC", "PENDING", TODAY, TODAY.plusDays(30));
        var doc = new ReviewedMenuCatalogDocument(1, "2026-10-04.1", List.of("menus.example.com", "nutrition.example.com"),
                List.of(source("APPROVED", TODAY), pendingNutrition), List.of(new Brand("brand", "Synthetic brand")), List.of(menu),
                List.of(branch("VERIFIED", "exact-place", TODAY)));
        assertThat(read(doc).activeEntries()).isEmpty();
        var approvedNutrition = new Source("nutrition", pendingNutrition.url(), pendingNutrition.publisher(), pendingNutrition.publicationVersion(), "PUBLIC", "APPROVED", TODAY.minusDays(1), TODAY.plusDays(20));
        var approved = new ReviewedMenuCatalogDocument(1, doc.catalogVersion(), doc.allowedSourceHosts(), List.of(source("APPROVED", TODAY), approvedNutrition), doc.brands(), doc.menus(), doc.branches());
        assertThat(read(approved).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.nutritionSourceUrl()).isEqualTo("https://nutrition.example.com/item");
            assertThat(entry.checkedAt()).isEqualTo(TODAY);
            assertThat(entry.expiresAt()).isEqualTo(TODAY.plusDays(20));
        });
    }

    @Test void duplicateIdsBadReferencesCrossBrandAndDuplicateExactPlaceIdsFail() {
        var good = document(source("APPROVED", TODAY), defaultMenu(), branch("VERIFIED", "exact-place", TODAY));
        assertInvalid(new ReviewedMenuCatalogDocument(1, good.catalogVersion(), good.allowedSourceHosts(), List.of(good.sources().get(0), good.sources().get(0)), good.brands(), good.menus(), good.branches()));
        assertInvalid(new ReviewedMenuCatalogDocument(1, good.catalogVersion(), good.allowedSourceHosts(), good.sources(), good.brands(), List.of(defaultMenu(), defaultMenu()), good.branches()));
        var missing = new Branch("branch", "brand", "Synthetic branch", "exact-place", "source", List.of("missing"), "VERIFIED", TODAY, TODAY.plusDays(30));
        assertInvalid(document(source("APPROVED", TODAY), defaultMenu(), missing));
        var cross = new Branch("branch", "other", "Synthetic branch", "exact-place", "source", List.of("menu"), "VERIFIED", TODAY, TODAY.plusDays(30));
        assertInvalid(new ReviewedMenuCatalogDocument(1, good.catalogVersion(), good.allowedSourceHosts(), good.sources(), List.of(new Brand("brand", "one"), new Brand("other", "two")), good.menus(), List.of(cross)));
        var duplicatePlace = new Branch("different-branch", "brand", "Another branch", "exact-place", "source", List.of("menu"), "VERIFIED", TODAY, TODAY.plusDays(30));
        assertInvalid(new ReviewedMenuCatalogDocument(1, good.catalogVersion(), good.allowedSourceHosts(), good.sources(), good.brands(), good.menus(), List.of(good.branches().get(0), duplicatePlace)));
    }

    @Test void supportingPortionAndNutritionEvidenceMustBeResolvedApprovedAndCurrent() throws Exception {
        var original = defaultMenu();
        var supported = new Menu(original.id(), original.brandId(), original.name(), original.portion(), original.portionStatus(),
                original.nutritionBasis(), original.calorieUnit(), original.macronutrientUnit(), original.calories(), original.carbohydrate(),
                original.protein(), original.fat(), original.sourceId(), original.nutritionSourceId(), original.verificationStatus(),
                original.checkedAt(), original.expiresAt(), List.of("portion-source"));
        var base = document(source("APPROVED", TODAY), supported, branch("VERIFIED", "exact-place", TODAY));
        assertInvalid(base);
        Source portion = new Source("portion-source", "https://menus.example.com/portion-notes", "Synthetic publisher", "notes-v1", "PUBLIC", "PENDING", TODAY.minusDays(2), TODAY.plusDays(10));
        var pending = new ReviewedMenuCatalogDocument(1, base.catalogVersion(), base.allowedSourceHosts(), List.of(base.sources().get(0), portion), base.brands(), base.menus(), base.branches());
        assertThat(read(pending).activeEntries()).isEmpty();
        portion = new Source(portion.id(), portion.url(), portion.publisher(), portion.publicationVersion(), "PUBLIC", "APPROVED", portion.checkedAt(), portion.expiresAt());
        var approved = new ReviewedMenuCatalogDocument(1, base.catalogVersion(), base.allowedSourceHosts(), List.of(base.sources().get(0), portion), base.brands(), base.menus(), base.branches());
        assertThat(read(approved).activeEntries()).singleElement().satisfies(entry -> assertThat(entry.expiresAt()).isEqualTo(TODAY.plusDays(10)));
        assertThat(ReviewedMenuCatalogReader.read(write(approved), clock(TODAY.plusDays(11))).report().expiredMenuCount()).isEqualTo(1);
    }

    @Test void unitsUnsafeUrlsInvalidNutritionUnknownStatesAndSchemaVersionsFailClosed() {
        var base = defaultMenu();
        var badUnit = new Menu(base.id(), base.brandId(), base.name(), base.portion(), base.portionStatus(), base.nutritionBasis(), "kj", "mg", base.calories(), base.carbohydrate(), base.protein(), base.fat(), base.sourceId(), base.nutritionSourceId(), base.verificationStatus(), base.checkedAt(), base.expiresAt());
        assertInvalid(document(source("PENDING", TODAY), badUnit, branch("PENDING", null, TODAY)));
        assertInvalid(document(source("PENDING", TODAY), menu("UNKNOWN", "1 invented serving", "PER_MENU", null, "35"), branch("PENDING", null, TODAY)));
        for (String url : List.of("http://menus.example.com/facts", "https://127.0.0.1/facts", "https://menus.example.com.evil.example/facts", "https://user@menus.example.com/facts", "https://menus.example.com/facts#fragment")) {
            var unsafe = new Source("source", url, "Synthetic publisher", null, "PUBLIC", "PENDING", TODAY, TODAY.plusDays(30));
            assertInvalid(document(unsafe, base, branch("PENDING", null, TODAY)));
        }
        for (String amount : List.of("-1", "10000.001", "1.0001")) assertInvalid(document(source("PENDING", TODAY), menu("KNOWN", "1 unit", "PER_PORTION", amount, null), branch("PENDING", null, TODAY)));
        assertInvalid(document(source("AUTO_APPROVED", TODAY), base, branch("PENDING", null, TODAY)));
        var good = document(source("PENDING", TODAY), base, branch("PENDING", null, TODAY));
        assertInvalid(new ReviewedMenuCatalogDocument(2, good.catalogVersion(), good.allowedSourceHosts(), good.sources(), good.brands(), good.menus(), good.branches()));
    }

    @Test void repeatValidationHasIdenticalHashAndPreviousVersionCanBeLoadedWithoutState() throws Exception {
        Path one = write(document(source("APPROVED", TODAY), defaultMenu(), branch("VERIFIED", "exact-place", TODAY)));
        var first = ReviewedMenuCatalogReader.read(one, CLOCK);
        assertThat(ReviewedMenuCatalogReader.read(one, CLOCK)).isEqualTo(first);
        var old = new ReviewedMenuCatalogDocument(1, "previous.1", first.document().allowedSourceHosts(), first.document().sources(), first.document().brands(), first.document().menus(), first.document().branches());
        var oldResult = read(old);
        assertThat(oldResult.report().catalogVersion()).isEqualTo("previous.1");
        assertThat(oldResult.activeEntries()).isEqualTo(first.activeEntries());
        assertThat(oldResult.report().sha256()).isNotEqualTo(first.report().sha256());
        var later = ReviewedMenuCatalogReader.read(one, clock(TODAY.plusDays(31)));
        assertThat(later.activeEntries()).isEmpty();
    }

    @Test void cliOutputsOnlyJsonAndDoesNotRewriteOrApproveTheFile() throws Exception {
        Path file = write(document(source("PENDING", TODAY), defaultMenu(), branch("PENDING", null, TODAY)));
        byte[] original = Files.readAllBytes(file);
        var bytes = new ByteArrayOutputStream();
        assertThat(MenuCatalogValidationCommand.execute(new String[]{file.toString(), "--as-of", TODAY.toString()}, new PrintStream(bytes))).isZero();
        var json = ReviewedMenuCatalogReader.mapper().readTree(bytes.toByteArray());
        assertThat(json.path("valid").asBoolean()).isTrue();
        assertThat(json.path("asOfDate").asText()).isEqualTo("2026-10-04");
        assertThat(json.path("heldMenuCount").asInt()).isEqualTo(1);
        assertThat(json.path("activePlaceMenuEntryCount").asInt()).isZero();
        assertThat(Files.readAllBytes(file)).isEqualTo(original);
        bytes.reset();
        assertThat(MenuCatalogValidationCommand.execute(new String[]{file.toString(), "--unsupported"}, new PrintStream(bytes))).isEqualTo(2);
        assertThat(ReviewedMenuCatalogReader.mapper().readTree(bytes.toByteArray()).path("valid").asBoolean()).isFalse();
    }

    @Test void jsonUnknownFieldsDuplicateKeysAndTrailingDocumentsAreRejectedWithoutEchoingInput() throws Exception {
        for (String content : List.of("{\"schemaVersion\":1,\"secret\":\"never-echo-this\"}", "{\"schemaVersion\":1,\"schemaVersion\":1}", "{} {}", "{\"schemaVersion\":1.5}", "{\"schemaVersion\":\"1\"}")) {
            Path file = temporary.resolve("malformed.json"); Files.writeString(file, content);
            assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(file, CLOCK)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("never-echo-this");
        }
    }

    @Test void cliReasonMapsKeepManifestOrderAndAreImmutableForReproducibleJsonAcrossProcesses() throws Exception {
        Menu a = new Menu("a", "brand", "Synthetic a", "1 portion", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("500"), null, null, null, "source", "source", "VERIFIED", TODAY, TODAY.plusDays(30));
        Menu b = new Menu("b", "brand", "Synthetic b", "1 portion", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("500"), null, null, null, "source", "source", "PENDING", TODAY, TODAY.plusDays(30));
        Menu c = new Menu("c", "brand", "Synthetic c", "1 portion", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("500"), null, null, null, "source", "source", "VERIFIED", TODAY.minusDays(4), TODAY.minusDays(1));
        Branch one = new Branch("one", "brand", "Synthetic pending", null, "source", List.of("a"), "PENDING", TODAY, TODAY.plusDays(30));
        Branch two = new Branch("two", "brand", "Synthetic held", "place-two", "source", List.of("b"), "VERIFIED", TODAY, TODAY.plusDays(30));
        Branch three = new Branch("three", "brand", "Synthetic expired", "place-three", "source", List.of("c"), "VERIFIED", TODAY.minusDays(3), TODAY.minusDays(1));
        var document = new ReviewedMenuCatalogDocument(1, "reason-order.1", List.of("menus.example.com"), List.of(source("PENDING", TODAY)),
                List.of(new Brand("brand", "Synthetic brand")), List.of(a, b, c), List.of(one, two, three));
        var report = read(document).report();
        assertThat(report.heldMenuReasons().keySet()).containsExactly("SOURCE_NOT_APPROVED", "MENU_UNVERIFIED", "EXPIRED");
        assertThat(report.heldBranchReasons().keySet()).containsExactly("BRANCH_UNVERIFIED", "SOURCE_NOT_APPROVED", "EXPIRED");
        assertThatThrownBy(() -> report.heldMenuReasons().put("new-reason", 1)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> report.heldBranchReasons().put("new-reason", 1)).isInstanceOf(UnsupportedOperationException.class);
        String first = ReviewedMenuCatalogReader.mapper().writeValueAsString(report);
        String second = ReviewedMenuCatalogReader.mapper().writeValueAsString(read(document).report());
        assertThat(first).isEqualTo(second);
        assertThat(first.indexOf("SOURCE_NOT_APPROVED")).isLessThan(first.indexOf("MENU_UNVERIFIED"));
    }

    private ReviewedMenuCatalogReader.Result read(ReviewedMenuCatalogDocument doc) throws Exception { return ReviewedMenuCatalogReader.read(write(doc), CLOCK); }
    private Path write(ReviewedMenuCatalogDocument doc) throws Exception {
        Path file = Files.createTempFile(temporary, "catalog-", ".json");
        ReviewedMenuCatalogReader.mapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), doc); return file;
    }
    private void assertInvalid(ReviewedMenuCatalogDocument doc) { assertThatThrownBy(() -> ReviewedMenuCatalogReader.validate(doc, CLOCK, "test-hash")).isInstanceOf(IllegalArgumentException.class); }
    private static ReviewedMenuCatalogDocument document(Source source, Menu menu, Branch branch) {
        return new ReviewedMenuCatalogDocument(1, "2026-10-04.1", List.of("menus.example.com"), List.of(source), List.of(new Brand("brand", "Synthetic brand")), List.of(menu), List.of(branch));
    }
    private static Source source(String approval, LocalDate checked) { return new Source("source", "https://menus.example.com/facts", "Synthetic publisher", "fixture.1", "PUBLIC", approval, checked, checked.plusDays(30)); }
    private static Menu defaultMenu() { return menu("KNOWN", "1 fixture portion", "PER_PORTION", "500", "35"); }
    private static Menu menu(String status, String portion, String basis, String calories, String protein) {
        return new Menu("menu", "brand", "Synthetic menu", portion, status, basis, "kcal", "g", decimal(calories), null, decimal(protein), null,
                "source", calories != null || protein != null ? "source" : null, "VERIFIED", TODAY, TODAY.plusDays(30));
    }
    private static Branch branch(String status, String placeId, LocalDate checked) { return new Branch("branch", "brand", "Synthetic branch", placeId, "source", List.of("menu"), status, checked, checked.plusDays(30)); }
    private static BigDecimal decimal(String value) { return value == null ? null : new BigDecimal(value); }
    private static Clock clock(LocalDate date) { ZoneId zone = ZoneId.of("Asia/Seoul"); return Clock.fixed(date.atStartOfDay(zone).toInstant(), zone); }
}
