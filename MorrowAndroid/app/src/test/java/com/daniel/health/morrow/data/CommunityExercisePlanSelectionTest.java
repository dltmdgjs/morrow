package com.daniel.health.morrow.data;

import static org.junit.Assert.*;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.text.Normalizer;
import java.util.Locale;
import org.junit.Test;

/** Pure matching/initial-value policy. No network, account, Android runtime, or health writes. */
public final class CommunityExercisePlanSelectionTest {
    @Test public void linkedIdRequiresAnExerciseAndAPositiveIntegralNumericMasterId() {
        assertEquals(900001, CommunityExercisePlanSelection.linkedMasterId(record("exerciseMasterId", "900001")));
        assertEquals(7, CommunityExercisePlanSelection.linkedMasterId(record("exerciseMasterId", "7.0")));
        for (String value : new String[]{"null", "0", "-1", "1.5", "true", "[]", "{}", "'900001'", "9223372036854775808"})
            assertEquals(0, CommunityExercisePlanSelection.linkedMasterId(record("exerciseMasterId", value)));
        assertEquals(0, CommunityExercisePlanSelection.linkedMasterId(object("{kind:'MEAL',exerciseMasterId:7}")));
        assertEquals(0, CommunityExercisePlanSelection.linkedMasterId(object("{}")));
        assertEquals(0, CommunityExercisePlanSelection.linkedMasterId(null));
    }
    @Test public void exactLookupUsesTheSameNfcWhitespaceAndRootCaseRulesAsTheServer() {
        String decomposed = Normalizer.normalize("빠르게 걷기", Normalizer.Form.NFD);
        JsonArray candidates = array("[{id:9,name:'빠르게걷기',inputType:'DURATION'}]");
        assertEquals(9, CommunityExercisePlanSelection.exactMasterId(" \t" + decomposed + "\n", candidates));
        Locale old = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertEquals(10, CommunityExercisePlanSelection.exactMasterId("PILATES",
                    array("[{id:10,name:'pi la tes',inputType:'DURATION'}]")));
        } finally { Locale.setDefault(old); }
    }
    @Test public void differentExactIdsAreAmbiguousInsteadOfPickingTheFirstRow() {
        JsonArray candidates = array("[{id:9,name:'빠르게 걷기',inputType:'DURATION'},{id:10,name:'빠르게걷기',inputType:'DURATION'}]");
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("빠르게 걷기", candidates));
    }
    @Test public void duplicateRowsOfTheSameMasterAreOneMatchAndUnrelatedNamesDoNotMatter() {
        JsonArray candidates = array("[{id:9,name:'걷기',inputType:'DURATION'},{id:9,name:'걷 기',inputType:'DURATION'},{id:10,name:'빠르게 걷기',inputType:'DURATION'}]");
        assertEquals(9, CommunityExercisePlanSelection.exactMasterId("걷기", candidates));
    }
    @Test public void prefixesSimilarMovementsAndCompatibilityCharactersNeverBecomeAnExactMatch() {
        JsonArray candidates = array("[{id:9,name:'빠르게 걷기',inputType:'DURATION'},{id:10,name:'실내 자전거',inputType:'DURATION'}]");
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("걷기", candidates));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("자전거", candidates));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("PILATES",
                array("[{id:3,name:'ＰＩＬＡＴＥＳ',inputType:'DURATION'}]")));
    }
    @Test public void onlyDurationRowsWithStrictNumericPositiveIntegerIdsAreCandidates() {
        JsonArray candidates = array("[null,{},42,{id:1,name:'걷기',inputType:'COUNT'},{id:2,name:'걷기'},{id:'3',name:'걷기',inputType:'DURATION'},{id:4.5,name:'걷기',inputType:'DURATION'},{id:-6,name:'걷기',inputType:'DURATION'},{id:7,name:42,inputType:'DURATION'}]");
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("걷기", candidates));
    }
    @Test public void missingAndUnavailableLookupNeverProduceAFallback() {
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId(null, new JsonArray()));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("", new JsonArray()));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("걷기", null));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("걷기", new JsonArray()));
    }
    @Test public void publiclySharedWholeMinutesAreKeptWithinThePlanLimit() {
        assertEquals("1", CommunityExercisePlanSelection.initialMinutes(record("durationMinutes", "1")));
        assertEquals("20", CommunityExercisePlanSelection.initialMinutes(record("durationMinutes", "20.0")));
        assertEquals("180", CommunityExercisePlanSelection.initialMinutes(record("durationMinutes", "180")));
    }
    @Test public void hiddenInvalidOrOtherRecordTimesRemainBlankNotThirtyMinutes() {
        for (String value : new String[]{"null", "0", "-1", "1.5", "181", "true", "[]", "{}", "'30'", "9223372036854775808"})
            assertEquals("", CommunityExercisePlanSelection.initialMinutes(record("durationMinutes", value)));
        assertEquals("", CommunityExercisePlanSelection.initialMinutes(object("{kind:'EXERCISE',duration:30}")));
        assertEquals("", CommunityExercisePlanSelection.initialMinutes(object("{kind:'MEAL',durationMinutes:30}")));
        assertEquals("", CommunityExercisePlanSelection.initialMinutes(null));
    }
    @Test public void lookupNamePreservesTheOriginalTrimmedNameAndCountsCodePointsNotUtf16Units() {
        JsonObject record = object("{kind:'EXERCISE',name:'  빠르게  걷기  '}");
        assertEquals("빠르게  걷기", CommunityExercisePlanSelection.lookupName(record));
        assertEquals("  빠르게  걷기  ", record.get("name").getAsString());
        String hundred = "🏃".repeat(100); record.addProperty("name", hundred);
        assertEquals(hundred, CommunityExercisePlanSelection.lookupName(record));
        record.addProperty("name", hundred + "🏃"); assertEquals("", CommunityExercisePlanSelection.lookupName(record));
    }
    @Test public void invalidOrOverlongNamesAreNotTruncatedIntoAnotherExercise() {
        for (String value : new String[]{"null", "42", "true", "[]", "{}", "''", "'   '", "'\u2003'"})
            assertEquals("", CommunityExercisePlanSelection.lookupName(record("name", value)));
        assertEquals("", CommunityExercisePlanSelection.lookupName(object("{kind:'MEAL',name:'걷기'}")));
        assertEquals("", CommunityExercisePlanSelection.lookupName(null));
        assertEquals(0, CommunityExercisePlanSelection.exactMasterId("걷".repeat(101), array("[{id:2,name:'걷기',inputType:'DURATION'}]")));
    }
    private static JsonObject record(String key, String value) {
        JsonObject record = object("{kind:'EXERCISE',name:'빠르게 걷기'}"); record.add(key, JsonParser.parseString(value)); return record;
    }
    private static JsonObject object(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private static JsonArray array(String value) { return JsonParser.parseString(value).getAsJsonArray(); }
}
