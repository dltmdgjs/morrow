package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static com.daniel.health.morrow.data.RecordFeedbackReceipts.Decision.*;
import static org.junit.Assert.*;

/** Pure synthetic storage and receipts; no Android session, user records, network, or device access. */
public final class RecordFeedbackReceiptsTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 24);
    private static final String ACCOUNT = "https://api.example.invalid/|member:101";

    @Test public void firstConfirmedDailyEventIsClaimedBeforeCelebration() {
        Memory storage = new Memory();
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first, TODAY));
        assertEquals(1, storage.writes);
        assertEquals(2, saved(storage).size());
    }

    @Test public void sameEventIsSkippedWithoutWritingOrReplayingTheEffect() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        String committed = storage.value;
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
        assertEquals(committed, storage.value);
        assertEquals(1, storage.writes);
    }

    @Test public void recreatedLedgerAndSerializedResultKeepTheSameReceiptConsumed() {
        Memory storage = new Memory();
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first, TODAY));
        RecordSaveEvent restored = RecordSaveEvent.fromJson(first.toJson());
        assertNotNull(restored);
        assertEquals(first.eventId, restored.eventId);
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, restored, TODAY));
        assertEquals(1, storage.writes);
    }

    @Test public void aNewEventWithTheSameDailyMetadataOnlyConfirms() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first(TODAY), TODAY));
        RecordSaveEvent second = first(TODAY);
        assertEquals(CONFIRM, claim(ledger, ACCOUNT, second, TODAY));
        assertEquals(SKIP, claim(ledger, ACCOUNT, second, TODAY));
    }

    @Test public void ordinarySaveAndEditConfirmWithoutCreatingADailyCelebrationGuard() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent save = plain("CREATED", TODAY);
        RecordSaveEvent edit = plain("UPDATED", TODAY);
        assertEquals(CONFIRM, claim(ledger, ACCOUNT, save, TODAY));
        assertEquals(CONFIRM, claim(ledger, ACCOUNT, edit, TODAY));
        assertEquals(2, saved(storage).size());
        assertEquals(SKIP, claim(ledger, ACCOUNT, save, TODAY));
        assertEquals(SKIP, claim(ledger, ACCOUNT, edit, TODAY));
    }

    @Test public void theSameEventBelongsIndependentlyToEachAccount() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        assertEquals(CELEBRATE, claim(ledger, "https://api.example.invalid/|member:202", first, TODAY));
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
        assertEquals(4, saved(storage).size());
    }

    @Test public void theSameAccountOnAnotherServerHasIndependentReceipts() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        assertEquals(CELEBRATE, claim(ledger, "https://another-api.example.invalid/|member:101", first, TODAY));
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
    }

    @Test public void anotherKoreanDayCanCelebrateWithoutForgettingThePriorReceipt() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        LocalDate tomorrow = TODAY.plusDays(1);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first(tomorrow), tomorrow));
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, tomorrow));
    }

    @Test public void busyDayCannotEvictTheDailyGuardWhenOldEventHashesAreBoundedAway() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        for (int i = 0; i < 600; i++)
            assertEquals(CONFIRM, claim(ledger, ACCOUNT, plain("CREATED", TODAY), TODAY));
        assertEquals(512, saved(storage).size());
        // The event itself has expired from the bounded list, but the day's guard remains recent.
        assertEquals(CONFIRM, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first, TODAY));
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first, TODAY));
    }

    @Test public void receiptsAreBoundedTo512HashesAndContainNoRawAccountOrHealthInformation() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent last = null;
        for (int i = 0; i < 600; i++) {
            last = plain("CREATED", TODAY);
            assertEquals(CONFIRM, claim(ledger, ACCOUNT, last, TODAY));
        }
        JsonArray saved = saved(storage);
        assertEquals(512, saved.size());
        for (JsonElement entry : saved) assertTrue(entry.getAsString().matches("[a-f0-9]{64}"));
        assertTrue(storage.value.length() < 40_000);
        for (String raw : List.of(ACCOUNT, "member:", "api.example.invalid", TODAY.toString(),
                "FOOD", "CREATED", "record-day:", "currentStreak", last.eventId))
            assertFalse(raw, storage.value.contains(raw));
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, last, TODAY));
    }

    @Test public void missingStorageIsFreshButBlankStorageIsNotSilentlyReinitialized() {
        Memory fresh = new Memory();
        assertEquals(CELEBRATE, claim(new RecordFeedbackReceipts(fresh), ACCOUNT, first(TODAY), TODAY));
        Memory blank = new Memory(); blank.value = "";
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(blank), ACCOUNT, first(TODAY), TODAY));
        assertEquals(0, blank.writes);
    }

    @Test public void corruptTypesMalformedJsonAndInvalidHashEntriesFailClosedWithoutRepair() {
        for (String corrupt : List.of("broken", "null", "{}", "true", "[null]", "[false]", "[123]", "[{}]",
                "[\"not-a-hash\"]", "[\"" + "A".repeat(64) + "\"]", "[\"" + "a".repeat(63) + "\"]",
                "[\"" + "a".repeat(64) + "\",\"invalid\"]")) {
            Memory storage = new Memory(); storage.value = corrupt;
            assertEquals(corrupt, SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first(TODAY), TODAY));
            assertEquals(corrupt, storage.value);
            assertEquals(0, storage.writes);
        }
    }

    @Test public void oversizedStoredTextAndArraysFailClosed() {
        JsonArray overflow = new JsonArray();
        for (int i = 0; i < 513; i++) overflow.add("a".repeat(64));
        for (String invalid : List.of(" ".repeat(40_001), overflow.toString())) {
            Memory storage = new Memory(); storage.value = invalid;
            assertEquals(SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first(TODAY), TODAY));
            assertEquals(0, storage.writes);
        }
    }

    @Test public void readFailureDoesNotProduceAnEffectOrAttemptAWrite() {
        Memory storage = new Memory(); storage.throwRead = true;
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(storage), ACCOUNT, first(TODAY), TODAY));
        assertEquals(0, storage.writes);
    }

    @Test public void refusedWriteDoesNotProduceAnEffectOrConsumeAnUnpersistedReceipt() {
        Memory storage = new Memory(); storage.refuseWrite = true;
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
        assertNull(storage.value);
        storage.refuseWrite = false;
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
    }

    @Test public void writeExceptionFailsClosedAndKeepsEarlierReceipts() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(CELEBRATE, claim(ledger, ACCOUNT, first, TODAY));
        String committed = storage.value;
        storage.throwWrite = true;
        assertEquals(SKIP, claim(ledger, ACCOUNT, plain("CREATED", TODAY), TODAY));
        assertEquals(committed, storage.value);
        assertEquals(SKIP, claim(ledger, ACCOUNT, first, TODAY));
    }

    @Test public void absentArgumentsOrStorageNeverCreateAnEffect() {
        Memory storage = new Memory();
        RecordFeedbackReceipts ledger = new RecordFeedbackReceipts(storage);
        RecordSaveEvent first = first(TODAY);
        assertEquals(SKIP, ledger.claim(null, first, RecordFeedbackPolicy.present(first, TODAY)));
        assertEquals(SKIP, ledger.claim(ACCOUNT, null, RecordFeedbackPolicy.present(first, TODAY)));
        assertEquals(SKIP, ledger.claim(ACCOUNT, first, null));
        assertEquals(SKIP, claim(new RecordFeedbackReceipts(null), ACCOUNT, first, TODAY));
        assertEquals(0, storage.reads);
        assertEquals(0, storage.writes);
    }

    @Test public void concurrentLedgersSharingStorageClaimTheSameEventOnlyOnce() throws Exception {
        Memory storage = new Memory();
        RecordSaveEvent first = first(TODAY);
        var executor = Executors.newFixedThreadPool(2);
        try {
            Callable<RecordFeedbackReceipts.Decision> a = () -> claim(new RecordFeedbackReceipts(storage), ACCOUNT, first, TODAY);
            var results = executor.invokeAll(List.of(a, a));
            int celebrate = 0, skip = 0;
            for (var result : results) {
                RecordFeedbackReceipts.Decision value = result.get(5, TimeUnit.SECONDS);
                if (value == CELEBRATE) celebrate++;
                if (value == SKIP) skip++;
            }
            assertEquals(1, celebrate);
            assertEquals(1, skip);
            assertEquals(1, storage.writes);
        } finally { executor.shutdownNow(); }
    }

    private static RecordFeedbackReceipts.Decision claim(RecordFeedbackReceipts ledger, String account,
            RecordSaveEvent event, LocalDate today) {
        return ledger.claim(account, event, RecordFeedbackPolicy.present(event, today));
    }
    private static RecordSaveEvent first(LocalDate day) {
        JsonObject feedback = new JsonObject();
        feedback.addProperty("eventKey", "record-day:" + day);
        feedback.addProperty("kind", "FIRST_DAILY");
        feedback.addProperty("recordDate", day.toString());
        feedback.addProperty("today", day.toString());
        feedback.addProperty("currentStreak", 4);
        feedback.addProperty("firstEver", false);
        return RecordSaveEvent.confirmed("FOOD", "CREATED", day, feedback);
    }
    private static RecordSaveEvent plain(String operation, LocalDate date) {
        return RecordSaveEvent.confirmed("FOOD", operation, date, null);
    }
    private static JsonArray saved(Memory storage) { return JsonParser.parseString(storage.value).getAsJsonArray(); }

    private static final class Memory implements RecordFeedbackReceipts.Storage {
        String value;
        int reads, writes;
        boolean refuseWrite, throwRead, throwWrite;
        @Override public String read() {
            reads++;
            if (throwRead) throw new IllegalStateException("synthetic read failure");
            return value;
        }
        @Override public boolean write(String next) {
            writes++;
            if (throwWrite) throw new IllegalStateException("synthetic write failure");
            if (refuseWrite) return false;
            value = next;
            return true;
        }
    }
}
