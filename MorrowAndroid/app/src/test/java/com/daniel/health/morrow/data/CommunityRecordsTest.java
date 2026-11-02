package com.daniel.health.morrow.data;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import org.junit.Test;

public final class CommunityRecordsTest {
    @Test public void multipleRecordsPreserveTheirPublicOrderAndNullPrivacyFields() {
        JsonObject post = json("{record:{kind:'EXERCISE',name:'걷기'},records:[{kind:'EXERCISE',name:'걷기',durationMinutes:null},{kind:'EXERCISE',name:'스트레칭',durationMinutes:10}]}");
        List<JsonObject> rows = CommunityRecords.list(post);
        assertEquals(2, rows.size()); assertEquals("걷기", rows.get(0).get("name").getAsString());
        assertTrue(rows.get(0).get("durationMinutes").isJsonNull());
        assertEquals("스트레칭", rows.get(1).get("name").getAsString());
    }
    @Test public void explicitEmptyOrMalformedRecordsNeverResurrectsLegacyFirstRecord() {
        for (String value : new String[]{"[]", "null", "{}", "'wrong'", "[null,42,{}]"}) {
            JsonObject post = json("{record:{kind:'MEAL',name:'현미밥'},records:" + value + "}");
            assertTrue(CommunityRecords.list(post).isEmpty());
        }
    }
    @Test public void absentArraySupportsTheLegacySingleSnapshotOnly() {
        List<JsonObject> rows = CommunityRecords.list(json("{record:{kind:'MEAL',name:'현미밥',calories:300}}"));
        assertEquals(1, rows.size()); assertEquals(300, rows.get(0).get("calories").getAsInt());
        assertTrue(CommunityRecords.list(json("{record:null}")).isEmpty());
        assertTrue(CommunityRecords.list(null).isEmpty());
    }
    @Test public void returnedSnapshotsAreDeepCopiesAndTheListCannotBeExpanded() {
        JsonObject post = json("{records:[{kind:'MEAL',name:'현미밥',nested:{amount:200}}]}");
        List<JsonObject> rows = CommunityRecords.list(post);
        rows.get(0).getAsJsonObject("nested").addProperty("amount", 900);
        assertEquals(200, post.getAsJsonArray("records").get(0).getAsJsonObject().getAsJsonObject("nested").get("amount").getAsInt());
        post.getAsJsonArray("records").get(0).getAsJsonObject().addProperty("name", "변경");
        assertEquals("현미밥", rows.get(0).get("name").getAsString());
        try { rows.add(new JsonObject()); fail(); } catch (UnsupportedOperationException expected) { }
    }
    @Test public void invalidSnapshotShapesAreSkippedWithoutInventingAReplacement() {
        List<JsonObject> rows = CommunityRecords.list(json("{records:[{kind:'WEIGHT',name:'체중'},{kind:'EXERCISE',name:' '},{kind:'MEAL',name:3},{kind:'EXERCISE',name:'걷기'}]}"));
        assertEquals(1, rows.size()); assertEquals("걷기", rows.get(0).get("name").getAsString());
    }
    @Test public void untrustedResponseCannotExpandBeyondTenPublicSnapshots() {
        JsonObject post = json("{records:[]}");
        for (int i = 0; i < 20; i++) post.getAsJsonArray("records").add(json("{kind:'EXERCISE',name:'걷기'}"));
        assertEquals(10, CommunityRecords.list(post).size());
    }
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
}
