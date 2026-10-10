package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** A validated catalog selection, not a prose parser or an automatic exercise record. */
public final class ChatWorkoutPresentationTest {
    @Test public void workoutSelectionPreservesServerIdsDurationsAndReason() {
        ChatPresentation data = ChatPresentation.parse(presentation()); ChatPresentation.Block block = data.blocks.get(0);
        assertEquals(ChatPresentation.Type.WORKOUT_OPTIONS, block.type); assertEquals(LocalDate.of(2026, 10, 10), block.startDate);
        assertEquals(block.startDate, block.endDate); assertEquals(2, block.workouts.size());
        assertEquals(91L, block.workouts.get(0).exerciseMasterId); assertEquals("가볍게 걷기", block.workouts.get(0).name);
        assertEquals(25, block.workouts.get(0).durationMinutes); assertEquals("일상에서 움직이는 시간을 늘려요.", block.workouts.get(0).reason);
    }
    @Test public void nullUnknownAndFuturePayloadsRemainTextOnly() {
        assertFalse(ChatPresentation.parse(null).available());
        JsonObject value = presentation(); value.addProperty("version", 99); assertFalse(ChatPresentation.parse(value).available());
        value = presentation(); first(value).addProperty("type", "FUTURE_WORKOUT_OPTIONS"); assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void missingWrongOrEmptyWorkoutListsCannotCreateAPlan() {
        for (String raw : new String[]{"null", "{}", "true", "\"[]\"", "[]"}) {
            JsonObject value = presentation(); first(value).add("workouts", JsonParser.parseString(raw)); assertFalse(raw, ChatPresentation.parse(value).available());
        }
        JsonObject value = presentation(); first(value).remove("workouts"); assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void idsMustBePositiveWholeNumericCatalogReferences() {
        for (String raw : new String[]{"0", "-1", "1.5", "\"91\"", "true", "9223372036854775808", "1e99999999"}) {
            JsonObject value = presentation(); first(value).getAsJsonArray("workouts").remove(1); workout(value).add("exerciseMasterId", JsonParser.parseString(raw));
            assertFalse(raw, ChatPresentation.parse(value).available());
        }
    }
    @Test public void durationMustBeBoundedWholeMinutes() {
        for (String raw : new String[]{"0", "-1", "181", "25.5", "\"25\"", "true", "1e99999999"}) {
            JsonObject value = presentation(); first(value).getAsJsonArray("workouts").remove(1); workout(value).add("durationMinutes", JsonParser.parseString(raw));
            assertFalse(raw, ChatPresentation.parse(value).available());
        }
    }
    @Test public void oneToFiveSelectionsIsSupportedButSixIsRejected() {
        JsonObject value = presentation(); JsonArray rows = first(value).getAsJsonArray("workouts");
        for (int index = 0; index < 3; index++) { JsonObject row = workout(value).deepCopy(); row.addProperty("exerciseMasterId", 100 + index); row.addProperty("durationMinutes", 10); rows.add(row); }
        assertEquals(5, ChatPresentation.parse(value).blocks.get(0).workouts.size());
        JsonObject sixth = workout(value).deepCopy(); sixth.addProperty("exerciseMasterId", 200); rows.add(sixth); assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void totalExerciseTimeCannotExceedFourHours() {
        JsonObject value = presentation(); workout(value).addProperty("durationMinutes", 180);
        first(value).getAsJsonArray("workouts").get(1).getAsJsonObject().addProperty("durationMinutes", 60);
        assertTrue(ChatPresentation.parse(value).available());
        first(value).getAsJsonArray("workouts").get(1).getAsJsonObject().addProperty("durationMinutes", 61);
        assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void multiDaySnapshotCannotBecomeATodayPlan() {
        JsonObject value = presentation(); first(value).addProperty("endDate", "2026-10-11"); assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void duplicateAndNonObjectSelectionsRejectTheBlockRatherThanChangingThePlan() {
        JsonObject value = presentation(); first(value).getAsJsonArray("workouts").add(workout(value).deepCopy()); assertFalse(ChatPresentation.parse(value).available());
        value = presentation(); first(value).getAsJsonArray("workouts").add(new JsonArray()); assertFalse(ChatPresentation.parse(value).available());
    }
    @Test public void malformedSelectionDoesNotExposeAnActionForIt() {
        JsonObject value = presentation(); workout(value).addProperty("name", "  ");
        ChatPresentation parsed = ChatPresentation.parse(value);
        if (parsed.available()) { assertEquals(1, parsed.blocks.get(0).workouts.size()); assertEquals(92, parsed.blocks.get(0).workouts.get(0).exerciseMasterId); }
    }
    @Test public void immutableSnapshotIsUnaffectedByExternalJsonEdits() {
        JsonObject value = presentation(); ChatPresentation data = ChatPresentation.parse(value);
        workout(value).addProperty("durationMinutes", 120); workout(value).addProperty("name", "외부 변경");
        assertEquals(25, data.blocks.get(0).workouts.get(0).durationMinutes); assertEquals("가볍게 걷기", data.blocks.get(0).workouts.get(0).name);
        assertThrows(UnsupportedOperationException.class, () -> data.blocks.get(0).workouts.clear());
    }
    public static JsonObject presentation() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"WORKOUT_OPTIONS\",\"title\":\"오늘 추천 운동\",\"startDate\":\"2026-10-10\",\"endDate\":\"2026-10-10\",\"workouts\":[{\"exerciseMasterId\":91,\"name\":\"가볍게 걷기\",\"durationMinutes\":25,\"reason\":\"일상에서 움직이는 시간을 늘려요.\"},{\"exerciseMasterId\":92,\"name\":\"실내 자전거\",\"durationMinutes\":15,\"reason\":\"무리하지 않는 강도예요.\"}]}]}").getAsJsonObject();
    }
    private static JsonObject first(JsonObject value) { return value.getAsJsonArray("blocks").get(0).getAsJsonObject(); }
    private static JsonObject workout(JsonObject value) { return first(value).getAsJsonArray("workouts").get(0).getAsJsonObject(); }
}
