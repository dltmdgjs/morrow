package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic collection contracts only; no session, gateway, server, or Android activity. */
public final class MissionCollectionTest {
    private static final String DAY = "2026-10-08";
    private static final String COMPLETED_AT = "2026-10-08T03:10:00Z";

    @Test public void acceptsThreeFourAndFiveActualActionItemsWithoutDroppingPersonalItems() {
        for (int count = 3; count <= 5; count++) {
            MissionCollection parsed = MissionCollection.parse(collection(count, 2));
            assertEquals(101L, parsed.id);
            assertEquals(DAY, parsed.missionDate);
            assertEquals("ACTIVE", parsed.status);
            assertEquals("SYNTHETIC_RULES", parsed.generationSource);
            assertEquals(count, parsed.items.size());
            assertEquals(count, parsed.totalCount);
            assertEquals(2, parsed.basicCount);
            assertEquals(count - 2, parsed.personalCount);
            assertEquals(0, parsed.completedCount);
            assertEquals(10, parsed.dailyRewardXp);
            assertFalse(parsed.dailyRewardAwarded);
            assertFalse(parsed.isPending());
            assertFalse(parsed.isCompleted());
        }
    }

    @Test public void threeBasicItemsWithNoPersonalItemsIsAValidCollection() {
        MissionCollection parsed = MissionCollection.parse(collection(3, 3));
        assertEquals(3, parsed.itemsOfKind("BASIC").size());
        assertTrue(parsed.itemsOfKind("PERSONAL").isEmpty());
        assertEquals(3, parsed.basicCount);
        assertEquals(0, parsed.personalCount);
    }

    @Test public void distinctIdsCannotHideADuplicateActionCode() {
        JsonObject value=collection(4,2);
        item(value,2).addProperty("actionCode",item(value,1).get("actionCode").getAsString());
        try{MissionCollection.parse(value);fail("duplicate actionCode must fail");}
        catch(IllegalArgumentException expected){assertTrue(expected.getMessage().contains("actionCode"));}
    }

    @Test public void oneBasicAndTwoPersonalItemsIsAValidCollection() {
        MissionCollection parsed = MissionCollection.parse(collection(3, 1));
        assertEquals(1, parsed.basicCount);
        assertEquals(2, parsed.personalCount);
        assertIds(parsed.itemsOfKind("BASIC"), 11);
        assertIds(parsed.itemsOfKind("PERSONAL"), 12, 13);
    }

    @Test public void pendingCollectionHasAnExplicitEmptyListAndZeroCounts() {
        JsonObject value = collection(0, 0);
        value.addProperty("status", "PENDING");
        MissionCollection parsed = MissionCollection.parse(value);
        assertTrue(parsed.isPending());
        assertFalse(parsed.isCompleted());
        assertTrue(parsed.items.isEmpty());
        assertEquals(0, parsed.totalCount);
        assertEquals(0, parsed.completedCount);
        assertEquals(0, parsed.basicCount);
        assertEquals(0, parsed.personalCount);
        assertFalse(parsed.dailyRewardAwarded);
    }

    @Test public void pendingCollectionAllowsNullGenerationSourceUntilGenerationFinishes() {
        JsonObject value = collection(0, 0);
        value.addProperty("status", "PENDING");
        value.add("generationSource", JsonNull.INSTANCE);
        MissionCollection parsed = MissionCollection.parse(value);
        assertTrue(parsed.isPending());
        assertTrue(parsed.items.isEmpty());
    }

    @Test public void pendingCanShowADailyRewardAlreadyAwardedByTheLegacyMission() {
        JsonObject value = collection(0, 0);
        value.addProperty("status", "PENDING");
        value.addProperty("dailyRewardAwarded", true);
        MissionCollection parsed = MissionCollection.parse(value);
        assertTrue(parsed.isPending());
        assertTrue(parsed.dailyRewardAwarded);
        assertEquals(0, parsed.completedCount);
    }

