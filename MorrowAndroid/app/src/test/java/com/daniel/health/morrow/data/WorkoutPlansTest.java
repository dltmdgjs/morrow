package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure contract tests: no session, Android UI, DB, Google, or AI connection. */
public final class WorkoutPlansTest {
    private static final String DAY = "2026-10-10";
    private static final String COMPLETED_AT = "2026-10-10T03:30:00Z";

    @Test public void emptyTodayIsValidWithoutInventingAnExerciseOrPlan() {
        JsonObject value = collection(); value.add("plans", new JsonArray());
        WorkoutPlans parsed = WorkoutPlans.parse(value);
        assertEquals(LocalDate.parse(DAY), parsed.date);
        assertTrue(parsed.plans.isEmpty());
    }

    @Test public void retainsServerIdentityNamesMinutesAndReasonWithoutRecordingAnything() {
        WorkoutPlans parsed = WorkoutPlans.parse(collection());
        WorkoutPlans.Plan plan = parsed.plans.get(0); WorkoutPlans.Item item = plan.items.get(0);
        assertEquals(61L, plan.id); assertEquals(12L, plan.sourceMessageId);
        assertEquals(LocalDate.parse(DAY), plan.date); assertEquals("오늘의 운동", plan.title);
        assertEquals(2, plan.totalCount); assertEquals(0, plan.completedCount); assertEquals(40, plan.totalMinutes);
        assertEquals(611L, item.id); assertEquals(91L, item.exerciseMasterId);
        assertEquals("가볍게 걷기", item.name); assertEquals(25, item.durationMinutes); assertEquals("일상에서 움직이는 시간을 늘려요.", item.reason);
        assertFalse(item.completed); assertNull(item.exerciseRecordId); assertNull(item.caloriesBurned);
    }

    @Test public void completedItemRetainsExactlyTheServerCreatedExerciseRecord() {
        JsonObject value = collection(); complete(value, 0);
        WorkoutPlans.Plan plan = WorkoutPlans.parse(value).plans.get(0); WorkoutPlans.Item item = plan.items.get(0);
        assertTrue(item.completed); assertEquals(Long.valueOf(801), item.exerciseRecordId);
        assertEquals(Integer.valueOf(112), item.caloriesBurned);
        assertEquals(COMPLETED_AT, item.completedAt); assertEquals(1, plan.completedCount);
        assertFalse(plan.items.get(1).completed);
    }

    @Test public void legitimateZeroCaloriesIsNotTreatedAsUnknown() {
        JsonObject value = collection(); complete(value, 0); item(value, 0).addProperty("caloriesBurned", 0);
        assertEquals(Integer.valueOf(0), WorkoutPlans.parse(value).plans.get(0).items.get(0).caloriesBurned);
    }

    @Test public void snapshotsAreImmutableAndIndependentFromMutableJson() {
        JsonObject value = collection(); JsonObject original = value.deepCopy(); WorkoutPlans parsed = WorkoutPlans.parse(value);
        assertEquals(original, value);
        plan(value).addProperty("title", "외부 변경"); item(value, 0).addProperty("durationMinutes", 80);
        value.getAsJsonArray("plans").remove(0);
        assertEquals("오늘의 운동", parsed.plans.get(0).title); assertEquals(25, parsed.plans.get(0).items.get(0).durationMinutes);
        assertThrows(UnsupportedOperationException.class, () -> parsed.plans.clear());
        assertThrows(UnsupportedOperationException.class, () -> parsed.plans.get(0).items.clear());
    }

    @Test public void missingRootsWrongListsAndNonObjectRowsAreRejected() {
        invalid(null);
        for (String field : new String[]{"date", "plans"}) { JsonObject value = collection(); value.remove(field); invalid(value); }
        for (String raw : new String[]{"null", "{}", "true", "\"[]\""}) {
            JsonObject value = collection(); value.add("plans", JsonParser.parseString(raw)); invalid(value);
        }
        JsonObject value = collection(); value.getAsJsonArray("plans").add(JsonNull.INSTANCE); invalid(value);
        value = collection(); plan(value).getAsJsonArray("items").add(new JsonArray()); invalid(value);
    }

