package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public final class FoodPhotoReviewTest {
    private static final String POLICY_VERSION = "reviewed-food-identities-2026-11-07-v1";
    @Test public void everyImageConfidenceRequiresExplicitFoodConfirmationBeforeCalculation() {
        for (String confidence : new String[]{"HIGH", "MEDIUM", "LOW"}) {
            JsonObject candidate = food(7); candidate.addProperty("servingWeight", "61.30");
            FoodPhotoReview review = review(confidence, candidate);
            var item = review.items.get(0);
            assertNull(item.selected); assertEquals("", item.amount); assertFalse(item.isConfirmed());
            assertFalse(review.ready()); assertUnavailable(item.preview(member())); assertUnavailable(review.preview(member()));
            expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
            item.select(item.candidates.get(0));
            assertEquals("61.3", item.amount); assertTrue(item.isConfirmed()); assertTrue(review.ready());
            assertEquals(confidence, item.confidence); assertEquals(7, FoodPhotoReview.masterId(item.selected));
            assertDecimal("123", item.preview(member()).calories);
        }
    }

    @Test public void lowNeverAutoSelectsEvenWhenDatabaseCandidateIsComplete() {
        FoodPhotoReview review = review("LOW", food(1));
        assertNull(review.items.get(0).selected); assertEquals("", review.items.get(0).amount);
        assertFalse(review.ready()); assertNull(review.preview(member()).calories);
        review.items.get(0).select(food(1));
        assertEquals("LOW", review.items.get(0).confidence); assertTrue(review.ready());
    }

    @Test public void unmatchedDetectionIsExcludedWithoutInventingNutritionOrRequiringSearch() {
        FoodPhotoReview review = review("HIGH");
        assertTrue(review.items.isEmpty()); assertEquals(java.util.List.of("사진 음식"), review.excludedNames);
        assertFalse(review.ready()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        review.addManual().select(food(99)); assertTrue(review.ready());
    }

    @Test public void partialNutritionAndFlagFalseAreNeverReplacedByZero() {
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
            JsonObject candidate = food(1); candidate.add(key, JsonNull.INSTANCE);
            FoodPhotoReview review = review("HIGH", candidate);
            assertTrue(review.items.isEmpty()); assertEquals(java.util.List.of("사진 음식"), review.excludedNames);
            assertUnavailable(review.preview(member())); assertFalse(review.ready());
        }
        JsonObject candidate = food(1); candidate.addProperty("nutritionComplete", false);
        assertTrue(review("HIGH", candidate).items.isEmpty());
        candidate.remove("nutritionComplete"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        candidate.addProperty("nutritionComplete", "true"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
    }

    @Test public void actualZeroNutritionRemainsValidRatherThanMissing() {
        JsonObject candidate = food(1);
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) candidate.addProperty(key, 0);
        var item = confirmedReview("HIGH", candidate).items.get(0);
        assertTrue(item.ready()); assertDecimal("0", item.preview(member()).calories);
        assertDecimal("0", item.preview(member()).protein);
    }

    @Test public void finiteNonnegativeBoundedNutritionIsRequiredForEveryCandidate() {
        for (String invalid : new String[]{"NaN", "Infinity", "-0.1", "1e2147483647", "1e-2147483647", "999999999", "0.001", ""}) {
            JsonObject candidate = food(1); candidate.addProperty("fat", invalid);
            assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
        JsonObject candidate = food(1); candidate.addProperty("protein", true);
        assertNull(FoodPhotoReview.validatedCandidate(candidate));
    }

    @Test public void invalidUnitsOrBasisDoNotInventGramsOrOneHundred() {
        JsonObject candidate = food(1); candidate.addProperty("baseUnit", "cup"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        candidate = food(1); candidate.remove("baseUnit"); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        for (String basis : new String[]{"0", "-100", "NaN", "Infinity", "1e9999999"}) {
            candidate = food(1); candidate.addProperty("baseAmount", basis); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
    }

    @Test public void invalidServingFallsBackToProvidedBasisAndVolumeIsNotConverted() {
        JsonObject candidate = food(1); candidate.addProperty("baseUnit", "ml"); candidate.addProperty("servingWeight", "250.50");
        var item = confirmedReview("MEDIUM", candidate).items.get(0);
        assertEquals("250.5", item.amount); assertEquals("ml", FoodCatalogSelection.unit(item.selected));
        candidate.addProperty("servingWeight", "1e2147483647"); item.select(candidate); assertEquals("100", item.amount);
    }

    @Test public void candidateIDsAreExactPositiveLongsAndNeverDoubleRounded() {
        JsonObject candidate = food(9007199254740993L);
        assertEquals(9007199254740993L, FoodPhotoReview.masterId(confirmedReview("HIGH", candidate).items.get(0).selected));
        for (String invalid : new String[]{"0", "-1", "1.5", "1e2", "9223372036854775808", "NaN", "Infinity", "1e2147483647"}) {
            candidate = food(1); candidate.addProperty("id", invalid); assertNull(FoodPhotoReview.validatedCandidate(candidate));
        }
        candidate = food(Long.MAX_VALUE); assertNotNull(FoodPhotoReview.validatedCandidate(candidate));
    }

    @Test public void duplicateCandidateIDsAreCollapsedWithoutMergingNutrition() {
        JsonObject one = food(1), another = food(1); another.addProperty("calories", 900);
        FoodPhotoReview review = review("HIGH", one, another, food(2));
        assertEquals(2, review.items.get(0).candidates.size());
        assertUnavailable(review.preview(member())); review.items.get(0).select(review.items.get(0).candidates.get(0));
        assertDecimal("200", review.items.get(0).preview(member()).calories);
    }

    @Test public void choosingAnotherCatalogResetsQuantityAndDoesNotMutateSource() {
        JsonObject original = food(1); JsonObject before = original.deepCopy();
        var item = confirmedReview("HIGH", original).items.get(0); item.amount = "175.25";
        JsonObject second = food(2); second.addProperty("baseUnit", "ml"); second.addProperty("servingWeight", "200");
        item.select(second); assertEquals("200", item.amount); assertEquals(before, original);
        second.addProperty("protein", "999"); assertDecimal("20", item.preview(member()).protein);
    }

    @Test public void extraAIAmountOrNutritionFieldsAreIgnoredAndNeverSaved() {
        JsonObject candidate = food(1); candidate.addProperty("estimatedCalories", 999);
        JsonObject response = response("HIGH", candidate);
        response.getAsJsonArray("detections").get(0).getAsJsonObject().addProperty("amount", 800);
        response.addProperty("estimatedCalories", 5000);
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertNull(review.items.get(0).selected); assertEquals("", review.items.get(0).amount);
        review.items.get(0).select(review.items.get(0).candidates.get(0));
        assertEquals("100", review.items.get(0).amount); assertFalse(review.items.get(0).selected.has("estimatedCalories"));
        JsonObject request = review.buildPayload(LocalDate.now(), "LUNCH");
        assertEquals(Set.of("date", "mealType", "items"), request.keySet());
        assertEquals(Set.of("foodMasterId", "amount"), request.getAsJsonArray("items").get(0).getAsJsonObject().keySet());
    }

    @Test public void batchPayloadSupportsMultipleReviewedFoodsWithNoManualNutrition() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1)); var second = review.addManual(); second.select(food(2)); second.amount = "50.25";
        JsonObject payload = review.buildPayload(LocalDate.now().minusDays(2), "DINNER");
        assertEquals(2, payload.getAsJsonArray("items").size());
        assertEquals("50.25", payload.getAsJsonArray("items").get(1).getAsJsonObject().get("amount").getAsString());
        assertFalse(payload.toString().contains("calories")); assertFalse(payload.toString().contains("foodName"));
    }

    @Test public void portionAndTotalsMatchExistingEditorRoundingAndGoals() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1)); review.items.get(0).amount = "60";
        var second = review.addManual(); second.select(food(2)); second.amount = "50";
        assertDecimal("120", review.items.get(0).preview(member()).calories);
        var total = review.preview(member());
        assertDecimal("220", total.calories); assertDecimal("22", total.carbohydrate);
        assertDecimal("11", total.protein); assertDecimal("5.5", total.fat);
        assertDecimal("2000", total.calorieGoal); assertTrue(total.hasGoals);
    }

    @Test public void incompleteItemMakesWholePreviewUnavailableInsteadOfPartialTotal() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1)); review.addManual();
        var total = review.preview(member()); assertNull(total.calories); assertNull(total.carbohydrate); assertFalse(total.quantityValid);
    }

    @Test public void invalidAmountsCannotBeReadyOrSentIncludingHostileExponent() {
        for (String invalid : new String[]{"", "0", "-1", "NaN", "Infinity", "1.001", "1000000", "1e2147483647", "1e-2147483647"}) {
            FoodPhotoReview review = confirmedReview("HIGH", food(1)); review.items.get(0).amount = invalid;
            assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "BREAKFAST"));
        }
    }

    @Test public void quantityCannotOverflowStoredNutrientsOrCalories() {
        JsonObject candidate = food(1); candidate.addProperty("baseAmount", 1); candidate.addProperty("protein", "99999999");
        FoodPhotoReview review = confirmedReview("HIGH", candidate); assertFalse(review.ready());
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        candidate = food(1); candidate.addProperty("baseAmount", 1); candidate.addProperty("calories", "99999999");
        var item = confirmedReview("HIGH", candidate).items.get(0); item.amount = "100"; assertFalse(item.ready());
    }

    @Test public void publicDraftMutationsAreRevalidatedAtTheSaveBoundary() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1)); review.items.get(0).selected.add("fat", JsonNull.INSTANCE);
        assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        review.items.set(0, null); assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void missingOrMalformedEnvelopeIsNotAcceptedAsEmptyDetection() {
        expectInvalid(() -> FoodPhotoReview.parse(null)); expectInvalid(() -> FoodPhotoReview.parse(new JsonObject()));
        JsonObject wrongShape = new JsonObject(); wrongShape.addProperty("detections", "not-list"); expectInvalid(() -> FoodPhotoReview.parse(wrongShape));
        JsonObject malformed = response("HIGH"); malformed.getAsJsonArray("detections").add(123);
        final JsonObject badItem = malformed; expectInvalid(() -> FoodPhotoReview.parse(badItem));
    }

    @Test public void wrongNamesConfidenceAndCandidateShapeAreRejected() {
        for (String key : new String[]{"detectedName", "confidence", "candidates"}) {
            JsonObject response = response("HIGH", food(1)); response.getAsJsonArray("detections").get(0).getAsJsonObject().remove(key);
            expectInvalid(() -> FoodPhotoReview.parse(response));
        }
        for (String confidence : new String[]{"high", "UNKNOWN", "", "HIGHHIGH"}) expectInvalid(() -> FoodPhotoReview.parse(response(confidence, food(1))));
    }

    @Test public void limitsRejectExcessResponsesInsteadOfSilentlyTruncating() {
        JsonObject response = new JsonObject(); JsonArray detections = new JsonArray();
        for (int index = 0; index < 11; index++) detections.add(response("LOW").getAsJsonArray("detections").get(0));
        response.add("detections", detections); expectInvalid(() -> FoodPhotoReview.parse(response));
        expectInvalid(() -> review("HIGH", food(1), food(2), food(3), food(4), food(5), food(6)));
    }

    @Test public void emptyAnalysisIsLegitimateButCannotSaveUntilUserAddsFood() {
        JsonObject response = new JsonObject(); response.add("detections", new JsonArray()); FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertTrue(review.items.isEmpty()); assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        review.addManual().select(food(1)); assertTrue(review.ready());
    }

    @Test public void manualItemCountAndMutatedCountRemainBounded() {
        FoodPhotoReview review = review("LOW");
        for (int i = 0; i < 10; i++) review.addManual(); expectInvalid(review::addManual);
        review.items.add(review.items.get(0)); assertFalse(review.ready()); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void invalidDateOrMealReusesExistingRequestValidation() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1));
        try { review.buildPayload(LocalDate.now().plusDays(1), "LUNCH"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("date", expected.field); }
        try { review.buildPayload(LocalDate.now(), "OTHER"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("mealType", expected.field); }
        try { review.buildPayload(null, "LUNCH"); fail(); } catch (RecordPayloads.Invalid expected) { assertEquals("date", expected.field); }
    }

    @Test public void settingPublicSelectionAndAmountDoesNotBypassExplicitConfirmation() {
        for (String confidence : new String[]{"HIGH", "MEDIUM", "LOW"}) {
            FoodPhotoReview review = review(confidence, food(1));
            var item = review.items.get(0); item.selected = food(1); item.amount = "100";
            assertFalse(item.isConfirmed()); assertFalse(item.ready()); assertFalse(review.ready());
            assertUnavailable(item.preview(member())); assertUnavailable(review.preview(member()));
            expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        }
    }

    @Test public void replacingOrMutatingConfirmedCatalogRequiresAnotherExplicitSelection() {
        FoodPhotoReview review = confirmedReview("HIGH", food(1)); var item = review.items.get(0);
        item.selected = food(2);
        assertFalse(item.isConfirmed()); assertUnavailable(item.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        item.select(food(2)); assertTrue(item.ready());
        item.selected.addProperty("calories", 900);
        assertFalse(item.isConfirmed()); assertUnavailable(item.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        item.select(food(2)); assertDecimal("200", item.preview(member()).calories);
    }

    @Test public void allDetectedFoodsMustBeConfirmedBeforeTotalsOrBatchSave() {
        JsonObject response = response("HIGH", food(1));
        response.getAsJsonArray("detections").add(response("MEDIUM", food(2)).getAsJsonArray("detections").get(0));
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        review.items.get(0).select(review.items.get(0).candidates.get(0));
        assertDecimal("200", review.items.get(0).preview(member()).calories);
        assertUnavailable(review.preview(member())); assertFalse(review.ready());
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        review.items.get(1).select(review.items.get(1).candidates.get(0));
        assertTrue(review.ready()); assertDecimal("400", review.preview(member()).calories);
        assertEquals(2, review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items").size());
    }

    @Test public void optionalPreparationMetadataPreservesCompatibilityAndExplicitSelection() {
        assertFalse(review("HIGH", food(1)).items.get(0).preparationRequired);
        JsonObject response = response("HIGH", food(1));
        JsonObject detection = response.getAsJsonArray("detections").get(0).getAsJsonObject();
        detection.addProperty("detectedName", "계란"); detection.addProperty("preparationRequired", true);
        var item = FoodPhotoReview.parse(response).items.get(0);
        assertTrue(item.preparationRequired); assertFalse(item.isConfirmed()); assertUnavailable(item.preview(member()));
        JsonObject cooked = food(8); cooked.addProperty("name", "계란, 삶은 것"); item.select(cooked);
        assertTrue(item.preparationRequired); assertTrue(item.isConfirmed()); assertEquals("HIGH", item.confidence);
        assertDecimal("200", item.preview(member()).calories);
        detection.addProperty("preparationRequired", false);
        assertFalse(FoodPhotoReview.parse(response).items.get(0).preparationRequired);
    }

    @Test public void malformedPreparationMetadataCannotMakeAnUnreviewedItemReady() {
        for (var malformed : new com.google.gson.JsonElement[]{JsonNull.INSTANCE, new com.google.gson.JsonPrimitive("true"),
                new com.google.gson.JsonPrimitive(1), new JsonArray(), new JsonObject()}) {
            JsonObject response = response("HIGH", food(1));
            response.getAsJsonArray("detections").get(0).getAsJsonObject().add("preparationRequired", malformed);
            expectInvalid(() -> FoodPhotoReview.parse(response));
        }
    }

    @Test public void ambiguousEggCannotBeConfirmedByChoosingAnotherGenericEggName() {
        for (String name : new String[]{"계란", "달걀", " 계 란 ", "달\u00a0걀", java.text.Normalizer.normalize("계란", java.text.Normalizer.Form.NFD)}) {
            FoodPhotoReview review = preparationReview(); var item = review.items.get(0);
            JsonObject generic = food(8); generic.addProperty("name", name);
            try { item.select(generic); fail("A cooking method must be selected"); }
            catch (FoodPhotoReview.Invalid expected) { assertEquals("foodMasterId", expected.field); assertTrue(expected.getMessage().contains("조리 방법")); }
            assertFalse(item.isConfirmed()); assertNull(item.selected); assertEquals("", item.amount);
            assertUnavailable(item.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        }
    }

    @Test public void failedGenericEggSelectionPreservesPreviouslyReviewedFoodAndQuantity() {
        FoodPhotoReview review = preparationReview(); var item = review.items.get(0);
        JsonObject boiled = food(9); boiled.addProperty("name", "달걀, 삶은 것"); item.select(boiled); item.amount = "60";
        JsonObject before = item.selected.deepCopy(); int candidates = item.candidates.size();
        JsonObject generic = food(8); generic.addProperty("name", "계란"); expectInvalid(() -> item.select(generic));
        assertEquals(before, item.selected); assertEquals("60", item.amount); assertEquals(candidates, item.candidates.size());
        assertTrue(item.isConfirmed()); assertTrue(review.ready()); assertDecimal("120", item.preview(member()).calories);
    }

    @Test public void preparationConfirmationAcceptsSpecificCookingAndExplicitDifferentFoodCorrection() {
        for (String name : new String[]{"계란, 삶은 것", "달걀 프라이", "계란 덮밥"}) {
            var item = preparationReview().items.get(0); JsonObject chosen = food(9); chosen.addProperty("name", name);
            item.select(chosen); assertTrue(item.isConfirmed()); assertTrue(item.ready());
            assertEquals(name, item.selected.get("name").getAsString()); assertDecimal("200", item.preview(member()).calories);
        }
        // Non-ambiguous detections and manual corrections retain their existing explicit choice behavior.
        var ordinary = review("HIGH", food(1)).items.get(0); JsonObject generic = food(8); generic.addProperty("name", "계란");
        ordinary.select(generic); assertTrue(ordinary.isConfirmed());
    }

    @Test public void mixedMatchedAndExcludedFoodsSaveOnlyTheConfirmedCatalogFood() {
        JsonObject response = namedResponse("햄버거", "HIGH", namedFood(7, "햄버거"));
        response.getAsJsonArray("detections").add(namedResponse("김치", "HIGH").getAsJsonArray("detections").get(0));
        JsonObject original = response.deepCopy();
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertEquals(1, review.items.size()); assertEquals(java.util.List.of("김치"), review.excludedNames);
        assertEquals(1, review.quickConfirmCount()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        assertEquals(1, review.confirmQuickCandidates()); assertTrue(review.ready());
        JsonArray entries = review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items");
        assertEquals(1, entries.size()); assertEquals(7L, entries.get(0).getAsJsonObject().get("foodMasterId").getAsLong());
        assertFalse(review.buildPayload(LocalDate.now(), "LUNCH").toString().contains("김치"));
        assertEquals(original, response); assertEquals(java.util.List.of("김치"), review.excludedNames);
    }

    @Test public void allExcludedFoodsHaveNoZeroPreviewOrQuickConfirmationAndCannotSave() {
        JsonObject incomplete = namedFood(9, "나물"); incomplete.add("protein", JsonNull.INSTANCE);
        JsonObject response = namedResponse("김치", "MEDIUM");
        response.getAsJsonArray("detections").add(namedResponse("나물", "HIGH", incomplete).getAsJsonArray("detections").get(0));
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertTrue(review.items.isEmpty()); assertEquals(java.util.List.of("김치", "나물"), review.excludedNames);
        assertEquals(0, review.quickConfirmCount()); assertEquals(0, review.confirmQuickCandidates());
        assertFalse(review.ready()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "DINNER"));
    }

    @Test public void exactSingleCandidateIsOnlyAProposalUntilUserConfirmsTheSharedCard() {
        for (String confidence : new String[]{"HIGH", "MEDIUM"}) {
            JsonObject candidate = namedFood(7, "햄버거"); candidate.addProperty("servingWeight", "210");
            FoodPhotoReview review = namedReview("햄버거", confidence, candidate); var item = review.items.get(0);
            assertNotNull(item.quickCandidate()); assertEquals(1, review.quickConfirmCount());
            assertNull(item.selected); assertEquals("", item.amount); assertFalse(item.isConfirmed());
            assertUnavailable(item.preview(member())); assertUnavailable(review.preview(member()));
            assertEquals(1, review.confirmQuickCandidates()); assertEquals("210", item.amount);
            assertTrue(review.ready()); assertDecimal("420", review.preview(member()).calories);
            assertEquals(confidence, item.confidence); assertEquals(0, review.quickConfirmCount());
            item.amount = "175"; assertEquals(0, review.confirmQuickCandidates()); assertEquals("175", item.amount);
        }
    }

    @Test public void differentDishOrAliasNeverBecomesAnExactNameQuickProposal() {
        for (String candidateName : new String[]{"계란 덮밥", "계란말이", "달걀", "삶은 계란"}) {
            FoodPhotoReview review = namedReview("계란", "HIGH", namedFood(8, candidateName));
            assertNull(review.items.get(0).quickCandidate()); assertEquals(0, review.quickConfirmCount());
            assertEquals(0, review.confirmQuickCandidates()); assertUnavailable(review.preview(member()));
        }
        FoodPhotoReview aliasMixed = namedReview("계란", "HIGH", namedFood(1, "계란"), namedFood(2, "달걀"));
        assertNull(aliasMixed.items.get(0).quickCandidate()); assertEquals(0, aliasMixed.confirmQuickCandidates());
    }

    @Test public void lowConfidenceAndPreparationRequirementAlwaysNeedIndividualChoice() {
        FoodPhotoReview low = namedReview("햄버거", "LOW", namedFood(7, "햄버거"));
        JsonObject response = namedResponse("계란", "HIGH", namedFood(8, "계란"));
        response.getAsJsonArray("detections").get(0).getAsJsonObject().addProperty("preparationRequired", true);
        FoodPhotoReview preparation = FoodPhotoReview.parse(response);
        for (FoodPhotoReview review : new FoodPhotoReview[]{low, preparation}) {
            assertNull(review.items.get(0).quickCandidate()); assertEquals(0, review.quickConfirmCount());
            assertEquals(0, review.confirmQuickCandidates()); assertFalse(review.items.get(0).isConfirmed());
            assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        }
        low.items.get(0).select(low.items.get(0).candidates.get(0));
        assertTrue(low.ready()); assertEquals("LOW", low.items.get(0).confidence);
    }

    @Test public void genericEggNamesCannotBeBatchConfirmedWithMissingOrFalsePreparationMetadata() {
        for (String name : new String[]{"계란", "달걀", " 계 란 ", "달\u00a0걀",
                java.text.Normalizer.normalize("계란", java.text.Normalizer.Form.NFD)}) {
            for (boolean explicitlyFalse : new boolean[]{false, true}) {
                JsonObject response = namedResponse(name, "HIGH", namedFood(8, name));
                if (explicitlyFalse) response.getAsJsonArray("detections").get(0).getAsJsonObject().addProperty("preparationRequired", false);
                FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
                assertFalse(item.preparationRequired); assertNull(item.quickCandidate());
                assertEquals(0, review.quickConfirmCount()); assertEquals(0, review.confirmQuickCandidates());
                assertFalse(item.isConfirmed()); assertUnavailable(review.preview(member()));
                // Metadata compatibility and explicit manual selection are unchanged; only batch eligibility is stricter.
                item.select(item.candidates.get(0)); assertTrue(item.isConfirmed()); assertTrue(review.ready());
            }
        }
    }

    @Test public void identicalDuplicateProfilesUseNumericComparisonAndNormalizedNamesNotIds() {
        String detected = java.text.Normalizer.normalize("BLT 샌드위치", java.text.Normalizer.Form.NFD);
        JsonObject first = namedFood(9007199254740993L, "blt샌드위치"); first.addProperty("servingWeight", "100.00");
        JsonObject second = namedFood(Long.MAX_VALUE, " BLT\u00a0샌드위치 ");
        for (String key : new String[]{"baseAmount", "calories", "carbohydrate", "protein", "fat"})
            second.addProperty(key, new BigDecimal(second.get(key).getAsString()).setScale(2));
        FoodPhotoReview review = namedReview(detected, "MEDIUM", first, second); var item = review.items.get(0);
        assertNotNull(item.quickCandidate()); assertEquals(9007199254740993L, FoodPhotoReview.masterId(item.quickCandidate()));
        assertFalse(item.isConfirmed()); assertUnavailable(review.preview(member()));
        assertEquals(1, review.confirmQuickCandidates()); assertTrue(item.isConfirmed()); assertEquals("100", item.amount);
        assertDecimal("200", review.preview(member()).calories);
    }

    @Test public void differingNutritionBasisUnitOrDefaultQuantityCannotBeBatchConfirmed() {
        for (String key : new String[]{"baseAmount", "calories", "carbohydrate", "protein", "fat", "baseUnit", "servingWeight"}) {
            JsonObject first = namedFood(1, "햄버거"), second = namedFood(2, "햄버거");
            if ("baseUnit".equals(key)) second.addProperty(key, "ml");
            else second.addProperty(key, "201");
            FoodPhotoReview review = namedReview("햄버거", "HIGH", first, second);
            assertNull("Different " + key, review.items.get(0).quickCandidate());
            assertEquals(0, review.confirmQuickCandidates()); assertFalse(review.ready());
            assertNull(review.items.get(0).selected); assertEquals("", review.items.get(0).amount);
            assertUnavailable(review.preview(member()));
            // Individual, explicit catalog selection remains available when there is real ambiguity.
            review.items.get(0).select(first); assertTrue(review.ready());
        }
    }

    @Test public void proposalCopiesAndConfirmationDoNotMutateTheOriginalResponse() {
        JsonObject response = namedResponse("햄버거", "HIGH", namedFood(7, "햄버거")); JsonObject original = response.deepCopy();
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        JsonObject proposal = item.quickCandidate(); proposal.addProperty("calories", 999); proposal.addProperty("name", "계란 덮밥");
        assertEquals("햄버거", item.quickCandidate().get("name").getAsString());
        assertDecimal("200", item.quickCandidate().get("calories").getAsBigDecimal());
        assertFalse(item.isConfirmed()); assertUnavailable(item.preview(member()));
        assertEquals(original, response); assertEquals(1, review.confirmQuickCandidates());
        assertDecimal("200", review.preview(member()).calories); assertEquals(original, response);
        proposal.addProperty("id", 99); assertEquals(7, FoodPhotoReview.masterId(item.selected));
    }

    @Test public void quickConfirmationLeavesAmbiguousItemsUnconfirmedAndBlocksPartialTotals() {
        JsonObject response = namedResponse("햄버거", "HIGH", namedFood(7, "햄버거"));
        response.getAsJsonArray("detections").add(namedResponse("샐러드", "LOW", namedFood(8, "샐러드")).getAsJsonArray("detections").get(0));
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertEquals(1, review.quickConfirmCount()); assertEquals(1, review.confirmQuickCandidates());
        assertTrue(review.items.get(0).isConfirmed()); assertFalse(review.items.get(1).isConfirmed());
        assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        review.items.get(1).select(review.items.get(1).candidates.get(0)); assertTrue(review.ready());
        assertEquals(2, review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items").size());
    }

    @Test public void mutatedProposalCandidatesAreRevalidatedAndDoNotBypassConfirmation() {
        FoodPhotoReview review = namedReview("햄버거", "HIGH", namedFood(7, "햄버거")); var item = review.items.get(0);
        item.candidates.get(0).add("protein", JsonNull.INSTANCE);
        assertNull(item.quickCandidate()); assertEquals(0, review.confirmQuickCandidates()); assertFalse(item.isConfirmed());
        assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        FoodPhotoReview manualReview = namedReview("김치", "HIGH"); var manual = manualReview.addManual();
        manual.candidates.add(namedFood(1, "직접 추가")); assertNull(manual.quickCandidate()); assertEquals(0, manualReview.confirmQuickCandidates());
    }

    @Test public void reviewedUnambiguousAliasesAreProposalsNotAutomaticSelectionOrNutrition() {
        for (String[] alias : new String[][]{{"바나나", "바나나, 생것", "fruit-banana"},
                {"오이", "오이, 생것", "vegetable-cucumber"}, {"수박", "수박, 생것", "fruit-watermelon"}}) {
            for (String confidence : new String[]{"HIGH", "MEDIUM"}) {
                JsonObject response = resolvedResponse(alias[0], confidence, "REFERENCE_READY", alias[2], 7L,
                        choice(alias[2], alias[0], 7L, 7), namedFood(7, alias[1]));
                JsonObject original = response.deepCopy(); FoodPhotoReview review = FoodPhotoReview.parse(response);
                var item = review.items.get(0);
                assertEquals(7, FoodPhotoReview.masterId(item.quickCandidate()));
                assertEquals(alias[0], item.displayName(item.quickCandidate()));
                assertEquals("기본 참고 영양", item.referenceBasis(item.quickCandidate()));
                assertEquals(confidence, item.confidence); assertNull(item.selected); assertEquals("", item.amount);
                assertFalse(item.isConfirmed()); assertFalse(review.ready()); assertUnavailable(review.preview(member()));
                expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
                assertEquals(original, response); assertEquals(1, review.confirmQuickCandidates());
                assertTrue(review.ready()); assertEquals(original, response);
            }
        }
    }

    @Test public void reviewedReferenceUsesOnlyTheExplicitSuggestedIdNotFirstOrLowestCandidate() {
        JsonObject first = namedFood(1, "바나나, 같은 영양의 다른 DB 표기"); first.addProperty("servingWeight", "123.40");
        JsonObject reference = namedFood(99, "바나나, 생것"); reference.addProperty("servingWeight", "123.40");
        JsonObject response = resolvedResponse("바나나", "HIGH", "REFERENCE_READY", "fruit-banana", 99L,
                choice("fruit-banana", "바나나", 99L, 1, 99), first, reference);
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals(99, FoodPhotoReview.masterId(item.quickCandidate())); assertFalse(item.isConfirmed());
        assertEquals(1, review.confirmQuickCandidates()); assertEquals(99, FoodPhotoReview.masterId(item.selected));
        assertEquals("123.4", item.amount); assertDecimal("247", item.preview(member()).calories);
    }

    @Test public void reviewedReferenceCannotApproveMixedQuantityUnitOrNutritionProfiles() {
        for (String field : new String[]{"baseAmount", "baseUnit", "servingWeight", "calories", "carbohydrate", "protein", "fat"}) {
            JsonObject reference = namedFood(7, "바나나, 생것"), conflicting = namedFood(8, "바나나");
            if ("baseUnit".equals(field)) conflicting.addProperty(field, "ml");
            else conflicting.addProperty(field, "201");
            JsonObject response = resolvedResponse("바나나", "HIGH", "REFERENCE_READY", "fruit-banana", 7L,
                    choice("fruit-banana", "바나나", 7L, 7, 8), reference, conflicting);
            FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
            assertNull("Mixed " + field, item.quickCandidate());
            assertNull(item.referenceFor(item.catalogChoices().get(0))); assertEquals("", item.referenceBasis(reference));
            assertEquals(0, review.confirmQuickCandidates()); assertNull(item.selected); assertEquals("", item.amount);
            assertUnavailable(review.preview(member())); expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
            item.select(reference); assertTrue(review.ready()); assertEquals("", item.referenceBasis(item.selected));
        }
    }

    @Test public void parentKindReferencesWithConflictingProfilesRequireAnExplicitProfileChoice() {
        JsonObject reference = namedFood(7, "달걀_삶은것"), conflicting = namedFood(8, "삶은 계란");
        conflicting.addProperty("calories", "500");
        JsonObject response = resolvedResponse("계란", "HIGH", "TYPE_REQUIRED", "egg", null,
                choice("egg-boiled", "삶은 달걀", 7L, 7, 8), conflicting, reference);
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertTrue(item.typeRequired()); assertNull(item.referenceFor(item.catalogChoices().get(0)));
        assertEquals(2, item.candidatesFor(item.catalogChoices().get(0)).size());
        assertNull(item.quickCandidate()); assertEquals(0, review.confirmQuickCandidates());
        assertNull(item.selected); assertEquals("", item.amount); assertUnavailable(review.preview(member()));
        item.select(reference); assertTrue(review.ready());
        // Equivalent profiles may retain a reviewed kind reference despite differing display-name aliases.
        conflicting.addProperty("calories", "200");
        item = FoodPhotoReview.parse(response).items.get(0);
        assertEquals(7, FoodPhotoReview.masterId(item.referenceFor(item.catalogChoices().get(0))));
        assertNull(item.selected); assertEquals("", item.amount);
    }

    @Test public void genericParentRequiresKindChoiceEvenWithOneAvailableChildReference() {
        JsonObject response = resolvedResponse("냉면", "HIGH", "TYPE_REQUIRED", "noodle-naengmyeon", null,
                choice("noodle-naengmyeon-water", "물냉면", 7L, 7), namedFood(7, "물냉면, 일반"));
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertTrue(item.typeRequired()); assertFalse(item.profileRequired()); assertNull(item.quickCandidate());
        assertEquals(0, review.confirmQuickCandidates()); assertNull(item.selected); assertUnavailable(review.preview(member()));
        assertEquals("물냉면", item.catalogChoices().get(0).label);
        JsonObject explicitChoice = item.referenceFor(item.catalogChoices().get(0)); assertNotNull(explicitChoice);
        assertNull(item.selected); item.select(explicitChoice); assertTrue(review.ready());
    }

    @Test public void ambiguousProfilesStayUnconfirmedIncludingAGroupWithOnlyOneRemainingCandidate() {
        for (int count : new int[]{1, 2}) {
            JsonObject response = resolvedResponse("김치찌개", "HIGH", "PROFILE_REQUIRED", "stew-kimchi-pork", null,
                    count == 1 ? choice("stew-kimchi-pork", "돼지고기 김치찌개", null, 7)
                            : choice("stew-kimchi-pork", "돼지고기 김치찌개", null, 7, 8),
                    count == 1 ? new JsonObject[]{namedFood(7, "김치찌개, 돼지고기")}
                            : new JsonObject[]{namedFood(7, "김치찌개, 돼지고기"), namedFood(8, "김치찌개, 돼지고기")});
            FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
            assertTrue(item.profileRequired()); assertNull(item.quickCandidate());
            assertEquals(0, review.confirmQuickCandidates()); assertNull(item.referenceFor(item.catalogChoices().get(0)));
            assertEquals(count, item.candidatesFor(item.catalogChoices().get(0)).size());
            assertFalse(item.isConfirmed()); assertEquals("", item.amount); assertUnavailable(item.preview(member()));
        }
    }

    @Test public void malformedOrUnknownResolutionNeverFallsBackToAnOtherwiseExactLegacyProposal() {
        for (String field : new String[]{"selectionStatus", "canonicalFoodId", "suggestedFoodMasterId", "referenceBasis",
                "catalogPolicyVersion", "selectionRequired", "choices"}) {
            JsonObject response = referenceResponse(); detection(response).remove(field);
            assertManualOnly(response);
        }
        for (String field : new String[]{"selectionStatus", "canonicalFoodId", "suggestedFoodMasterId", "referenceBasis",
                "catalogPolicyVersion", "selectionRequired", "choices"}) {
            JsonObject response = referenceResponse(); detection(response).add(field, JsonNull.INSTANCE);
            assertManualOnly(response);
        }
        for (String version : new String[]{"", "food-identity-v1", "reviewed-food-identities-2026-11-07-v2",
                "reviewed-food-identities-2026-02-30-v1"}) {
            JsonObject response = referenceResponse(); detection(response).addProperty("catalogPolicyVersion", version);
            assertManualOnly(response);
        }
        JsonObject response = referenceResponse(); detection(response).addProperty("selectionStatus", "AUTOMATIC"); assertManualOnly(response);
        response = referenceResponse(); detection(response).addProperty("selectionRequired", true); assertManualOnly(response);
        response = referenceResponse(); detection(response).addProperty("selectionRequired", "false"); assertManualOnly(response);
        response = referenceResponse(); detection(response).addProperty("canonicalFoodId", "Fruit/Banana"); assertManualOnly(response);
    }

    @Test public void absentStaleOrOutOfGroupSuggestedIdsCannotBecomeSharedCardProposals() {
        JsonObject response = referenceResponse(); detection(response).addProperty("suggestedFoodMasterId", 999); assertManualOnly(response);
        response = referenceResponse(); detection(response).addProperty("suggestedFoodMasterId", "7.0"); assertManualOnly(response);
        response = referenceResponse(); detection(response).getAsJsonArray("choices").get(0).getAsJsonObject()
                .addProperty("suggestedFoodMasterId", 999); assertManualOnly(response);
        response = referenceResponse(); JsonArray ids = new JsonArray(); ids.add(999);
        detection(response).getAsJsonArray("choices").get(0).getAsJsonObject().add("candidateIds", ids); assertManualOnly(response);
        response = referenceResponse(); detection(response).getAsJsonArray("candidates").get(0).getAsJsonObject().addProperty("id", 8);
        assertManualOnly(response);
        response = referenceResponse(); detection(response).getAsJsonArray("choices").get(0).getAsJsonObject()
                .addProperty("canonicalFoodId", "fruit-apple"); assertManualOnly(response);
    }

    @Test public void referenceCannotHideOtherFoodKindsOrUngroupedCandidateAmbiguity() {
        JsonObject response = referenceResponse(); detection(response).getAsJsonArray("choices")
                .add(choice("fruit-apple", "사과", 8L, 8));
        detection(response).getAsJsonArray("candidates").add(namedFood(8, "사과")); assertManualOnly(response);
        response = referenceResponse(); detection(response).getAsJsonArray("candidates").add(namedFood(8, "사과"));
        assertManualOnly(response);
        response = referenceResponse(); detection(response).getAsJsonArray("choices")
                .add(choice("fruit-banana", "바나나", 7L, 7)); assertManualOnly(response);
    }

    @Test public void supportedDatedV1PolicyRevisionsDoNotRequireClientDateReleases() {
        for (String version : new String[]{"reviewed-food-identities-2026-11-07-v1", "reviewed-food-identities-2027-01-01-v1"}) {
            JsonObject response = referenceResponse(); detection(response).addProperty("catalogPolicyVersion", version);
            assertNotNull(FoodPhotoReview.parse(response).items.get(0).quickCandidate());
        }
    }

    @Test public void newMetadataCannotOverrideLowConfidenceOrPreparationRequirements() {
        JsonObject response = referenceResponse(); detection(response).addProperty("confidence", "LOW"); assertManualOnly(response);
        response = referenceResponse(); detection(response).addProperty("preparationRequired", true); assertManualOnly(response);
        for (String genericEgg : new String[]{"계란", "달걀"}) {
            response = referenceResponse(); detection(response).addProperty("detectedName", genericEgg); assertManualOnly(response);
        }
    }

    @Test public void reviewedReferencesRevalidateCandidateMembershipAndNutritionAtConfirmationTime() {
        for (String changed : new String[]{"nutrition", "id", "extra", "missing"}) {
            FoodPhotoReview review = FoodPhotoReview.parse(referenceResponse()); var item = review.items.get(0);
            if ("nutrition".equals(changed)) item.candidates.get(0).add("protein", JsonNull.INSTANCE);
            if ("id".equals(changed)) item.candidates.get(0).addProperty("id", 8);
            if ("extra".equals(changed)) item.candidates.add(namedFood(8, "사과"));
            if ("missing".equals(changed)) item.candidates.clear();
            assertNull(item.quickCandidate()); assertEquals(0, review.confirmQuickCandidates());
            assertNull(item.selected); assertFalse(item.isConfirmed()); assertUnavailable(review.preview(member()));
        }
    }

    @Test public void missingAndExplicitLegacyMetadataKeepConservativeExactNameCompatibility() {
        FoodPhotoReview missing = namedReview("바나나", "HIGH", namedFood(7, "바나나"));
        assertEquals(1, missing.quickConfirmCount()); assertFalse(missing.ready());
        JsonObject response = resolvedResponse("바나나", "HIGH", "LEGACY", null, null, null, namedFood(7, "바나나"));
        detection(response).add("referenceBasis", JsonNull.INSTANCE); detection(response).add("catalogPolicyVersion", JsonNull.INSTANCE);
        FoodPhotoReview legacy = FoodPhotoReview.parse(response); assertEquals(1, legacy.quickConfirmCount()); assertFalse(legacy.ready());
        detection(response).getAsJsonArray("candidates").get(0).getAsJsonObject().addProperty("name", "바나나, 생것");
        assertEquals(0, FoodPhotoReview.parse(response).quickConfirmCount());
    }

    @Test public void legacyMetadataCannotUseANonNullPolicyVersionToBypassFailClosedValidation() {
        for (String version : new String[]{POLICY_VERSION, "reviewed-food-identities-2026-11-07-v2", "bad-version", ""}) {
            JsonObject response = resolvedResponse("바나나", "HIGH", "LEGACY", null, null, null, namedFood(7, "바나나"));
            detection(response).add("referenceBasis", JsonNull.INSTANCE);
            detection(response).addProperty("catalogPolicyVersion", version);
            assertManualOnly(response);
        }
    }

    @Test public void noCatalogMatchAllowsNullIdentityAndEmptyCandidatesWithoutInventingASelection() {
        JsonObject response = resolvedResponse("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null);
        FoodPhotoReview review = FoodPhotoReview.parse(response);
        assertTrue(review.items.isEmpty()); assertEquals(java.util.List.of("등록 전 음식"), review.excludedNames);
        assertEquals(0, review.quickConfirmCount()); assertEquals(0, review.confirmQuickCandidates());
        assertFalse(review.ready()); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
    }

    @Test public void noCatalogMatchAllowsExactFallbackCandidatesButNeverLegacyQuickConfirmation() {
        JsonObject response = resolvedResponse("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null,
                namedFood(7, "등록 전 음식"));
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertTrue(item.noCatalogMatch()); assertFalse(item.typeRequired()); assertFalse(item.profileRequired());
        assertTrue(item.catalogChoices().isEmpty()); assertNull(item.quickCandidate()); assertEquals(0, review.confirmQuickCandidates());
        assertNull(item.selected); assertEquals("", item.amount); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        item.select(item.candidates.get(0)); assertTrue(review.ready());
        assertEquals(7, review.buildPayload(LocalDate.now(), "LUNCH").getAsJsonArray("items").get(0)
                .getAsJsonObject().get("foodMasterId").getAsLong());
    }

    @Test public void malformedNoCatalogMatchMetadataCannotMasqueradeAsANormalMissingIdentity() {
        for (String field : new String[]{"canonicalFoodId", "suggestedFoodMasterId", "selectionRequired", "choices", "catalogPolicyVersion"}) {
            JsonObject response = resolvedResponse("등록 전 음식", "HIGH", "NO_CATALOG_MATCH", null, null, null,
                    namedFood(7, "등록 전 음식"));
            if ("canonicalFoodId".equals(field)) detection(response).addProperty(field, "unknown-food");
            if ("suggestedFoodMasterId".equals(field)) detection(response).addProperty(field, 7);
            if ("selectionRequired".equals(field)) detection(response).addProperty(field, false);
            if ("choices".equals(field)) detection(response).getAsJsonArray(field).add(choice("unknown-food", "등록 전 음식", null, 7));
            if ("catalogPolicyVersion".equals(field)) detection(response).addProperty(field, "reviewed-food-identities-2026-11-07-v2");
            assertFalse(FoodPhotoReview.parse(response).items.get(0).noCatalogMatch()); assertManualOnly(response);
        }
    }

    @Test public void catalogGroupsAreReadOnlySnapshotsAndDoNotConfirmOrMutateCandidates() {
        JsonObject response = resolvedResponse("냉면", "HIGH", "TYPE_REQUIRED", "noodle-naengmyeon", null,
                choice("noodle-naengmyeon-water", "물냉면", null, 7, 8), namedFood(7, "물냉면"), namedFood(8, "물냉면"));
        JsonObject original = response.deepCopy(); FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        var group = item.catalogChoices().get(0); var values = item.candidatesFor(group); values.get(0).addProperty("protein", 999);
        assertDecimal("10", item.candidatesFor(group).get(0).get("protein").getAsBigDecimal());
        try { group.candidateIds.add(99L); fail(); } catch (UnsupportedOperationException expected) { }
        try { item.catalogChoices().clear(); fail(); } catch (UnsupportedOperationException expected) { }
        assertNull(item.selected); assertEquals("", item.amount); assertUnavailable(review.preview(member())); assertEquals(original, response);
    }

    @Test public void reviewedReferencesPreserveDatabaseServingQuantityUnitsAndLegacyBatchPayload() {
        JsonObject candidate = namedFood(7, "우유, 일반"); candidate.addProperty("baseUnit", "ml"); candidate.addProperty("servingWeight", "250.50");
        JsonObject response = resolvedResponse("우유", "MEDIUM", "REFERENCE_READY", "milk-plain", 7L,
                choice("milk-plain", "우유", 7L, 7), candidate);
        FoodPhotoReview review = FoodPhotoReview.parse(response); var item = review.items.get(0);
        assertEquals("250.5", FoodCatalogSelection.defaultAmount(item.quickCandidate())); assertEquals("", item.amount);
        assertEquals(1, review.confirmQuickCandidates()); assertEquals("250.5", item.amount); assertEquals("ml", FoodCatalogSelection.unit(item.selected));
        item.amount = "175.25"; assertEquals(0, review.confirmQuickCandidates()); assertEquals("175.25", item.amount);
        JsonObject payload = review.buildPayload(LocalDate.now(), "LUNCH");
        assertEquals(Set.of("date", "mealType", "items"), payload.keySet());
        JsonObject entry = payload.getAsJsonArray("items").get(0).getAsJsonObject();
        assertEquals(Set.of("foodMasterId", "amount"), entry.keySet()); assertEquals(7, entry.get("foodMasterId").getAsLong());
        assertDecimal("175.25", entry.get("amount").getAsBigDecimal()); assertFalse(payload.toString().contains("canonicalFoodId"));
    }

    private static JsonObject referenceResponse() {
        return resolvedResponse("바나나", "HIGH", "REFERENCE_READY", "fruit-banana", 7L,
                choice("fruit-banana", "바나나", 7L, 7), namedFood(7, "바나나"));
    }
    private static JsonObject resolvedResponse(String name, String confidence, String status, String canonical,
            Long suggested, JsonObject choice, JsonObject... candidates) {
        JsonObject response = namedResponse(name, confidence, candidates), detection = detection(response);
        detection.addProperty("selectionStatus", status); detection.addProperty("canonicalFoodId", canonical);
        detection.addProperty("suggestedFoodMasterId", suggested);
        detection.addProperty("referenceBasis", "REFERENCE_READY".equals(status) ? "기본 참고 영양" : "음식 종류나 영양 기준을 선택해주세요.");
        detection.addProperty("catalogPolicyVersion", POLICY_VERSION);
        detection.addProperty("selectionRequired", !"REFERENCE_READY".equals(status));
        JsonArray groups = new JsonArray(); if (choice != null) groups.add(choice); detection.add("choices", groups); return response;
    }
    private static JsonObject choice(String canonical, String label, Long suggested, long... candidateIds) {
        JsonObject value = new JsonObject(); value.addProperty("canonicalFoodId", canonical); value.addProperty("label", label);
        value.addProperty("suggestedFoodMasterId", suggested); JsonArray ids = new JsonArray();
        for (long id : candidateIds) ids.add(id); value.add("candidateIds", ids); return value;
    }
    private static JsonObject detection(JsonObject response) { return response.getAsJsonArray("detections").get(0).getAsJsonObject(); }
    private static void assertManualOnly(JsonObject response) {
        FoodPhotoReview review = FoodPhotoReview.parse(response); assertEquals(1, review.items.size());
        var item = review.items.get(0); assertNull(item.quickCandidate()); assertEquals(0, review.confirmQuickCandidates());
        assertNull(item.selected); assertFalse(item.isConfirmed()); assertEquals("", item.amount); assertUnavailable(review.preview(member()));
        expectInvalid(() -> review.buildPayload(LocalDate.now(), "LUNCH"));
        item.select(item.candidates.get(0)); assertTrue(item.isConfirmed());
    }

    private static FoodPhotoReview preparationReview() {
        JsonObject response = response("HIGH", food(1)); JsonObject detection = response.getAsJsonArray("detections").get(0).getAsJsonObject();
        detection.addProperty("detectedName", "계란"); detection.addProperty("preparationRequired", true); return FoodPhotoReview.parse(response);
    }

    private static FoodPhotoReview confirmedReview(String confidence, JsonObject food) {
        FoodPhotoReview review = review(confidence, food); review.items.get(0).select(review.items.get(0).candidates.get(0)); return review;
    }
    private static FoodPhotoReview review(String confidence, JsonObject... foods) { return FoodPhotoReview.parse(response(confidence, foods)); }
    private static FoodPhotoReview namedReview(String name, String confidence, JsonObject... foods) { return FoodPhotoReview.parse(namedResponse(name, confidence, foods)); }
    private static JsonObject namedResponse(String name, String confidence, JsonObject... foods) {
        JsonObject response = response(confidence, foods);
        response.getAsJsonArray("detections").get(0).getAsJsonObject().addProperty("detectedName", name); return response;
    }
    private static JsonObject namedFood(long id, String name) { JsonObject food = food(id); food.addProperty("name", name); return food; }
    private static JsonObject response(String confidence, JsonObject... foods) {
        JsonObject response = new JsonObject(), detection = new JsonObject();
        detection.addProperty("detectedName", "사진 음식"); detection.addProperty("confidence", confidence);
        JsonArray candidates = new JsonArray(); for (JsonObject food : foods) candidates.add(food);
        detection.add("candidates", candidates); JsonArray list = new JsonArray(); list.add(detection); response.add("detections", list); return response;
    }
    private static JsonObject food(long id) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("name", "검증 음식");
        value.addProperty("baseUnit", "g"); value.addProperty("baseAmount", "100"); value.addProperty("calories", "200");
        value.addProperty("carbohydrate", "20"); value.addProperty("protein", "10"); value.addProperty("fat", "5"); value.addProperty("nutritionComplete", true); return value;
    }
    private static JsonObject member() { JsonObject member = new JsonObject(); member.addProperty("profileCompleted", true); member.addProperty("dailyCalorieGoal", 2000); return member; }
    private static void assertDecimal(String expected, BigDecimal actual) { assertNotNull(actual); assertEquals(0, new BigDecimal(expected).compareTo(actual)); }
    private static void assertUnavailable(FoodNutritionPreview.Preview value) {
        assertNull(value.calories); assertNull(value.carbohydrate); assertNull(value.protein); assertNull(value.fat); assertFalse(value.quantityValid);
    }
    private static void expectInvalid(Runnable action) { try { action.run(); fail("Expected safe validation error"); } catch (FoodPhotoReview.Invalid expected) { assertNotNull(expected.getMessage()); } }
}