    @Test public void groupingPreservesTheServersRelativeOrderAndItemIdentity() {
        JsonObject value = collection(4, 2);
        item(value, 1).addProperty("kind", "PERSONAL");
        item(value, 2).addProperty("kind", "BASIC");
        MissionCollection parsed = MissionCollection.parse(value);
        assertIds(parsed.items, 11, 12, 13, 14);
        assertIds(parsed.itemsOfKind("BASIC"), 11, 13);
        assertIds(parsed.itemsOfKind("PERSONAL"), 12, 14);
        assertSame(parsed.items.get(2), parsed.itemsOfKind("BASIC").get(1));
    }

    @Test public void allFourCategoriesAndOpenActionMetadataArePreservedExactly() {
        JsonObject value = collection(4, 2);
        item(value, 3).addProperty("actionCode", "FUTURE_SERVER_ACTION");
        item(value, 3).addProperty("targetUnit", "custom-unit");
        item(value, 3).addProperty("targetValue", 2.5);
        value.addProperty("generationSource", "FUTURE_SERVER_GENERATOR");
        MissionCollection parsed = MissionCollection.parse(value);
        String[] categories = {"NUTRITION", "ACTIVITY", "HYDRATION", "RECOVERY"};
        for (int index = 0; index < categories.length; index++)
            assertEquals(categories[index], parsed.items.get(index).category);
        MissionCollection.Item last = parsed.items.get(3);
        assertEquals("FUTURE_SERVER_ACTION", last.actionCode);
        assertEquals("custom-unit", last.targetUnit);
        assertEquals(2.5, last.targetValue, 0.0);
        assertEquals("FUTURE_SERVER_GENERATOR", parsed.generationSource);
        assertEquals("합성 실천 4", last.title);
        assertEquals("검사 자료의 행동 4를 실천하세요.", last.description);
    }

    @Test public void emptyReasonsDoNotInventPersonalizationOrRejectBasicItems() {
        JsonObject value = collection(3, 2);
        item(value, 0).addProperty("reason", "");
        item(value, 2).addProperty("reason", "");
        MissionCollection parsed = MissionCollection.parse(value);
        assertEquals("", parsed.items.get(0).reason);
        assertEquals("", parsed.items.get(2).reason);
    }

    @Test public void activeItemsAllowMissingOrNullCompletionTime() {
        JsonObject value = collection(3, 2);
        item(value, 0).remove("completedAt");
        item(value, 1).add("completedAt", JsonNull.INSTANCE);
        MissionCollection parsed = MissionCollection.parse(value);
        assertEquals("", parsed.items.get(0).completedAt);
        assertEquals("", parsed.items.get(1).completedAt);
        for (MissionCollection.Item item : parsed.items) assertFalse(item.isCompleted());
    }

    @Test public void partialCompletionRetainsOtherItemsAndDoesNotCompleteTheCollection() {
        JsonObject value = collection(5, 3);
        completeItem(value, 3);
        value.addProperty("completedCount", 1);
        MissionCollection parsed = MissionCollection.parse(value);
        assertEquals(1, parsed.completedCount);
        assertTrue(parsed.items.get(3).isCompleted());
        assertEquals(COMPLETED_AT, parsed.items.get(3).completedAt);
        assertFalse(parsed.items.get(0).isCompleted());
        assertFalse(parsed.items.get(4).isCompleted());
        assertFalse(parsed.isCompleted());
        assertFalse(parsed.dailyRewardAwarded);
    }

    @Test public void completedCollectionRequiresEveryItemAndKeepsDailyRewardState() {
        JsonObject value = collection(3, 2);
        for (int index = 0; index < 3; index++) completeItem(value, index);
        value.addProperty("completedCount", 3);
        value.addProperty("status", "COMPLETED");
        value.addProperty("dailyRewardAwarded", true);
        MissionCollection parsed = MissionCollection.parse(value);
        assertTrue(parsed.isCompleted());
        assertFalse(parsed.isPending());
        assertTrue(parsed.dailyRewardAwarded);
        assertEquals(10, parsed.dailyRewardXp);
        for (MissionCollection.Item item : parsed.items) assertTrue(item.isCompleted());
    }

