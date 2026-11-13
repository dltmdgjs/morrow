package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

/** First valid catalog result is an editable default. This pure model never issues a save request. */
public final class FoodPhotoReviewTest {
    private static final String POLICY_VERSION = "reviewed-food-identities-2026-11-07-v1";

    @Test public void everyImageConfidenceImmediatelyUsesFirstCatalogServingAndCalculatesWithoutSaving() {
        for (String confidence : new String[]{"HIGH", "MEDIUM", "LOW"}) {
            JsonObject candidate = food(7); candidate.addProperty("servingWeight", "61.30");
            FoodPhotoReview review = review(confidence, candidate); var item = review.items.get(0);
            assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertEquals("61.3", item.amount);
            assertTrue(item.isConfirmed()); assertTrue(item.isDefaultSelection()); assertTrue(review.ready());
            assertEquals(confidence, item.confidence); assertDecimal("123", review.preview(member()).calories);
            assertEquals(0, review.quickConfirmCount()); assertEquals(0, review.confirmQuickCandidates());
        }
    }

    @Test public void firstValidatedCandidateWinsOverSuggestedIdLowestIdOrAnExactDisplayName() {
        JsonObject first = namedFood(99, "DB 첫 후보"); first.addProperty("calories", "500"); first.addProperty("servingWeight", "150");
        JsonObject later = namedFood(1, "사진 음식");
        JsonObject response = resolved("사진 음식", "HIGH", "REFERENCE_READY", "reviewed-food", 1L,
                choice("reviewed-food", "사진 음식", 1L, 99, 1), first, later);
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals(99, FoodPhotoReview.masterId(item.selected)); assertEquals("150", item.amount);
        assertDecimal("750", review.preview(member()).calories); assertTrue(item.isDefaultSelection());
        assertEquals(List.of(99L, 1L), ids(item));
    }

    @Test public void invalidCandidatesAreSkippedBeforeChoosingTheFirstUsableResult() {
        JsonObject bad = food(7); bad.add("protein", JsonNull.INSTANCE);
        JsonObject response = response("LOW", bad, food(8), food(9)); detection(response).getAsJsonArray("candidates").add(0);
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals(List.of(8L, 9L), ids(item)); assertEquals(8, FoodPhotoReview.masterId(item.selected));
        assertTrue(item.isDefaultSelection()); assertDecimal("200", review.preview(member()).calories);
    }

    @Test public void lowConfidenceTypeAndProfileStatusesStillReceiveEditableFirstDefaults() {
        for (String status : new String[]{"TYPE_REQUIRED", "PROFILE_REQUIRED"}) {
            JsonObject response = resolved("냉면", "LOW", status, "noodle-naengmyeon", null,
                    choice("noodle-naengmyeon", "냉면", null, 7, 8), namedFood(7, "물냉면"), namedFood(8, "비빔냉면"));
            FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
            assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertTrue(item.isDefaultSelection());
            assertEquals("LOW", item.confidence); assertTrue(review.ready()); assertDecimal("200", review.preview(member()).calories);
            item.select(item.candidates.get(1)); assertEquals(8, FoodPhotoReview.masterId(item.selected));
            assertFalse(item.isDefaultSelection()); assertEquals(List.of(7L, 8L), ids(item));
        }
    }

    @Test public void preparationRequiredIsAHintAndDoesNotRejectACompleteGenericEggDefaultOrCorrection() {
        for (String name : new String[]{"계란", "달걀", " 계 란 ", "달\u00a0걀"}) {
            JsonObject response = namedResponse(name, "HIGH", namedFood(7, name), namedFood(8, "삶은 계란"));
            detection(response).addProperty("preparationRequired", true);
            FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
            assertTrue(item.preparationRequired); assertTrue(item.isDefaultSelection()); assertTrue(review.ready());
            assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertDecimal("200", review.preview(member()).calories);
            item.select(namedFood(9, "달걀")); assertTrue(item.isConfirmed()); assertFalse(item.isDefaultSelection());
        }
    }

