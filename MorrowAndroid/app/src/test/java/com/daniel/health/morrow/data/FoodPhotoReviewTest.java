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

    @Test public void unmatchedDetectionRemainsEditableAndNeedsExplicitSearchSelection() {
        FoodPhotoReview review = review("HIGH");
        assertEquals("사진 음식", review.items.get(0).detectedName); assertNull(review.items.get(0).selected);
        assertFalse(review.ready()); review.items.get(0).select(food(99)); assertTrue(review.ready());
    }

    @Test public void partialNutritionAndFlagFalseAreNeverReplacedByZero() {
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
            JsonObject candidate = food(1); candidate.add(key, JsonNull.INSTANCE);
            FoodPhotoReview review = review("HIGH", candidate);
            assertTrue(review.items.get(0).candidates.isEmpty()); assertNull(review.items.get(0).selected);
            assertNull(review.items.get(0).preview(member()).calories);
        }
        JsonObject candidate = food(1); candidate.addProperty("nutritionComplete", false);
        assertTrue(review("HIGH", candidate).items.get(0).candidates.isEmpty());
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
        for (int i = 1; i < 10; i++) review.addManual(); expectInvalid(review::addManual);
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

    private static FoodPhotoReview preparationReview() {
        JsonObject response = response("HIGH", food(1)); JsonObject detection = response.getAsJsonArray("detections").get(0).getAsJsonObject();
        detection.addProperty("detectedName", "계란"); detection.addProperty("preparationRequired", true); return FoodPhotoReview.parse(response);
    }

    private static FoodPhotoReview confirmedReview(String confidence, JsonObject food) {
        FoodPhotoReview review = review(confidence, food); review.items.get(0).select(review.items.get(0).candidates.get(0)); return review;
    }
    private static FoodPhotoReview review(String confidence, JsonObject... foods) { return FoodPhotoReview.parse(response(confidence, foods)); }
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
