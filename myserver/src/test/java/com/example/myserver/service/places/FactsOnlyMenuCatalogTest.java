package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonRequest;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.example.myserver.service.places.ReviewedMenuCatalogDocument.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Pure local JSON/projection and mocked selection tests. No Spring, DB, Google or live model calls. */
class FactsOnlyMenuCatalogTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL);
    private static final String PLACE = "SECRET_GOOGLE_PLACE";
    private static final String REVIEW_REASON = "SECRET_REVIEW_RATIONALE_FOR_OPERATORS_ONLY";
    @TempDir Path temporary;

    @Test void schemaOnePendingAndApprovedPathsStayUnchangedAndOnlySchemaTwoAcceptsFactsReviews() throws Exception {
        var pending = simple(1, "PUBLIC", "PENDING", null);
        assertThat(read(pending).activeEntries()).isEmpty();
        assertThat(read(simple(1, "PUBLIC", "APPROVED", null)).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.useBasis()).isEqualTo("APPROVED_SOURCE");
            assertThat(entry.developmentPreview()).isFalse();
        });
        assertInvalid(simple(1, "PUBLIC", "PENDING", bothReview()));
        assertThat(read(simple(2, "PUBLIC", "PENDING", bothReview())).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY");
            assertThat(entry.developmentPreview()).isFalse();
        });
        var legacySource = new Source("source", url("source"), "Synthetic publisher", "v1", "PUBLIC", "PENDING",
                TODAY.minusDays(10), TODAY.plusDays(20));
        assertThat(legacySource.factsOnlyReview()).isNull();
    }

    @Test void reviewedPublicPendingFactsAreEligibleWithoutRewritingApprovalDocumentOrBytes() throws Exception {
        var document = simple(2, "PUBLIC", "PENDING", bothReview());
        Path file = write(document);
        byte[] before = Files.readAllBytes(file);
        var first = ReviewedMenuCatalogReader.read(file, CLOCK);
        var second = ReviewedMenuCatalogReader.read(file, CLOCK);
        assertThat(first).isEqualTo(second);
        assertThat(first.document()).isEqualTo(document);
        assertThat(first.document().sources()).allMatch(source -> "PENDING".equals(source.useApproval()));
        assertThat(first.activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.name()).isEqualTo("Synthetic confirmed meal");
            assertThat(entry.calories()).isEqualByComparingTo("500.5");
            assertThat(entry.protein()).isEqualByComparingTo("35");
            assertThat(entry.carbohydrate()).isNull(); assertThat(entry.fat()).isNull();
            assertThat(entry.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY");
        });
        assertThat(first.report().eligibleMenuCount()).isEqualTo(1);
        assertThat(first.report().activePlaceMenuEntryCount()).isEqualTo(1);
        assertThat(first.report().approvedSourceCount()).isZero();
        assertThat(first.report().factsOnlyReviewedSourceCount()).isEqualTo(1);
        assertThat(first.report().factsOnlyEligibleMenuCount()).isEqualTo(1);
        assertThat(first.report().factsOnlyActivePlaceMenuEntryCount()).isEqualTo(1);
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
    }

    @Test void factsReviewNeverOverridesBlockedUnknownOrRestrictedSources() throws Exception {
        for (String accessibility : List.of("PUBLIC", "UNKNOWN", "RESTRICTED")) {
            for (String approval : List.of("APPROVED", "PENDING", "BLOCKED")) {
                var document = simple(2, accessibility, approval, bothReview());
                boolean permitted = "PUBLIC".equals(accessibility) && !"BLOCKED".equals(approval);
                assertThat(read(document).activeEntries().size()).as("strict %s / %s", accessibility, approval).isEqualTo(permitted ? 1 : 0);
                assertThat(preview(document).activeEntries().size()).as("preview %s / %s", accessibility, approval).isEqualTo(permitted ? 1 : 0);
            }
        }
    }

    @Test void menuAndBranchReviewScopesCannotBeSubstitutedForEachOther() throws Exception {
        assertThat(read(simple(2, "PUBLIC", "PENDING", review(List.of("MENU_FACTS")))).activeEntries()).isEmpty();
        assertThat(read(simple(2, "PUBLIC", "PENDING", review(List.of("BRANCH_FACTS")))).activeEntries()).isEmpty();
        var scoped = multiRoleDocument();
        assertThat(read(scoped).activeEntries()).hasSize(1);
        for (String id : List.of("sale", "nutrition", "menu-support", "branch", "branch-support")) {
            String wrong = id.startsWith("branch") ? "MENU_FACTS" : "BRANCH_FACTS";
            var wrongRole = replaceSource(scoped, id, source -> withReview(source, review(List.of(wrong))));
            assertThat(read(wrongRole).activeEntries()).as("wrong role %s", id).isEmpty();
        }
    }

    @Test void everyMenuNutritionPortionAndBranchSupportingSourceRequiresItsOwnReview() throws Exception {
        var document = multiRoleDocument();
        for (String id : List.of("sale", "nutrition", "menu-support", "branch", "branch-support")) {
            assertThat(read(replaceSource(document, id, source -> withReview(source, null))).activeEntries())
                    .as("missing review %s", id).isEmpty();
        }
        var missingNutrition = read(replaceSource(document, "nutrition", source -> withReview(source, null)));
        // No silent name-only downgrade of an unreviewed published nutrition source.
        assertThat(missingNutrition.activeEntries()).isEmpty();
        assertThat(missingNutrition.document().menus().get(0).calories()).isEqualByComparingTo("500.5");
    }

    @Test void actualReviewDatesNarrowEntryIntervalAndApprovedSourcesDoNotUseRedundantReviews() throws Exception {
        var original = multiRoleDocument();
        List<Source> sources = new ArrayList<>();
        for (int index = 0; index < original.sources().size(); index++) {
            var source = original.sources().get(index);
            var review = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review-" + index,
                    source.id().startsWith("branch") ? List.of("BRANCH_FACTS") : List.of("MENU_FACTS"), REVIEW_REASON,
                    TODAY.minusDays(5 - index), TODAY.plusDays(10 - index));
            sources.add(withReview(source, review));
        }
        var result = read(withSources(original, sources));
        assertThat(result.activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.checkedAt()).isEqualTo(TODAY.minusDays(1));
            assertThat(entry.expiresAt()).isEqualTo(TODAY.plusDays(6));
        });
        var staleUnusedReview = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "unused-review", List.of("MENU_FACTS"),
                REVIEW_REASON, TODAY.minusDays(5), TODAY.minusDays(1));
        assertThat(read(simple(2, "PUBLIC", "APPROVED", staleUnusedReview)).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.useBasis()).isEqualTo("APPROVED_SOURCE");
            assertThat(entry.checkedAt()).isEqualTo(TODAY.minusDays(10));
            assertThat(entry.expiresAt()).isEqualTo(TODAY.plusDays(20));
        });
    }

    @Test void reviewExpiryInclusiveTodayThenPreventsCatalogLookupAndComparisonRefs() throws Exception {
        var todayReview = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "expiring-review", List.of("MENU_FACTS", "BRANCH_FACTS"),
                REVIEW_REASON, TODAY.minusDays(2), TODAY);
        Path file = write(simple(2, "PUBLIC", "PENDING", todayReview));
        var time = new AtomicReference<>(CLOCK.instant());
        Clock clock = mutableClock(time);
        OfficialMenuCatalog catalog = catalog(file, clock);
        var entry = catalog.find(PLACE).get(0);
        String ref = OfficialMenuCatalog.comparisonRef(entry);
        assertThat(catalog.comparisonEntries(List.of(ref))).hasSize(1);
        time.set(TODAY.plusDays(1).atStartOfDay(SEOUL).toInstant());
        assertThat(catalog.find(PLACE)).isEmpty();
        assertThat(catalog.comparisonEntries(List.of(ref))).isEmpty();
        assertThat(ReviewedMenuCatalogReader.read(file, clock).activeEntries()).isEmpty();
    }

    @Test void incompleteInvalidAndOversizedReviewMetadataFailClosed() {
        List<FactsOnlyReview> invalid = new ArrayList<>();
        invalid.add(new FactsOnlyReview(null, "review", List.of("MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("COMPANY_PERMISSION", "review", List.of("MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", null, List.of("MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "bad review id", List.of("MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", null, "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of(), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS", "MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("PHOTOS"), "Reason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), null, TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), " ", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "r".repeat(301), TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "bad\nreason", TODAY, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Reason", null, TODAY.plusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Reason", TODAY, null));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Reason", TODAY.plusDays(1), TODAY.plusDays(2)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Reason", TODAY, TODAY.minusDays(1)));
        invalid.add(new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review", List.of("MENU_FACTS"), "Reason", TODAY, TODAY.plusDays(31)));
        for (var review : invalid) assertInvalid(simple(2, "PUBLIC", "PENDING", review));
    }

    @Test void expiredFactReviewsHoldPendingEvidenceWithoutChangingItsApproval() throws Exception {
        var expired = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "old-review", List.of("MENU_FACTS", "BRANCH_FACTS"),
                REVIEW_REASON, TODAY.minusDays(5), TODAY.minusDays(1));
        var strict = read(simple(2, "PUBLIC", "PENDING", expired));
        assertThat(strict.activeEntries()).isEmpty();
        assertThat(strict.document().sources().get(0).useApproval()).isEqualTo("PENDING");
        assertThat(preview(simple(2, "PUBLIC", "PENDING", expired)).activeEntries()).isEmpty();
        assertThat(preview(simple(2, "PUBLIC", "PENDING", null)).activeEntries()).singleElement()
                .satisfies(entry -> assertThat(entry.developmentPreview()).isTrue());
    }

    @Test void factsReviewDoesNotVerifyMenusBranchesOrCreateExactBindings() throws Exception {
        var original = simple(2, "PUBLIC", "PENDING", bothReview());
        var menu = original.menus().get(0);
        var unverified = new Menu(menu.id(), menu.brandId(), menu.name(), menu.portion(), menu.portionStatus(), menu.nutritionBasis(),
                menu.calorieUnit(), menu.macronutrientUnit(), menu.calories(), menu.carbohydrate(), menu.protein(), menu.fat(),
                menu.sourceId(), menu.nutritionSourceId(), "PENDING", menu.checkedAt(), menu.expiresAt(), menu.supportingSourceIds());
        assertThat(read(withMenu(original, unverified)).activeEntries()).isEmpty();
        var branch = original.branches().get(0);
        var pending = new Branch(branch.id(), branch.brandId(), branch.name(), null, branch.sourceId(), branch.menuIds(), "PENDING",
                branch.checkedAt(), branch.expiresAt(), branch.supportingSourceIds());
        assertThat(read(withBranch(original, pending)).activeEntries()).isEmpty();
        var missingExact = new Branch(branch.id(), branch.brandId(), branch.name(), null, branch.sourceId(), branch.menuIds(), "VERIFIED",
                branch.checkedAt(), branch.expiresAt(), branch.supportingSourceIds());
        assertInvalid(withBranch(original, missingExact));
    }

    @Test void sourceDatesMenuExpiryAndBranchExpiryStillApplyAfterPositiveFactsReview() throws Exception {
        var original = simple(2, "PUBLIC", "PENDING", bothReview());
        var source = original.sources().get(0);
        var expiredSource = new Source(source.id(), source.url(), source.publisher(), source.publicationVersion(), "PUBLIC", "PENDING",
                TODAY.minusDays(10), TODAY.minusDays(1), bothReview());
        assertThat(read(withSources(original, List.of(expiredSource))).activeEntries()).isEmpty();
        var menu = original.menus().get(0);
        var expiredMenu = new Menu(menu.id(), menu.brandId(), menu.name(), menu.portion(), menu.portionStatus(), menu.nutritionBasis(),
                menu.calorieUnit(), menu.macronutrientUnit(), menu.calories(), menu.carbohydrate(), menu.protein(), menu.fat(),
                menu.sourceId(), menu.nutritionSourceId(), "VERIFIED", TODAY.minusDays(10), TODAY.minusDays(1));
        assertThat(read(withMenu(original, expiredMenu)).activeEntries()).isEmpty();
        var branch = original.branches().get(0);
        assertThat(read(withBranch(original, new Branch(branch.id(), branch.brandId(), branch.name(), branch.placeId(), branch.sourceId(),
                branch.menuIds(), "VERIFIED", TODAY.minusDays(10), TODAY.minusDays(1)))).activeEntries()).isEmpty();
    }

    @Test void previewOnlyPendingFactsRemainUnavailableToAutomaticAiAndExplicitReviewIsNotPreview() throws Exception {
        var document = simple(2, "PUBLIC", "PENDING", null);
        Path file = write(document);
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(file.toString()); properties.setDevelopmentPreviewEnabled(true);
        var environment = new MockEnvironment().withProperty("server.address", "127.0.0.1"); environment.setActiveProfiles("local-dining");
        var catalog = new OfficialMenuCatalog(properties, CLOCK, environment);
        assertThat(catalog.find(PLACE)).singleElement().satisfies(entry -> {
            assertThat(entry.developmentPreview()).isTrue(); assertThat(entry.useBasis()).isEqualTo("DEVELOPMENT_PREVIEW");
        });
        var generator = mock(MenuComparisonGenerator.class);
        var service = new AutomaticMenuPersonalizationService(catalog, generator, ReviewedMenuCatalogReader.mapper(), CLOCK, true, Duration.ofSeconds(1));
        try { assertThat(service.compare(7L, 2, context(), places()).status()).isEqualTo("NO_ELIGIBLE_MENUS"); }
        finally { service.close(); }
        verifyNoInteractions(generator);
        assertThat(preview(simple(2, "PUBLIC", "PENDING", bothReview())).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.developmentPreview()).isFalse(); assertThat(entry.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY");
        });
    }

    @Test void unknownPhotosDescriptionsAndOriginalDocumentFieldsAreRejectedWithoutEchoingTheirContent() throws Exception {
        for (String field : List.of("photoUrl", "photos", "introduction", "description", "originalTableHtml", "originalPdf")) {
            ObjectNode root = ReviewedMenuCatalogReader.mapper().valueToTree(simple(2, "PUBLIC", "PENDING", bothReview()));
            ((ObjectNode) root.path("menus").get(0)).put(field, "SECRET_ORIGINAL_CONTENT_NOT_ALLOWED");
            Path file = temporary.resolve(UUIDName.next() + ".json");
            Files.write(file, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(root));
            assertThatThrownBy(() -> ReviewedMenuCatalogReader.read(file, CLOCK)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageNotContaining("SECRET_ORIGINAL_CONTENT_NOT_ALLOWED");
        }
    }

    @Test void missingPortionsAndPartialNutritionKeepNullAndUnitsAndValueBoundsAreNotRelaxed() throws Exception {
        var original = simple(2, "PUBLIC", "PENDING", bothReview());
        var partial = new Menu("menu", "brand", "Synthetic confirmed meal", null, "UNKNOWN", "PER_MENU", "kcal", "g",
                null, null, new BigDecimal("35"), null, "source", "source", "VERIFIED", TODAY.minusDays(10), TODAY.plusDays(20));
        assertThat(read(withMenu(original, partial)).activeEntries()).singleElement().satisfies(entry -> {
            assertThat(entry.portion()).isNull(); assertThat(entry.portionStatus()).isEqualTo("UNKNOWN");
            assertThat(entry.calories()).isNull(); assertThat(entry.carbohydrate()).isNull(); assertThat(entry.fat()).isNull();
            assertThat(entry.protein()).isEqualByComparingTo("35"); assertThat(entry.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY");
        });
        var invalid = new Menu("menu", "brand", "Synthetic meal", "1 portion", "KNOWN", "PER_PORTION", "kJ", "mg",
                new BigDecimal("500"), null, null, null, "source", "source", "VERIFIED", TODAY.minusDays(10), TODAY.plusDays(20));
        assertInvalid(withMenu(original, invalid));
        var negative = new Menu("menu", "brand", "Synthetic meal", "1 portion", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("-1"), null, null, null, "source", "source", "VERIFIED", TODAY.minusDays(10), TODAY.plusDays(20));
        assertInvalid(withMenu(original, negative));
    }

    @Test void sourceReviewsDoNotBypassLegacyIdentityCollisionsOrExactPlaceLookup() throws Exception {
        Path file = write(simple(2, "PUBLIC", "PENDING", bothReview()));
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(file.toString());
        var catalog = new OfficialMenuCatalog(properties, CLOCK);
        assertThat(catalog.find(PLACE)).hasSize(1);
        assertThat(catalog.find(PLACE + "-other")).isEmpty();
        assertThat(catalog.find(PLACE.toLowerCase())).isEmpty();
        properties.setAllowedSourceHosts(List.of("menus.example.com"));
        properties.setEntries(List.of(new Entry(PLACE, "menu", "Legacy meal", "1 portion", url("legacy"), TODAY, TODAY.plusDays(2), 500, null, null, null)));
        assertThatThrownBy(() -> new OfficialMenuCatalog(properties, CLOCK)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("충돌");
    }

    @Test void validationAndCliAreReproducibleAndDoNotModifyEitherOldOrReviewedVersions() throws Exception {
        Path original = write(simple(1, "PUBLIC", "PENDING", null));
        byte[] originalBytes = Files.readAllBytes(original);
        Path reviewed = write(simple(2, "PUBLIC", "PENDING", bothReview()));
        byte[] reviewedBytes = Files.readAllBytes(reviewed);
        var first = ReviewedMenuCatalogReader.read(reviewed, CLOCK);
        assertThat(ReviewedMenuCatalogReader.read(reviewed, CLOCK)).isEqualTo(first);
        var output = new ByteArrayOutputStream();
        assertThat(MenuCatalogValidationCommand.execute(new String[]{reviewed.toString(), "--as-of", TODAY.toString()}, new PrintStream(output))).isZero();
        JsonNode report = ReviewedMenuCatalogReader.mapper().readTree(output.toByteArray());
        assertThat(report.path("activePlaceMenuEntryCount").asInt()).isEqualTo(1);
        assertThat(report.path("sha256").asText()).isEqualTo(first.report().sha256());
        assertThat(ReviewedMenuCatalogReader.read(original, CLOCK).activeEntries()).isEmpty();
        assertThat(Files.readAllBytes(original)).isEqualTo(originalBytes);
        assertThat(Files.readAllBytes(reviewed)).isEqualTo(reviewedBytes);
    }

    @Test void factualRuntimeFeedsRankerManualAndAutomaticComparisonWithoutOriginalContentOrReviewMetadata() throws Exception {
        var document = simple(2, "PUBLIC", "PENDING", bothReview());
        var catalog = catalog(write(document), CLOCK);
        var entry = catalog.find(PLACE).get(0);
        var ranker = new DiningRecommendationRanker(catalog);
        var card = ranker.rankDiscovery(places(), context()).restaurants().get(0);
        assertThat(card.recommendedMenus()).singleElement().satisfies(menu -> {
            assertThat(menu.name()).isEqualTo(entry.name()); assertThat(menu.calories()).isEqualByComparingTo("500.5");
            assertThat(menu.useBasis()).isEqualTo("PUBLIC_FACTS_ONLY"); assertThat(menu.developmentPreview()).isFalse();
        });
        var json = ReviewedMenuCatalogReader.mapper();
        var contexts = mock(PersonalDiningContextService.class); when(contexts.create(7L)).thenReturn(context());
        var generator = mock(MenuComparisonGenerator.class);
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}");
        String ref = OfficialMenuCatalog.comparisonRef(entry);
        var manual = new MenuComparisonService(catalog, contexts, generator, json, true);
        assertThat(manual.compare(7L, new MenuComparisonRequest(List.of(ref), 1)).status()).isEqualTo("COMPARED");
        var automatic = new AutomaticMenuPersonalizationService(catalog, generator, json, CLOCK, true, Duration.ofSeconds(1));
        try { assertThat(automatic.compare(7L, 2, context(), places()).status()).isEqualTo("COMPARED"); }
        finally { automatic.close(); }
        var captured = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator, times(2)).generate(captured.capture());
        for (var input : captured.getAllValues()) {
            assertThat(input.menus()).singleElement().satisfies(menu -> {
                assertThat(menu.officialName()).isEqualTo(entry.name()); assertThat(menu.calories()).isEqualByComparingTo("500.5");
                assertThat(menu.carbohydrate()).isNull(); assertThat(menu.fat()).isNull();
            });
            String payload = json.writeValueAsString(input);
            assertThat(payload).doesNotContain(REVIEW_REASON, "SECRET_SOURCE_PUBLISHER", "SECRET_SOURCE_VERSION", "sourceUrl", "nutritionSourceUrl",
                    "factsOnlyReview", "reviewId", "\"rationale\"", "photoUrl", "photos", "description", "introduction", "originalTable", "originalPdf",
                    PLACE, "SECRET_GOOGLE_NAME", "SECRET_GOOGLE_ADDRESS", "latitude", "longitude", "memberId", ref, "menus.example.com");
        }
        assertThat(captured.getAllValues().get(0).recordContext()).isNull();
        assertThat(captured.getAllValues().get(1).recordContext()).isNotNull();
        assertThat(document.sources().get(0).useApproval()).isEqualTo("PENDING");
    }

    @Test void reviewExpiresWhileModelWorksAndValidatedSelectionsAreNotPublished() throws Exception {
        var review = new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "one-day", List.of("MENU_FACTS", "BRANCH_FACTS"), REVIEW_REASON,
                TODAY.minusDays(1), TODAY);
        var time = new AtomicReference<>(CLOCK.instant()); Clock clock = mutableClock(time);
        var catalog = catalog(write(simple(2, "PUBLIC", "PENDING", review)), clock);
        var generator = mock(MenuComparisonGenerator.class);
        when(generator.generate(any())).thenAnswer(call -> {
            time.set(TODAY.plusDays(1).atStartOfDay(SEOUL).toInstant());
            return "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}";
        });
        var service = new AutomaticMenuPersonalizationService(catalog, generator, ReviewedMenuCatalogReader.mapper(), clock, true, Duration.ofSeconds(1));
        try {
            assertThat(service.compare(7L, 2, context(), places()).status()).isEqualTo("NO_ELIGIBLE_MENUS");
            assertThat(service.compare(7L, 2, context(), places()).rankings()).isEmpty();
            verify(generator).generate(any());
        } finally { service.close(); }
    }

    private ReviewedMenuCatalogReader.Result read(ReviewedMenuCatalogDocument document) throws Exception { return ReviewedMenuCatalogReader.read(write(document), CLOCK); }
    private ReviewedMenuCatalogReader.Result preview(ReviewedMenuCatalogDocument document) throws Exception { return ReviewedMenuCatalogReader.readForDevelopmentPreview(write(document), CLOCK); }
    private Path write(ReviewedMenuCatalogDocument document) throws Exception {
        Path file = temporary.resolve(UUIDName.next() + ".json");
        Files.write(file, ReviewedMenuCatalogReader.mapper().writeValueAsBytes(document)); return file;
    }
    private static void assertInvalid(ReviewedMenuCatalogDocument document) {
        assertThatThrownBy(() -> ReviewedMenuCatalogReader.validate(document, CLOCK, "synthetic-hash")).isInstanceOf(IllegalArgumentException.class);
    }
    private static FactsOnlyReview bothReview() { return review(List.of("MENU_FACTS", "BRANCH_FACTS")); }
    private static FactsOnlyReview review(List<String> scopes) {
        return new FactsOnlyReview("PUBLIC_FACTUAL_INFORMATION", "review-facts-v1", scopes, REVIEW_REASON, TODAY.minusDays(1), TODAY.plusDays(10));
    }
    private static Source source(String id, String accessibility, String approval, FactsOnlyReview review) {
        return new Source(id, url(id), "SECRET_SOURCE_PUBLISHER", "SECRET_SOURCE_VERSION", accessibility, approval,
                TODAY.minusDays(10), TODAY.plusDays(20), review);
    }
    private static Source withReview(Source source, FactsOnlyReview review) {
        return new Source(source.id(), source.url(), source.publisher(), source.publicationVersion(), source.publicAccessibility(),
                source.useApproval(), source.checkedAt(), source.expiresAt(), review);
    }
    private static String url(String id) { return "https://menus.example.com/" + id; }
    private static ReviewedMenuCatalogDocument simple(int schema, String accessibility, String approval, FactsOnlyReview review) {
        return document(schema, List.of(source("source", accessibility, approval, review)),
                menu("source", "source", List.of()), branch("source", List.of()));
    }
    private static ReviewedMenuCatalogDocument multiRoleDocument() {
        return document(2, List.of(source("sale", "PUBLIC", "PENDING", review(List.of("MENU_FACTS"))),
                source("nutrition", "PUBLIC", "PENDING", review(List.of("MENU_FACTS"))),
                source("menu-support", "PUBLIC", "PENDING", review(List.of("MENU_FACTS"))),
                source("branch", "PUBLIC", "PENDING", review(List.of("BRANCH_FACTS"))),
                source("branch-support", "PUBLIC", "PENDING", review(List.of("BRANCH_FACTS")))),
                menu("sale", "nutrition", List.of("menu-support")), branch("branch", List.of("branch-support")));
    }
    private static Menu menu(String sale, String nutrition, List<String> support) {
        return new Menu("menu", "brand", "Synthetic confirmed meal", "225 g · dressing excluded", "KNOWN", "PER_PORTION", "kcal", "g",
                new BigDecimal("500.5"), null, new BigDecimal("35"), null, sale, nutrition, "VERIFIED", TODAY.minusDays(10), TODAY.plusDays(20), support);
    }
    private static Branch branch(String source, List<String> support) {
        return new Branch("branch", "brand", "Synthetic exact branch", PLACE, source, List.of("menu"), "VERIFIED",
                TODAY.minusDays(10), TODAY.plusDays(20), support);
    }
    private static ReviewedMenuCatalogDocument document(int schema, List<Source> sources, Menu menu, Branch branch) {
        return new ReviewedMenuCatalogDocument(schema, "facts-only.synthetic-v1", List.of("menus.example.com"), sources,
                List.of(new Brand("brand", "Synthetic brand")), List.of(menu), List.of(branch));
    }
    private static ReviewedMenuCatalogDocument withSources(ReviewedMenuCatalogDocument document, List<Source> sources) {
        return new ReviewedMenuCatalogDocument(document.schemaVersion(), document.catalogVersion(), document.allowedSourceHosts(), sources,
                document.brands(), document.menus(), document.branches());
    }
    private static ReviewedMenuCatalogDocument replaceSource(ReviewedMenuCatalogDocument document, String id, UnaryOperator<Source> transform) {
        return withSources(document, document.sources().stream().map(source -> id.equals(source.id()) ? transform.apply(source) : source).toList());
    }
    private static ReviewedMenuCatalogDocument withMenu(ReviewedMenuCatalogDocument document, Menu menu) {
        return new ReviewedMenuCatalogDocument(document.schemaVersion(), document.catalogVersion(), document.allowedSourceHosts(), document.sources(),
                document.brands(), List.of(menu), document.branches());
    }
    private static ReviewedMenuCatalogDocument withBranch(ReviewedMenuCatalogDocument document, Branch branch) {
        return new ReviewedMenuCatalogDocument(document.schemaVersion(), document.catalogVersion(), document.allowedSourceHosts(), document.sources(),
                document.brands(), document.menus(), List.of(branch));
    }
    private static OfficialMenuCatalog catalog(Path path, Clock clock) {
        var properties = new OfficialMenuCatalogProperties(); properties.setCatalogPath(path.toString());
        return new OfficialMenuCatalog(properties, clock);
    }
    private static Clock mutableClock(AtomicReference<Instant> time) {
        return new Clock() {
            public ZoneId getZone() { return SEOUL; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
    }
    private static Personalization context() {
        return new Personalization("READY", TODAY, 2000, new BigDecimal("70"), TODAY, new BigDecimal("65"),
                new Today(true, 1, 600L, new BigDecimal("70"), new BigDecimal("20"), new BigDecimal("15"), false, null),
                new Recent(TODAY.minusDays(6), TODAY, 7, 3, new BigDecimal("1600"), new BigDecimal("150"), new BigDecimal("80"), new BigDecimal("55"), 0, 0),
                "TODAY_RECORDS", List.of(), List.of(),
                new DiningRecordContext(null, List.of(new FoodObservation(0, "LUNCH", "Synthetic recorded food")), 1, false, List.of(), 0, false, List.of()));
    }
    private static NearbyRestaurantsResponse places() {
        return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(new NearbyRestaurantsResponse.Restaurant(
                PLACE, "SECRET_GOOGLE_NAME", "SECRET_GOOGLE_ADDRESS", 37.5, 127, 100, "https://maps.google.com/", List.of(), List.of("restaurant"))));
    }
    private static final class UUIDName { private static String next() { return java.util.UUID.randomUUID().toString(); } }
}