    @Test public void unmatchedAndInvalidNutritionAreExcludedWithoutZeroOrInventedValues() {
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
            JsonObject invalid = food(7); invalid.add(key, JsonNull.INSTANCE);
            FoodPhotoReview review = review("HIGH", invalid); assertTrue(review.items.isEmpty());
            assertEquals(List.of("사진 음식"), review.excludedNames); assertFalse(review.ready()); assertUnavailable(review.preview(member()));
            expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        }
        FoodPhotoReview empty = review("LOW"); assertTrue(empty.items.isEmpty()); assertEquals(List.of("사진 음식"), empty.excludedNames);
        JsonObject incomplete = food(7); incomplete.addProperty("nutritionComplete", false); assertTrue(review("HIGH", incomplete).items.isEmpty());
        incomplete.remove("nutritionComplete"); assertNull(FoodPhotoReview.validatedCandidate(incomplete));
        incomplete.addProperty("nutritionComplete", "true"); assertNull(FoodPhotoReview.validatedCandidate(incomplete));
    }

    @Test public void actualZeroNutritionIsValidAndAvailable() {
        JsonObject candidate = food(7);
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) candidate.addProperty(key, 0);
        FoodPhotoReview review = review("LOW", candidate); assertTrue(review.ready()); assertTrue(review.items.get(0).isDefaultSelection());
        assertDecimal("0", review.preview(member()).calories); assertDecimal("0", review.preview(member()).protein);
    }

    @Test public void everyNumericCandidateFieldMustBeFiniteNonnegativeAndBounded() {
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
            for (String invalid : new String[]{"NaN", "Infinity", "-0.1", "1e2147483647", "1e-2147483647", "999999999", "0.001", ""}) {
                JsonObject candidate = food(7); candidate.addProperty(key, invalid); assertNull(FoodPhotoReview.validatedCandidate(candidate));
            }
            JsonObject candidate = food(7); candidate.addProperty(key, true); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
    }

    @Test public void invalidUnitsOrNutritionBasisDoNotInventGramsOrOneHundred() {
        JsonObject candidate = food(7); candidate.addProperty("baseUnit", "cup"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        candidate = food(7); candidate.remove("baseUnit"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        for (String invalid : new String[]{"0", "-100", "NaN", "Infinity", "1e9999999"}) {
            candidate = food(7); candidate.addProperty("baseAmount", invalid); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
    }

    @Test public void databaseServingQuantityAndMlArePreservedWithoutMassConversion() {
        JsonObject candidate = food(7); candidate.addProperty("baseUnit", "ml"); candidate.addProperty("servingWeight", "250.50");
        var item = review("MEDIUM", candidate).items.get(0);
        assertEquals("250.5", item.amount); assertEquals("ml", FoodCatalogSelection.unit(item.selected));
        assertDecimal("501", item.preview(member()).calories);
        candidate.addProperty("servingWeight", "1e2147483647"); item.select(candidate); assertEquals("100", item.amount);
        assertEquals("ml", FoodCatalogSelection.unit(item.selected));
    }

    @Test public void candidateIdsAreExactPositiveLongsAndNeverDoubleRounded() {
        assertEquals(9007199254740993L, FoodPhotoReview.masterId(review("HIGH", food(9007199254740993L)).items.get(0).selected));
        for (String invalid : new String[]{"0", "-1", "1.5", "1e2", "9223372036854775808", "NaN", "Infinity", "1e2147483647"}) {
            JsonObject candidate = food(7); candidate.addProperty("id", invalid); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
        assertNotNull(FoodPhotoReview.validatedCandidate(food(Long.MAX_VALUE)));
    }

    @Test public void duplicateIdsKeepFirstValidatedProfileAndStableServerOrder() {
        JsonObject first = food(7), duplicate = food(7); duplicate.addProperty("calories", 900);
        FoodPhotoReview review = review("HIGH", first, duplicate, food(8)); var item = review.items.get(0);
        assertEquals(List.of(7L, 8L), ids(item)); assertEquals(7, FoodPhotoReview.masterId(item.selected));
        assertDecimal("200", review.preview(member()).calories);
    }

    @Test public void parsedDefaultsAreSnapshotsAndDoNotMutateTheOriginalResponse() {
        JsonObject response = response("HIGH", food(7), food(8)); JsonObject original = response.deepCopy();
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals(original, response); detection(response).getAsJsonArray("candidates").get(0).getAsJsonObject().addProperty("calories", 900);
        assertDecimal("200", item.preview(member()).calories);
        item.selected.addProperty("protein", 999); assertFalse(item.isConfirmed()); assertFalse(item.isDefaultSelection());
        assertUnavailable(review.preview(member()));
    }

    @Test public void explicitCandidateChangesResetQuantityButDoNotReorderTheOriginalFirstResult() {
        JsonObject first = food(7), second = food(8); second.addProperty("baseUnit", "ml"); second.addProperty("servingWeight", "200");
        JsonObject before = second.deepCopy(); var item = review("LOW", first, second, food(9)).items.get(0);
        item.amount = "175.25"; item.select(item.candidates.get(1));
        assertEquals(8, FoodPhotoReview.masterId(item.selected)); assertEquals("200", item.amount); assertFalse(item.isDefaultSelection());
        assertEquals(List.of(7L, 8L, 9L), ids(item)); assertEquals(before, second);
        second.addProperty("protein", 999); assertDecimal("20", item.preview(member()).protein);
        item.select(item.candidates.get(0)); assertEquals(7, FoodPhotoReview.masterId(item.selected));
        assertFalse(item.isDefaultSelection()); assertEquals("100", item.amount); assertEquals(List.of(7L, 8L, 9L), ids(item));
    }

    @Test public void externalSearchCorrectionsAppendWithoutMovingTheOriginalFirstCandidate() {
        var item = review("LOW", food(7), food(8), food(9), food(10), food(11)).items.get(0);
        item.select(food(99)); assertEquals(List.of(7L, 8L, 9L, 10L, 99L), ids(item));
        assertEquals(99, FoodPhotoReview.masterId(item.selected)); assertFalse(item.isDefaultSelection());
        item.select(food(100)); assertEquals(List.of(7L, 8L, 9L, 10L, 100L), ids(item));
        JsonObject refreshed = food(8); refreshed.addProperty("servingWeight", "80"); item.select(refreshed);
        assertEquals(List.of(7L, 8L, 9L, 10L, 100L), ids(item)); assertEquals("80", item.amount);
    }

    @Test public void invalidExplicitChoiceDoesNotClobberDefaultOrEditedQuantity() {
        var item = review("HIGH", food(7), food(8)).items.get(0); item.amount = "175.25";
        JsonObject selected = item.selected.deepCopy(); JsonObject invalid = food(8); invalid.add("fat", JsonNull.INSTANCE);
        expectInvalid(() -> item.select(invalid)); assertEquals(selected, item.selected); assertEquals("175.25", item.amount);
        assertTrue(item.isDefaultSelection()); assertEquals(List.of(7L, 8L), ids(item));
    }

    @Test public void editedQuantityIsNotResetByReadingDefaultsPreviewOrLegacyQuickActions() {
        FoodPhotoReview review = review("HIGH", food(7)); var item = review.items.get(0); item.amount = "175.25";
        for (int repeat = 0; repeat < 3; repeat++) {
            assertTrue(item.isDefaultSelection()); assertTrue(review.ready()); assertNull(item.quickCandidate());
            assertEquals(0, review.confirmQuickCandidates()); assertDecimal("351", review.preview(member()).calories);
        }
        assertEquals("175.25", item.amount);
    }

    @Test public void explicitlyAcceptingTheSameCandidatePreservesEditedQuantityAndClearsTheDefaultMarker() {
        FoodPhotoReview review = review("LOW", food(7), food(8)); var item = review.items.get(0);
        item.amount = "175.25"; item.select(item.candidates.get(0));
        assertEquals("175.25", item.amount); assertFalse(item.isDefaultSelection()); assertTrue(item.isConfirmed());
        assertEquals(List.of(7L, 8L), ids(item)); assertDecimal("351", review.preview(member()).calories);
        item.amount = ""; item.select(item.candidates.get(0)); assertEquals("", item.amount); assertFalse(review.ready());
    }

    @Test public void aiEstimatedAmountAndNutritionAreIgnoredInDefaultCalculationAndPayload() {
        JsonObject candidate = food(7); candidate.addProperty("estimatedCalories", 999);
        JsonObject response = response("HIGH", candidate); detection(response).addProperty("amount", 800);
        response.addProperty("estimatedCalories", 5000); FoodPhotoReview review = FoodPhotoReview.parse(response);
        var item = review.items.get(0); assertEquals("100", item.amount); assertFalse(item.selected.has("estimatedCalories"));
        assertDecimal("200", review.preview(member()).calories);
        JsonObject payload = review.buildPayload(LocalDate.now(), "LUNCH");
        assertEquals(Set.of("date", "mealType", "items"), payload.keySet());
        assertEquals(Set.of("foodMasterId", "amount"), payload.getAsJsonArray("items").get(0).getAsJsonObject().keySet());
    }

    @Test public void everyDetectedDefaultContributesToTheImmediateTotalAndExistingBatchShape() {
        JsonObject response = response("HIGH", food(7)); detection(response).getAsJsonArray("candidates").get(0).getAsJsonObject().addProperty("servingWeight", "60");
        response.getAsJsonArray("detections").add(response("LOW", food(8)).getAsJsonArray("detections").get(0));
        FoodPhotoReview review = FoodPhotoReview.parse(response); assertTrue(review.ready());
        assertDecimal("320", review.preview(member()).calories); assertDecimal("32", review.preview(member()).carbohydrate);
        assertDecimal("16", review.preview(member()).protein); assertDecimal("8", review.preview(member()).fat);
        JsonObject payload = review.buildPayload(LocalDate.now().minusDays(2), "DINNER");
        assertEquals(2, payload.getAsJsonArray("items").size()); assertFalse(payload.toString().contains("calories"));
        assertFalse(payload.toString().contains("foodName")); assertFalse(payload.toString().contains("selectionStatus"));
    }

    @Test public void mixedMatchedAndExcludedFoodsCalculateAndBuildOnlyExistingCatalogSelections() {
        JsonObject response = namedResponse("햄버거", "HIGH", food(7));
        response.getAsJsonArray("detections").add(namedResponse("김치", "HIGH").getAsJsonArray("detections").get(0));
        FoodPhotoReview review = FoodPhotoReview.parse(response); assertEquals(1, review.items.size());
        assertEquals(List.of("김치"), review.excludedNames); assertTrue(review.ready()); assertDecimal("200", review.preview(member()).calories);
        assertEquals(1, review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items").size());
    }

    @Test public void addingAManualFoodDoesNotInventASelectionOrPermitPartialTotals() {
        FoodPhotoReview review = review("HIGH", food(7)); var manual = review.addManual();
        assertNull(manual.selected); assertEquals("", manual.amount); assertFalse(manual.isDefaultSelection()); assertFalse(manual.isConfirmed());
        assertFalse(review.ready()); assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        manual.select(food(8)); assertTrue(review.ready()); assertFalse(manual.isDefaultSelection()); assertDecimal("400", review.preview(member()).calories);
    }

    @Test public void publicManualDraftFieldsCannotBypassTheValidatedSelectionSnapshot() {
        FoodPhotoReview review = review("LOW"); var item = review.addManual(); item.selected = food(7); item.amount = "100";
        assertFalse(item.isConfirmed()); assertFalse(item.isDefaultSelection()); assertFalse(item.ready()); assertUnavailable(item.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void replacingOrMutatingSelectedDefaultsRequiresAValidatedSelectionAgain() {
        FoodPhotoReview review = review("HIGH", food(7)); var item = review.items.get(0); item.selected = food(8);
        assertFalse(item.isConfirmed()); assertFalse(item.isDefaultSelection()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        item.select(food(8)); assertTrue(review.ready()); item.selected.addProperty("calories", 900);
        assertFalse(item.isConfirmed()); assertUnavailable(review.preview(member()));
        item.select(food(8)); assertTrue(review.ready()); assertDecimal("200", review.preview(member()).calories);
        review.items.set(0, null); assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void invalidAmountsCannotBeReadyOrSentIncludingHostileExponents() {
        for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "1.001", "1000000", "1e2147483647", "1e-2147483647"}) {
            FoodPhotoReview review = review("HIGH", food(7)); review.items.get(0).amount = invalid;
            assertFalse(review.ready()); assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "BREAKFAST"));
        }
    }

    @Test public void quantitiesCannotOverflowStoredNutrientsOrCalories() {
        JsonObject candidate = food(7); candidate.addProperty("baseAmount", 1); candidate.addProperty("protein", "99999999");
        FoodPhotoReview review = review("HIGH", candidate); assertFalse(review.ready()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        candidate = food(7); candidate.addProperty("baseAmount", 1); candidate.addProperty("calories", "99999999");
        FoodPhotoReview calorieOverflow = review("HIGH", candidate); calorieOverflow.items.get(0).amount = "100";
        assertFalse(calorieOverflow.ready());
    }

    @Test public void dateAndMealStillUseExistingRequestValidation() {
        FoodPhotoReview review = review("HIGH", food(7));
        try { review.buildPayload(LocalDate.now().plusDays(1), "LUNCH"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("date", expected.field); }
        try { review.buildPayload(LocalDate.now(), "OTHER"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("mealType", expected.field); }
        try { review.buildPayload(null, "LUNCH"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("date", expected.field); }
    }

    @Test public void missingOrMalformedEnvelopeIsNotAnEmptyOrZeroAnalysis() {
        expectInvalid(() -> FoodPhotoReview.parse(null)); expectInvalid(() -> FoodPhotoReview.parse(new JsonObject()));
        JsonObject wrong = new JsonObject(); wrong.addProperty("detections", "not-list"); expectInvalid(() -> FoodPhotoReview.parse(wrong));
        JsonObject malformed = response("HIGH"); malformed.getAsJsonArray("detections").add(123); expectInvalid(() -> FoodPhotoReview.parse(malformed));
        for (String key : new String[]{"detectedName", "confidence", "candidates"}) {
            JsonObject response = response("HIGH", food(7)); detection(response).remove(key); expectInvalid(() -> FoodPhotoReview.parse(response));
        }
        for (String confidence : new String[]{"high", "UNKNOWN", "", "HIGHHIGH"}) expectInvalid(() -> FoodPhotoReview.parse(response(confidence, food(7))));
    }

    @Test public void malformedPreparationMetadataDoesNotWeakenTheResponseShapeValidation() {
        for (var malformed : new com.google.gson.JsonElement[]{JsonNull.INSTANCE, new com.google.gson.JsonPrimitive("true"),
                new com.google.gson.JsonPrimitive(1), new JsonArray(), new JsonObject()}) {
            JsonObject response = response("HIGH", food(7)); detection(response).add("preparationRequired", malformed);
            expectInvalid(() -> FoodPhotoReview.parse(response));
        }
    }

    @Test public void responseAndManualItemLimitsRemainBounded() {
        JsonObject response = new JsonObject(); JsonArray detections = new JsonArray();
        for (int i = 0; i < 11; i++) detections.add(response("LOW").getAsJsonArray("detections").get(0));
        response.add("detections", detections); expectInvalid(() -> FoodPhotoReview.parse(response));
        expectInvalid(() -> review("HIGH", food(1), food(2), food(3), food(4), food(5), food(6)));
        FoodPhotoReview review = review("LOW"); for (int i = 0; i < 10; i++) review.addManual();
        expectInvalid(review::addManual); review.items.add(review.items.get(0)); assertFalse(review.ready());
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void emptyAnalysisCannotSaveUntilUserAddsAnActualCatalogFood() {
        JsonObject response = new JsonObject(); response.add("detections", new JsonArray()); FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertTrue(review.items.isEmpty()); assertFalse(review.ready()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH")); review.addManual().select(food(7)); assertTrue(review.ready());
    }

    @Test public void malformedMetadataCannotInjectItsSuggestedIdQuantityOrNutritionIntoTheFirstDefault() {
        for (String field : new String[]{"selectionStatus", "canonicalFoodId", "suggestedFoodMasterId", "referenceBasis",
                "catalogPolicyVersion", "selectionRequired", "choices"}) {
            JsonObject response = referenceResponse(); detection(response).add(field, JsonNull.INSTANCE);
            assertValidatedFirstDefault(response, 7);
            response = referenceResponse(); detection(response).remove(field); assertValidatedFirstDefault(response, 7);
        }
        JsonObject response = referenceResponse(); detection(response).addProperty("suggestedFoodMasterId", "999999999999999999999");
        detection(response).addProperty("amount", 800); detection(response).addProperty("calories", 9000); assertValidatedFirstDefault(response, 7);
        JsonObject invalid = food(7); invalid.addProperty("protein", "NaN");
        response = resolved("사진 음식", "LOW", "REFERENCE_READY", "reviewed-food", 7L,
                choice("reviewed-food", "사진 음식", 7L, 7, 8), invalid, food(8)); assertValidatedFirstDefault(response, 8);
    }

    @Test public void legacyAndUnknownVersionsDoNotChangeTheFirstValidatedDefaultOrApproveMetadata() {
        for (String version : new String[]{POLICY_VERSION, "reviewed-food-identities-2026-11-07-v2", "bad-version", ""}) {
            JsonObject response = referenceResponse(); detection(response).addProperty("catalogPolicyVersion", version);
            assertValidatedFirstDefault(response, 7);
            if (!POLICY_VERSION.equals(version)) assertTrue(FoodPhotoReview.parse(response).items.get(0).catalogChoices().isEmpty());
        }
        JsonObject legacy = resolved("사진 음식", "HIGH", "LEGACY", null, null, null, food(7));
        detection(legacy).add("referenceBasis", JsonNull.INSTANCE); detection(legacy).add("catalogPolicyVersion", JsonNull.INSTANCE);
        assertValidatedFirstDefault(legacy, 7);
        detection(legacy).addProperty("catalogPolicyVersion", "bad-version"); assertValidatedFirstDefault(legacy, 7);
    }

    @Test public void noCatalogIdentityCanUseExistingExactCandidatesButNotInventUnavailableOnes() {
        JsonObject response = resolved("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null, food(7));
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertTrue(item.noCatalogMatch()); assertTrue(item.isDefaultSelection()); assertEquals(7, FoodPhotoReview.masterId(item.selected));
        assertTrue(review.ready()); assertDecimal("200", review.preview(member()).calories);
        response = resolved("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null);
        review = FoodPhotoReview.parse(response); assertTrue(review.items.isEmpty()); assertEquals(List.of("등록 전 음식"), review.excludedNames);
        assertFalse(review.ready()); assertUnavailable(review.preview(member()));
    }

    @Test public void malformedNoCatalogMatchMetadataIsNotPresentedAsAReviewedIdentity() {
        for (String field : new String[]{"canonicalFoodId", "suggestedFoodMasterId", "selectionRequired", "choices", "catalogPolicyVersion"}) {
            JsonObject response = resolved("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null, food(7));
            if ("canonicalFoodId".equals(field)) detection(response).addProperty(field, "unknown-food");
            if ("suggestedFoodMasterId".equals(field)) detection(response).addProperty(field, 7);
            if ("selectionRequired".equals(field)) detection(response).addProperty(field, false);
            if ("choices".equals(field)) detection(response).getAsJsonArray(field).add(choice("unknown-food", "등록 전 음식", null, 7));
            if ("catalogPolicyVersion".equals(field)) detection(response).addProperty(field, "reviewed-food-identities-2026-11-07-v2");
            assertFalse(FoodPhotoReview.parse(response).items.get(0).noCatalogMatch()); assertValidatedFirstDefault(response, 7);
        }
    }

    @Test public void catalogGroupsRemainReadOnlySnapshotsWithoutChangingTheAutomaticSelection() {
        JsonObject response = resolved("냉면", "HIGH", "TYPE_REQUIRED", "noodle-naengmyeon", null,
                choice("noodle-water", "물냉면", null, 7, 8), namedFood(7, "물냉면"), namedFood(8, "물냉면"));
        JsonObject original = response.deepCopy(); var item = FoodPhotoReview.parse(response).items.get(0);
        var group = item.catalogChoices().get(0); var values = item.candidatesFor(group); values.get(0).addProperty("protein", 999);
        assertDecimal("10", item.candidatesFor(group).get(0).get("protein").getAsBigDecimal());
        try { group.candidateIds.add(99L); fail(); } catch (UnsupportedOperationException expected) { }
        try { item.catalogChoices().clear(); fail(); } catch (UnsupportedOperationException expected) { }
        assertEquals(7, FoodPhotoReview.masterId(item.selected)); assertTrue(item.isDefaultSelection()); assertEquals(original, response);
    }

    @Test public void reviewedReferenceHintsRemainStrictEvenThoughFirstDefaultNeedsNoReferenceApproval() {
        JsonObject reference = food(7), conflicting = food(8); conflicting.addProperty("calories", "500");
        JsonObject response = resolved("사진 음식", "HIGH", "REFERENCE_READY", "reviewed-food", 7L,
                choice("reviewed-food", "사진 음식", 7L, 7, 8), conflicting, reference);
        var item = FoodPhotoReview.parse(response).items.get(0); assertEquals(8, FoodPhotoReview.masterId(item.selected));
        assertTrue(item.isDefaultSelection()); assertNull(item.referenceFor(item.catalogChoices().get(0))); assertEquals("", item.referenceBasis(reference));
        assertDecimal("500", item.preview(member()).calories);
    }

    private static void assertValidatedFirstDefault(JsonObject response, long id) {
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals(id, FoodPhotoReview.masterId(item.selected)); assertTrue(item.isDefaultSelection()); assertEquals("100", item.amount);
        assertTrue(review.ready()); assertDecimal("200", review.preview(member()).calories); assertEquals(0, review.confirmQuickCandidates());
        JsonObject entry = review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(id, entry.get("foodMasterId").getAsLong()); assertEquals(Set.of("foodMasterId", "amount"), entry.keySet());
    }
    private static List<Long> ids(FoodPhotoReview.Item item) { return item.candidates.stream().map(FoodPhotoReview::masterId).toList(); }
    private static FoodPhotoReview review(String confidence, JsonObject... foods) { return FoodPhotoReview.parse(response(confidence, foods)); }
    private static JsonObject referenceResponse() {
        return resolved("사진 음식", "HIGH", "REFERENCE_READY", "reviewed-food", 7L,
                choice("reviewed-food", "사진 음식", 7L, 7), food(7));
    }
    private static JsonObject resolved(String name, String confidence, String status, String canonical, Long suggested,
            JsonObject choice, JsonObject... candidates) {
        JsonObject response = namedResponse(name, confidence, candidates), detection = detection(response);
        detection.addProperty("selectionStatus", status); detection.addProperty("canonicalFoodId", canonical);
        detection.addProperty("suggestedFoodMasterId", suggested);
        detection.addProperty("referenceBasis", "REFERENCE_READY".equals(status) ? "기본 참고 영양" : "음식 종류나 영양 기준을 선택해주세요.");
        detection.addProperty("catalogPolicyVersion", POLICY_VERSION); detection.addProperty("selectionRequired", !"REFERENCE_READY".equals(status));
        JsonArray choices = new JsonArray(); if (choice != null) choices.add(choice); detection.add("choices", choices); return response;
    }
    private static JsonObject choice(String canonical, String label, Long suggested, long... candidateIds) {
        JsonObject value = new JsonObject(); value.addProperty("canonicalFoodId", canonical); value.addProperty("label", label);
        value.addProperty("suggestedFoodMasterId", suggested); JsonArray ids = new JsonArray();
        for (long id : candidateIds) ids.add(id); value.add("candidateIds", ids); return value;
    }
    private static JsonObject namedResponse(String name, String confidence, JsonObject... foods) {
        JsonObject response = response(confidence, foods); detection(response).addProperty("detectedName", name); return response;
    }
    private static JsonObject response(String confidence, JsonObject... foods) {
        JsonObject response = new JsonObject(), detection = new JsonObject(); detection.addProperty("detectedName", "사진 음식");
        detection.addProperty("confidence", confidence); JsonArray candidates = new JsonArray(); for (JsonObject food : foods) candidates.add(food);
        detection.add("candidates", candidates); JsonArray detections = new JsonArray(); detections.add(detection); response.add("detections", detections); return response;
    }
    private static JsonObject detection(JsonObject response) { return response.getAsJsonArray("detections").get(0).getAsJsonObject(); }
    private static JsonObject namedFood(long id, String name) { JsonObject food = food(id); food.addProperty("name", name); return food; }
    private static JsonObject food(long id) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("name", "검증 음식");
        value.addProperty("baseUnit", "g"); value.addProperty("baseAmount", "100"); value.addProperty("calories", "200");
        value.addProperty("carbohydrate", "20"); value.addProperty("protein", "10"); value.addProperty("fat", "5"); value.addProperty("nutritionComplete", true); return value;
    }
    private static JsonObject member() { JsonObject value = new JsonObject(); value.addProperty("profileCompleted", true); value.addProperty("dailyCalorieGoal", 2000); return value; }
    private static void assertDecimal(String expected, BigDecimal actual) { assertNotNull(actual); assertEquals(0, new BigDecimal(expected).compareTo(actual)); }
    private static void assertUnavailable(FoodNutritionPreview.Preview value) { assertFalse(value.quantityValid); assertNull(value.calories); assertNull(value.carbohydrate); assertNull(value.protein); assertNull(value.fat); }
    private static void expectInvalid(Runnable action) { try { action.run(); fail("Invalid draft must not build a record"); } catch (FoodPhotoReview.Invalid expected) { } }
}