    @Test public void invalidOrCrossDayPlanDatesCannotAppearInTodaysChecklist() {
        for (String date : new String[]{"2026-10-11", "2026-10-32", "2026-10-10T00:00:00", "not-a-date"}) {
            JsonObject value = collection(); plan(value).addProperty("date", date); invalid(value);
        }
        JsonObject value = collection(); value.addProperty("date", "2026-10-32"); invalid(value);
    }

    @Test public void planItemAndSourceIdsRequirePositiveExactNumbers() {
        for (String raw : new String[]{"0", "-1", "1.5", "\"61\"", "true", "9223372036854775808", "1e99999999"}) {
            for (String field : new String[]{"id", "sourceMessageId"}) {
                JsonObject value = collection(); plan(value).add(field, JsonParser.parseString(raw)); invalid(value);
            }
            for (String field : new String[]{"id", "exerciseMasterId"}) {
                JsonObject value = collection(); item(value, 0).add(field, JsonParser.parseString(raw)); invalid(value);
            }
        }
    }

    @Test public void duplicatePlanAndItemIdentityIsRejectedInsteadOfSilentlyMerging() {
        JsonObject value = collection(); value.getAsJsonArray("plans").add(plan(value).deepCopy()); invalid(value);
        value = collection(); item(value, 1).addProperty("id", 611); invalid(value);
    }

    @Test public void sourcesAndItemIdsAreUniqueAcrossPlansButExercisesMayRecurInAnotherPlan() {
        JsonObject value = collection(); JsonObject second = plan(value).deepCopy(); second.addProperty("id", 62); second.addProperty("sourceMessageId", 13);
        second.getAsJsonArray("items").get(0).getAsJsonObject().addProperty("id", 621); second.getAsJsonArray("items").get(1).getAsJsonObject().addProperty("id", 622);
        value.getAsJsonArray("plans").add(second); assertEquals(2, WorkoutPlans.parse(value).plans.size());
        second.addProperty("sourceMessageId", 12); invalid(value); second.addProperty("sourceMessageId", 13);
        second.getAsJsonArray("items").get(0).getAsJsonObject().addProperty("id", 611); invalid(value);
    }

    @Test public void duplicateExerciseWithinOnePlanIsRejected() {
        JsonObject value = collection(); item(value, 1).addProperty("exerciseMasterId", 91); invalid(value);
    }

    @Test public void itemCountMustRemainOneToFiveAndCannotHideMissingRows() {
        JsonObject value = collection(); plan(value).add("items", new JsonArray()); plan(value).addProperty("totalCount", 0); plan(value).addProperty("totalMinutes", 0); invalid(value);
        value = collection(); JsonArray items = plan(value).getAsJsonArray("items");
        for (int index = 0; index < 4; index++) { JsonObject row = item(value, 0).deepCopy(); row.addProperty("id", 620 + index); row.addProperty("exerciseMasterId", 100 + index); row.addProperty("durationMinutes", 1); items.add(row); }
        plan(value).addProperty("totalCount", 6); plan(value).addProperty("totalMinutes", 44); invalid(value);
        value = collection(); plan(value).addProperty("totalCount", 3); invalid(value);
    }

    @Test public void durationsAreWholeMinutesBetweenOneAndOneHundredEighty() {
        for (String raw : new String[]{"0", "-1", "181", "25.5", "\"25\"", "true", "1e99999999"}) {
            JsonObject value = collection(); item(value, 0).add("durationMinutes", JsonParser.parseString(raw)); invalid(value);
        }
        JsonObject value = collection(); item(value, 0).addProperty("durationMinutes", 180); plan(value).addProperty("totalMinutes", 195);
        assertEquals(180, WorkoutPlans.parse(value).plans.get(0).items.get(0).durationMinutes);
    }

    @Test public void sumOfMinutesMustMatchItemsAndCannotExceedFourHours() {
        JsonObject value = collection(); plan(value).addProperty("totalMinutes", 41); invalid(value);
        value = collection(); item(value, 0).addProperty("durationMinutes", 180); item(value, 1).addProperty("durationMinutes", 61);
        plan(value).addProperty("totalMinutes", 241); invalid(value);
        value = collection(); item(value, 0).addProperty("durationMinutes", 180); item(value, 1).addProperty("durationMinutes", 60); plan(value).addProperty("totalMinutes", 240);
        assertEquals(240, WorkoutPlans.parse(value).plans.get(0).totalMinutes);
    }

