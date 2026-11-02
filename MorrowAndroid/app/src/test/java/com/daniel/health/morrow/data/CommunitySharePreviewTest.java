package com.daniel.health.morrow.data;

import static org.junit.Assert.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

public class CommunitySharePreviewTest {
    private JsonObject source() {
        return JsonParser.parseString("{\"id\":17,\"memberId\":92,\"date\":\"2026-10-25\",\"foodName\":\"두부 정식\",\"amount\":300,\"amountUnit\":\"g\",\"calories\":450,\"protein\":null,\"carbohydrate\":50,\"fat\":10,\"foodMasterId\":4,\"email\":\"private@example.invalid\",\"bodyWeightUsed\":71.2,\"metSnapshot\":4,\"latitude\":37}").getAsJsonObject();
    }
    @Test public void defaultPreviewContainsOnlyChosenNameAndKind() {
        JsonObject preview = CommunitySharePreview.build("FOOD", source(), false, false);
        assertEquals(2, preview.size()); assertEquals("두부 정식", preview.get("name").getAsString());
        assertFalse(preview.toString().contains("memberId")); assertFalse(preview.toString().contains("calories"));
    }
    @Test public void nutritionIsOptInAndNullNeverBecomesZeroOrPrivateMetadata() {
        JsonObject preview = CommunitySharePreview.build("FOOD", source(), true, false);
        assertEquals("DATABASE", preview.get("nutritionSource").getAsString());
        assertFalse(preview.has("protein")); assertEquals("미공개", CommunitySharePreview.value(preview, "protein", " g"));
        for (String key : new String[]{"id", "memberId", "date", "email", "bodyWeightUsed", "metSnapshot", "latitude", "foodMasterId"}) assertFalse(preview.has(key));
    }
    @Test public void exerciseNeverPublishesWeightMetOrAuthorCalorieAmount() {
        JsonObject row=source(); row.addProperty("exerciseName", "빠르게 걷기"); row.addProperty("duration",30); row.addProperty("caloriesBurned",145);
        JsonObject hidden=CommunitySharePreview.build("EXERCISE",row,false,false);
        assertEquals(2,hidden.size());
        JsonObject visible=CommunitySharePreview.build("EXERCISE",row,true,true);
        assertEquals(30,visible.get("durationMinutes").getAsInt()); assertEquals(3,visible.size());
    }
    @Test public void unknownUnitsAreNotInventedAndObservedZeroRemainsZero() {
        JsonObject row=source(); row.remove("amountUnit"); row.addProperty("calories",0);
        JsonObject preview=CommunitySharePreview.build("FOOD",row,true,false);
        assertFalse(preview.has("unit")); assertEquals("0 kcal",CommunitySharePreview.value(preview,"calories"," kcal"));
    }
}
