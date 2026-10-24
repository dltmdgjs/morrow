package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;

/** Receipt-only serialization: stable IDs and no health/profile payloads in activity results. */
public final class RecordSaveEventTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 24);

    @Test public void serializationKeepsTheSameIdAndReceiptAcrossRepeatedRoundTrips() {
        RecordSaveEvent original = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, feedback());
        assertEquals(original.eventId, UUID.fromString(original.eventId).toString());
        String encoded = original.toJson();
        RecordSaveEvent once = RecordSaveEvent.fromJson(encoded);
        RecordSaveEvent twice = RecordSaveEvent.fromJson(once.toJson());
        assertEquals(original.eventId, once.eventId);
        assertEquals(original.eventId, twice.eventId);
        assertEquals(original.recordType, twice.recordType);
        assertEquals(original.operation, twice.operation);
        assertEquals(original.recordDate, twice.recordDate);
        assertEquals(original.recordFeedback, twice.recordFeedback);
        assertEquals(encoded, twice.toJson());
    }

    @Test public void separatelyConfirmedSavesHaveDifferentIdsEvenOnTheSameDay() {
        RecordSaveEvent first = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, feedback());
        RecordSaveEvent second = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, feedback());
        assertNotEquals(first.eventId, second.eventId);
    }

    @Test public void allSupportedRecordKindsAndCreateOrUpdateRoundTripWithoutFeedback() {
        for (String type : new String[]{"FOOD", "EXERCISE", "WEIGHT"}) {
            for (String operation : new String[]{"CREATED", "UPDATED"}) {
                RecordSaveEvent event = RecordSaveEvent.confirmed(type, operation, DAY, null);
                RecordSaveEvent restored = RecordSaveEvent.fromJson(event.toJson());
                assertNotNull(restored);
                assertEquals(type, restored.recordType);
                assertEquals(operation, restored.operation);
                assertNull(restored.recordFeedback);
            }
        }
    }

    @Test public void confirmedRejectsUnsupportedTypesOperationsAndMissingDates() {
        for (String type : new String[]{"food", "MEMBER", "", null}) {
            assertThrows(IllegalArgumentException.class,
                    () -> RecordSaveEvent.confirmed(type, "CREATED", DAY, null));
        }
        for (String operation : new String[]{"UPSERTED", "DELETED", "created", "", null}) {
            assertThrows(IllegalArgumentException.class,
                    () -> RecordSaveEvent.confirmed("FOOD", operation, DAY, null));
        }
        assertThrows(IllegalArgumentException.class,
                () -> RecordSaveEvent.confirmed("FOOD", "CREATED", null, null));
    }

    @Test public void receiptRejectsInvalidJsonWrongTopLevelAndOversizedInput() {
        for (String input : new String[]{null, "", "{", "null", "[]", "true", "1", "\"text\"", "{}"})
            assertNull(RecordSaveEvent.fromJson(input));
        assertNull(RecordSaveEvent.fromJson(" ".repeat(4097)));
        JsonObject encoded = receipt();
        encoded.addProperty("ignoredExtra", "x".repeat(4096));
        assertNull(RecordSaveEvent.fromJson(encoded.toString()));
    }

    @Test public void missingOrWrongTypedRequiredFieldsAreRejected() {
        for (String field : new String[]{"version", "eventId", "recordType", "operation", "recordDate"}) {
            JsonObject encoded = receipt();
            encoded.remove(field);
            assertNull("missing " + field, RecordSaveEvent.fromJson(encoded.toString()));
            for (int mode = 0; mode < 3; mode++) {
                encoded = receipt();
                encoded.add(field, mode == 0 ? JsonNull.INSTANCE : mode == 1 ? new JsonObject() : new JsonArray());
                assertNull("wrong type " + field, RecordSaveEvent.fromJson(encoded.toString()));
            }
        }
        for (String field : new String[]{"eventId", "recordType", "operation", "recordDate"}) {
            JsonObject encoded = receipt();
            encoded.addProperty(field, 1);
            assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        }
    }

    @Test public void unsupportedFractionalStringAndBooleanVersionsAreRejected() {
        for (String version : new String[]{"0", "2", "1.5", "999999999999999999999999"}) {
            JsonObject encoded = receipt();
            encoded.add("version", JsonParser.parseString(version));
            assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        }
        JsonObject encoded = receipt();
        encoded.addProperty("version", "1");
        assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        encoded.addProperty("version", true);
        assertNull(RecordSaveEvent.fromJson(encoded.toString()));
    }

    @Test public void malformedIdsDatesAndUnsupportedValuesAreRejected() {
        for (String invalid : new String[]{"not-a-uuid", "1-1-1-1-1", "", "FFFFFFFF-FFFF-FFFF-FFFF-FFFFFFFFFFFF"}) {
            JsonObject encoded = receipt();
            encoded.addProperty("eventId", invalid);
            assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        }
        for (String invalid : new String[]{"2026-02-30", "2026/10/24", "not-a-date", ""}) {
            JsonObject encoded = receipt();
            encoded.addProperty("recordDate", invalid);
            assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        }
        JsonObject encoded = receipt();
        encoded.addProperty("recordType", "MEMBER");
        assertNull(RecordSaveEvent.fromJson(encoded.toString()));
        encoded = receipt();
        encoded.addProperty("operation", "DELETED");
        assertNull(RecordSaveEvent.fromJson(encoded.toString()));
    }

    @Test public void sourceFeedbackIsCopiedBeforeTheCallerCanMutateIt() {
        JsonObject source = feedback();
        RecordSaveEvent event = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, source);
        source.addProperty("currentStreak", 99);
        source.addProperty("eventKey", "changed");
        source.remove("kind");
        assertEquals(7, event.recordFeedback.get("currentStreak").getAsInt());
        assertEquals("record-day:2026-10-24", event.recordFeedback.get("eventKey").getAsString());
        assertEquals("FIRST_DAILY", event.recordFeedback.get("kind").getAsString());
    }

    @Test public void deserializedFeedbackDoesNotAliasAnotherReceipt() {
        RecordSaveEvent first = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, feedback());
        RecordSaveEvent second = RecordSaveEvent.fromJson(first.toJson());
        second.recordFeedback.addProperty("currentStreak", 99);
        assertEquals(7, first.recordFeedback.get("currentStreak").getAsInt());
        assertNotSame(first.recordFeedback, second.recordFeedback);
    }

    @Test public void onlyTheSixPrimitiveFeedbackFieldsCanReachAnActivityResult() {
        JsonObject source = feedback();
        source.addProperty("foodName", "private-food-name");
        source.addProperty("amount", 500);
        source.addProperty("memberId", 123);
        source.addProperty("accessToken", "private-token");
        source.add("profile", new JsonObject());
        RecordSaveEvent event = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, source);
        assertEquals(6, event.recordFeedback.size());
        JsonObject encoded = JsonParser.parseString(event.toJson()).getAsJsonObject();
        assertEquals(6, encoded.getAsJsonObject("recordFeedback").size());
        assertFalse(event.toJson().contains("private-food-name"));
        assertFalse(event.toJson().contains("private-token"));
        assertFalse(event.toJson().contains("memberId"));
        assertFalse(event.toJson().contains("profile"));
    }

    @Test public void topLevelExtraFieldsAreIgnoredAndNotSerializedAgain() {
        JsonObject encoded = receipt();
        encoded.addProperty("accessToken", "private-token");
        encoded.addProperty("foodName", "private-food-name");
        encoded.addProperty("memberId", 123);
        RecordSaveEvent event = RecordSaveEvent.fromJson(encoded.toString());
        assertNotNull(event);
        assertFalse(event.toJson().contains("private-token"));
        assertFalse(event.toJson().contains("private-food-name"));
        assertFalse(event.toJson().contains("memberId"));
    }

    @Test public void nonprimitiveFeedbackFieldsAreOmittedWithoutTurningAReceiptIntoAnError() {
        JsonObject source = feedback();
        source.add("eventKey", new JsonObject());
        source.add("currentStreak", new JsonArray());
        source.add("firstEver", JsonNull.INSTANCE);
        RecordSaveEvent event = RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, source);
        assertFalse(event.recordFeedback.has("eventKey"));
        assertFalse(event.recordFeedback.has("currentStreak"));
        assertFalse(event.recordFeedback.has("firstEver"));
        assertNotNull(RecordSaveEvent.fromJson(event.toJson()));
    }

    @Test public void oversizedFeedbackIsDiscardedWhileTheConfirmedSaveRemainsUsable() {
        JsonObject source = feedback();
        source.addProperty("extra", "x".repeat(2049));
        RecordSaveEvent event = RecordSaveEvent.confirmed("WEIGHT", "UPDATED", DAY, source);
        assertNull(event.recordFeedback);
        RecordSaveEvent restored = RecordSaveEvent.fromJson(event.toJson());
        assertNotNull(restored);
        assertEquals("UPDATED", restored.operation);
        assertNull(restored.recordFeedback);
    }

    @Test public void missingNullOrNonobjectFeedbackFallsBackToAReceiptWithoutMetadata() {
        for (int mode = 0; mode < 5; mode++) {
            JsonObject encoded = receipt();
            if (mode == 0) encoded.remove("recordFeedback");
            else if (mode == 1) encoded.add("recordFeedback", JsonNull.INSTANCE);
            else if (mode == 2) encoded.addProperty("recordFeedback", "FIRST_DAILY");
            else if (mode == 3) encoded.add("recordFeedback", new JsonArray());
            else encoded.addProperty("recordFeedback", true);
            RecordSaveEvent event = RecordSaveEvent.fromJson(encoded.toString());
            assertNotNull(event);
            assertNull(event.recordFeedback);
        }
    }

    private static JsonObject receipt() {
        return JsonParser.parseString(RecordSaveEvent.confirmed("FOOD", "CREATED", DAY, feedback()).toJson())
                .getAsJsonObject();
    }

    private static JsonObject feedback() {
        JsonObject value = new JsonObject();
        value.addProperty("eventKey", "record-day:2026-10-24");
        value.addProperty("kind", "FIRST_DAILY");
        value.addProperty("recordDate", DAY.toString());
        value.addProperty("today", DAY.toString());
        value.addProperty("currentStreak", 7);
        value.addProperty("firstEver", false);
        return value;
    }
}