    @Test public void completionFlagsAreRealBooleansAndCountsMatchItems() {
        for (String raw : new String[]{"\"true\"", "1", "null", "{}"}) { JsonObject value = collection(); item(value, 0).add("completed", JsonParser.parseString(raw)); invalid(value); }
        JsonObject value = collection(); plan(value).addProperty("completedCount", 1); invalid(value);
        value = collection(); complete(value, 0); plan(value).addProperty("completedCount", 0); invalid(value);
    }

    @Test public void pendingItemsCannotPretendThatAnExerciseWasCreated() {
        for (String field : new String[]{"exerciseRecordId", "caloriesBurned", "completedAt"}) {
            JsonObject value = collection(); complete(value, 0); item(value, 0).addProperty("completed", false); plan(value).addProperty("completedCount", 0);
            for (String other : new String[]{"exerciseRecordId", "caloriesBurned", "completedAt"}) if (!field.equals(other)) item(value, 0).add(other, JsonNull.INSTANCE);
            invalid(value);
        }
    }

    @Test public void completedItemsRequireRecordCaloriesAndValidCompletionTime() {
        for (String field : new String[]{"exerciseRecordId", "caloriesBurned", "completedAt"}) { JsonObject value = collection(); complete(value, 0); item(value, 0).add(field, JsonNull.INSTANCE); invalid(value); }
        for (String raw : new String[]{"0", "-1", "1.5", "\"801\""}) { JsonObject value = collection(); complete(value, 0); item(value, 0).add("exerciseRecordId", JsonParser.parseString(raw)); invalid(value); }
        for (String raw : new String[]{"-1", "\"112\"", "true", "1e99999999"}) { JsonObject value = collection(); complete(value, 0); item(value, 0).add("caloriesBurned", JsonParser.parseString(raw)); invalid(value); }
        for (String raw : new String[]{"", "yesterday", "2026-10-10"}) { JsonObject value = collection(); complete(value, 0); item(value, 0).addProperty("completedAt", raw); invalid(value); }
    }

    @Test public void blankNamesAndMalformedTextDoNotProduceAnActionableChecklist() {
        for (String field : new String[]{"name", "reason"}) { JsonObject value = collection(); item(value, 0).add(field, new JsonObject()); invalid(value); }
        JsonObject value = collection(); item(value, 0).addProperty("name", "  "); invalid(value);
    }

    private static void invalid(JsonObject value) { assertThrows(IllegalArgumentException.class, () -> WorkoutPlans.parse(value)); }
    static JsonObject collection() {
        return JsonParser.parseString("{\"date\":\"" + DAY + "\",\"plans\":[{\"id\":61,\"date\":\"" + DAY + "\",\"sourceMessageId\":12,\"title\":\"오늘의 운동\",\"items\":[{\"id\":611,\"exerciseMasterId\":91,\"name\":\"가볍게 걷기\",\"durationMinutes\":25,\"reason\":\"일상에서 움직이는 시간을 늘려요.\",\"completed\":false,\"exerciseRecordId\":null,\"caloriesBurned\":null,\"completedAt\":null},{\"id\":612,\"exerciseMasterId\":92,\"name\":\"실내 자전거\",\"durationMinutes\":15,\"reason\":\"무리하지 않는 강도예요.\",\"completed\":false,\"exerciseRecordId\":null,\"caloriesBurned\":null,\"completedAt\":null}],\"completedCount\":0,\"totalCount\":2,\"totalMinutes\":40}]}").getAsJsonObject();
    }
    private static JsonObject plan(JsonObject value) { return value.getAsJsonArray("plans").get(0).getAsJsonObject(); }
    private static JsonObject item(JsonObject value, int index) { return plan(value).getAsJsonArray("items").get(index).getAsJsonObject(); }
    private static void complete(JsonObject value, int index) {
        JsonObject row = item(value, index); row.addProperty("completed", true); row.addProperty("exerciseRecordId", 801);
        row.addProperty("caloriesBurned", 112); row.addProperty("completedAt", COMPLETED_AT); plan(value).addProperty("completedCount", 1);
    }
}