    @Test public void parsedListsAreReadOnlyIncludingTheFilteredGroups() {
        MissionCollection parsed = MissionCollection.parse(collection(3, 2));
        expectReadOnly(() -> parsed.items.add(parsed.items.get(0)));
        expectReadOnly(() -> parsed.items.remove(0));
        expectReadOnly(parsed.items::clear);
        expectReadOnly(() -> parsed.itemsOfKind("BASIC").add(parsed.items.get(0)));
        expectReadOnly(() -> parsed.itemsOfKind("PERSONAL").remove(0));
        assertIds(parsed.items, 11, 12, 13);
    }

    @Test public void parsingDoesNotMutateInputAndLaterJsonChangesCannotChangeTheSnapshot() {
        JsonObject value = collection(3, 2);
        JsonObject original = value.deepCopy();
        MissionCollection parsed = MissionCollection.parse(value);
        assertEquals(original, value);
        value.addProperty("status", "COMPLETED");
        value.addProperty("missionDate", "2026-10-09");
        item(value, 0).addProperty("id", 999);
        item(value, 0).addProperty("title", "외부 변경");
        item(value, 0).addProperty("status", "COMPLETED");
        value.getAsJsonArray("items").remove(2);
        assertEquals("ACTIVE", parsed.status);
        assertEquals(DAY, parsed.missionDate);
        assertEquals(3, parsed.totalCount);
        assertIds(parsed.items, 11, 12, 13);
        assertEquals("합성 실천 1", parsed.items.get(0).title);
        assertFalse(parsed.items.get(0).isCompleted());
    }

    @Test public void nullRootMissingCollectionFieldsAndWrongItemsShapeAreRejected() {
        expectInvalid(null);
        for (String key : new String[]{"id", "missionDate", "status", "generationSource", "items",
                "completedCount", "totalCount", "basicCount", "personalCount", "dailyRewardXp", "dailyRewardAwarded"}) {
            JsonObject value = collection(3, 2);
            value.remove(key);
            expectInvalid(value);
        }
        for (JsonElement malformed : new JsonElement[]{JsonNull.INSTANCE, new JsonObject(),
                new com.google.gson.JsonPrimitive("not-an-array"), new com.google.gson.JsonPrimitive(true)}) {
            JsonObject value = collection(3, 2);
            value.add("items", malformed);
            expectInvalid(value);
        }
    }

    @Test public void nonObjectItemsAndMissingRequiredItemFieldsAreRejected() {
        for (JsonElement malformed : new JsonElement[]{JsonNull.INSTANCE, new JsonArray(),
                new com.google.gson.JsonPrimitive("not-an-item"), new com.google.gson.JsonPrimitive(7)}) {
            JsonObject value = collection(3, 2);
            value.getAsJsonArray("items").set(1, malformed);
            expectInvalid(value);
        }
        for (String key : new String[]{"id", "kind", "category", "actionCode", "targetValue",
                "targetUnit", "title", "description", "status"}) {
            JsonObject value = collection(3, 2);
            item(value, 0).remove(key);
            expectInvalid(value);
        }
    }

    @Test public void idsMustBePositiveExactIntegerNumbersRatherThanStringsOrFractionalValues() {
        JsonObject integralDecimals = collection(3, 2);
        integralDecimals.addProperty("id", 101.0);
        item(integralDecimals, 0).addProperty("id", 11.0);
        MissionCollection parsed = MissionCollection.parse(integralDecimals);
        assertEquals(101L, parsed.id);
        assertEquals(11L, parsed.items.get(0).id);
        for (String key : new String[]{"id", "item-id"}) {
            for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                    new com.google.gson.JsonPrimitive(0), new com.google.gson.JsonPrimitive(-1),
                    new com.google.gson.JsonPrimitive(17.5),
                    new com.google.gson.JsonPrimitive("17"), new com.google.gson.JsonPrimitive(true),
                    new JsonObject(), new JsonArray()}) {
                JsonObject value = collection(3, 2);
                ("id".equals(key) ? value : item(value, 0)).add("id", invalid);
                expectInvalid(value);
            }
        }
    }

    @Test public void countsMustBeNonnegativeIntegerNumbersAndMustMatchTheItems() {
        JsonObject integralDecimals = collection(3, 2);
        integralDecimals.addProperty("totalCount", 3.0);
        integralDecimals.addProperty("completedCount", 0.0);
        integralDecimals.addProperty("basicCount", 2.0);
        integralDecimals.addProperty("personalCount", 1.0);
        assertEquals(3, MissionCollection.parse(integralDecimals).totalCount);
        for (String key : new String[]{"totalCount", "completedCount", "basicCount", "personalCount"}) {
            for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                    new com.google.gson.JsonPrimitive(-1), new com.google.gson.JsonPrimitive(1.5),
                    new com.google.gson.JsonPrimitive(Long.MAX_VALUE), new com.google.gson.JsonPrimitive("1"),
                    new com.google.gson.JsonPrimitive(true), new JsonArray()}) {
                JsonObject value = collection(3, 2);
                value.add(key, invalid);
                expectInvalid(value);
            }
        }
        for (String key : new String[]{"totalCount", "completedCount", "basicCount", "personalCount"}) {
            JsonObject value = collection(3, 2);
            value.addProperty(key, value.get(key).getAsInt() + 1);
            expectInvalid(value);
        }
    }

    @Test public void activeAndCompletedCollectionsRejectFewerThanThreeOrMoreThanFiveItems() {
        for (int count : new int[]{0, 1, 2, 6}) {
            JsonObject value = collection(count, count);
            expectInvalid(value);
            for (int index = 0; index < count; index++) completeItem(value, index);
            value.addProperty("status", "COMPLETED");
            value.addProperty("completedCount", count);
            expectInvalid(value);
        }
    }

    @Test public void atLeastOneBasicItemIsRequiredEvenWithPersonalItemsAvailable() {
        expectInvalid(collection(3, 0));
        expectInvalid(collection(5, 0));
    }

    @Test public void pendingCannotContainActionItemsOrNonzeroCounts() {
        JsonObject populated = collection(3, 2);
        populated.addProperty("status", "PENDING");
        expectInvalid(populated);
        for (String key : new String[]{"totalCount", "completedCount", "basicCount", "personalCount"}) {
            JsonObject value = collection(0, 0);
            value.addProperty("status", "PENDING");
            value.addProperty(key, 1);
            expectInvalid(value);
        }
    }

    @Test public void duplicateIdsAreRejectedEvenAcrossDifferentGroups() {
        JsonObject value = collection(3, 2);
        item(value, 2).addProperty("id", item(value, 0).get("id").getAsLong());
        expectInvalid(value);
    }

    @Test public void unknownCategoryOrKindCannotBeSilentlyDisplayedAsAnotherGroup() {
        for (String category : new String[]{"", "NUTRITION ", "activity", "SLEEP", "UNKNOWN"}) {
            JsonObject value = collection(3, 2);
            item(value, 0).addProperty("category", category);
            expectInvalid(value);
        }
        for (String kind : new String[]{"", "basic", "BASIC ", "AI", "UNKNOWN"}) {
            JsonObject value = collection(3, 2);
            item(value, 0).addProperty("kind", kind);
            expectInvalid(value);
        }
    }

    @Test public void invalidStatusesAndCompletionCountMismatchesAreRejected() {
        for (String status : new String[]{"", "READY", "FAILED", "active", "ACTIVE "}) {
            JsonObject value = collection(3, 2);
            value.addProperty("status", status);
            expectInvalid(value);
        }
        for (String status : new String[]{"", "PENDING", "READY", "completed", "COMPLETED "}) {
            JsonObject value = collection(3, 2);
            item(value, 0).addProperty("status", status);
            expectInvalid(value);
        }
        JsonObject countMismatch = collection(3, 2);
        completeItem(countMismatch, 0);
        expectInvalid(countMismatch);
        JsonObject notAllCompleted = countMismatch.deepCopy();
        notAllCompleted.addProperty("completedCount", 1);
        notAllCompleted.addProperty("status", "COMPLETED");
        expectInvalid(notAllCompleted);
        JsonObject allCompletedButActive = collection(3, 2);
        for (int index = 0; index < 3; index++) completeItem(allCompletedButActive, index);
        allCompletedButActive.addProperty("completedCount", 3);
        expectInvalid(allCompletedButActive);
    }

    @Test public void datesMustBeIsoLocalDatesAndCompletedItemsRequireIsoInstants() {
        for (String date : new String[]{"", "2026-02-30", "2026-10-8", "2026/10/08", "2026-10-08T00:00:00Z"}) {
            JsonObject value = collection(3, 2);
            value.addProperty("missionDate", date);
            expectInvalid(value);
        }
        for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive(""), new com.google.gson.JsonPrimitive(DAY),
                new com.google.gson.JsonPrimitive("2026-10-08T03:10:00"),
                new com.google.gson.JsonPrimitive("not-an-instant"), new com.google.gson.JsonPrimitive(123)}) {
            JsonObject value = collection(3, 2);
            completeItem(value, 0);
            value.addProperty("completedCount", 1);
            item(value, 0).add("completedAt", invalid);
            expectInvalid(value);
        }
        JsonObject missing = collection(3, 2);
        completeItem(missing, 0);
        missing.addProperty("completedCount", 1);
        item(missing, 0).remove("completedAt");
        expectInvalid(missing);
    }

    @Test public void requiredTextAndEnumFieldsDoNotCoerceOtherJsonTypes() {
        for (String key : new String[]{"missionDate", "status", "generationSource"}) {
            for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                    new com.google.gson.JsonPrimitive(true), new com.google.gson.JsonPrimitive(1), new JsonArray()}) {
                JsonObject value = collection(3, 2);
                value.add(key, invalid);
                expectInvalid(value);
            }
        }
        for (String key : new String[]{"kind", "category", "actionCode", "targetUnit", "title", "description", "reason", "status"}) {
            JsonObject value = collection(3, 2);
            item(value, 0).addProperty(key, true);
            expectInvalid(value);
        }
        for (String key : new String[]{"actionCode", "targetUnit", "title", "description"}) {
            for (String blank : new String[]{"", " \t\n"}) {
                JsonObject value = collection(3, 2);
                item(value, 0).addProperty(key, blank);
                expectInvalid(value);
            }
        }
        JsonObject blankSource = collection(3, 2);
        blankSource.addProperty("generationSource", " \t");
        expectInvalid(blankSource);
    }

    @Test public void targetValuesMustBePositiveFiniteNumbersRatherThanStrings() {
        for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive(0), new com.google.gson.JsonPrimitive(-1),
                new com.google.gson.JsonPrimitive(Double.NaN), new com.google.gson.JsonPrimitive(Double.POSITIVE_INFINITY),
                new com.google.gson.JsonPrimitive(Double.NEGATIVE_INFINITY), new com.google.gson.JsonPrimitive("10"),
                new com.google.gson.JsonPrimitive(true), new JsonArray(), new JsonObject()}) {
            JsonObject value = collection(3, 2);
            item(value, 0).add("targetValue", invalid);
            expectInvalid(value);
        }
    }

    @Test public void dailyRewardAwardedRequiresARealBooleanRatherThanCoercibleTextOrNumbers() {
        for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive("false"), new com.google.gson.JsonPrimitive(0),
                new JsonArray(), new JsonObject()}) {
            JsonObject value = collection(3, 2);
            value.add("dailyRewardAwarded", invalid);
            expectInvalid(value);
        }
        for (JsonElement invalid : new JsonElement[]{JsonNull.INSTANCE,
                new com.google.gson.JsonPrimitive(0), new com.google.gson.JsonPrimitive(11),
                new com.google.gson.JsonPrimitive(10.5), new com.google.gson.JsonPrimitive("10"),
                new com.google.gson.JsonPrimitive(true), new JsonArray()}) {
            JsonObject value = collection(3, 2);
            value.add("dailyRewardXp", invalid);
            expectInvalid(value);
        }
    }

    @Test public void aLegacySingularMissionIsRejectedInsteadOfBecomingAnIncompleteCollection() {
        JsonObject legacy = new JsonObject();
        legacy.addProperty("id", 11);
        legacy.addProperty("missionDate", DAY);
        legacy.addProperty("category", "ACTIVITY");
        legacy.addProperty("title", "합성 단일 실천");
        legacy.addProperty("description", "이전 응답 계약입니다.");
        legacy.addProperty("reason", "");
        legacy.addProperty("status", "ACTIVE");
        expectInvalid(legacy);
        JsonObject wrapped = new JsonObject();
        wrapped.add("mission", legacy);
        expectInvalid(wrapped);
    }

    private static JsonObject collection(int count, int basics) {
        JsonObject value = new JsonObject();
        value.addProperty("id", 101);
        value.addProperty("missionDate", DAY);
        value.addProperty("status", "ACTIVE");
        value.addProperty("generationSource", "SYNTHETIC_RULES");
        value.addProperty("completedCount", 0);
        value.addProperty("totalCount", count);
        value.addProperty("basicCount", basics);
        value.addProperty("personalCount", count - basics);
        value.addProperty("dailyRewardXp", 10);
        value.addProperty("dailyRewardAwarded", false);
        JsonArray items = new JsonArray();
        String[] categories = {"NUTRITION", "ACTIVITY", "HYDRATION", "RECOVERY"};
        for (int index = 0; index < count; index++) {
            JsonObject item = new JsonObject();
            item.addProperty("id", index + 11);
            item.addProperty("kind", index < basics ? "BASIC" : "PERSONAL");
            item.addProperty("category", categories[index % categories.length]);
            item.addProperty("actionCode", "SYNTHETIC_ACTION_" + (index + 1));
            item.addProperty("targetValue", index + 10);
            item.addProperty("targetUnit", "synthetic-unit");
            item.addProperty("title", "합성 실천 " + (index + 1));
            item.addProperty("description", "검사 자료의 행동 " + (index + 1) + "를 실천하세요.");
            item.addProperty("reason", "");
            item.addProperty("status", "ACTIVE");
            item.add("completedAt", JsonNull.INSTANCE);
            items.add(item);
        }
        value.add("items", items);
        return value;
    }

    private static JsonObject item(JsonObject collection, int index) {
        return collection.getAsJsonArray("items").get(index).getAsJsonObject();
    }

    private static void completeItem(JsonObject collection, int index) {
        item(collection, index).addProperty("status", "COMPLETED");
        item(collection, index).addProperty("completedAt", COMPLETED_AT);
    }

    private static void assertIds(List<MissionCollection.Item> items, long... expected) {
        assertEquals(expected.length, items.size());
        for (int index = 0; index < expected.length; index++) assertEquals(expected[index], items.get(index).id);
    }

    private static void expectInvalid(JsonObject value) {
        try {
            MissionCollection.parse(value);
            fail("Malformed mission collection was accepted: " + value);
        } catch (IllegalArgumentException expected) {
            // Invalid collection input must not become a partial or singular fallback.
        }
    }

    private static void expectReadOnly(Runnable mutation) {
        try {
            mutation.run();
            fail("Parsed mission list was mutable");
        } catch (UnsupportedOperationException expected) {
            // Parsed lists are immutable snapshots of the response.
        }
    }
}
