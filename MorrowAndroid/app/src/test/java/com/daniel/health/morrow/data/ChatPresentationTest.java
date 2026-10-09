package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ChatPresentationTest {
    @Test public void optionalFutureAndMalformedVersionsRemainTextOnly() {
        assertFalse(ChatPresentation.parse(null).available());
        for (String raw : new String[]{"null", "2", "1.5", "true", "\"1\"", "{}", "1e99999999"}) {
            JsonObject reply = daily(); reply.add("version", JsonParser.parseString(raw));
            assertFalse(raw, ChatPresentation.parse(reply).available());
        }
    }
    @Test public void dailyPreservesExactPartialNumbersAndTargets() {
        JsonObject reply = daily();
        JsonObject nutrients = first(reply).getAsJsonObject("consumed");
        nutrients.addProperty("carbohydrate", 0); nutrients.add("protein", JsonParser.parseString("null"));
        ChatPresentation.Block block = ChatPresentation.parse(reply).blocks.get(0);
        assertEquals(ChatPresentation.Type.NUTRIENT_PROGRESS, block.type);
        assertEquals(LocalDate.of(2026, 10, 9), block.startDate);
        assertEquals(block.startDate, block.endDate);
        assertEquals(new BigDecimal("1200.5"), block.consumed.calories);
        assertEquals(BigDecimal.ZERO, block.consumed.carbohydrate);
        assertNull(block.consumed.protein);
        assertEquals(new BigDecimal("2000"), block.targets.calories);
        assertEquals(new BigDecimal("250"), block.targets.carbohydrate);
    }
    @Test public void noTargetsDoesNotBecomeAnArtificialGoal() {
        JsonObject reply = daily(); first(reply).remove("targets");
        assertTrue(ChatPresentation.parse(reply).available());
        assertNull(ChatPresentation.parse(reply).blocks.get(0).targets.calories);
    }
    @Test public void invalidNumbersRemainUnknownIncludingHostileExponentsAndStrings() {
        for (String raw : new String[]{"-1", "1e99999999", "1e-999999", "10000001", "true", "{}", "\"100\"", "\"NaN\""}) {
            JsonObject reply = daily(); first(reply).getAsJsonObject("consumed").add("protein", JsonParser.parseString(raw));
            assertNull(raw, ChatPresentation.parse(reply).blocks.get(0).consumed.protein);
        }
    }
    @Test public void allUnknownDailyDoesNotCreateEmptyNumericCard() {
        JsonObject reply = daily(); first(reply).add("consumed", new JsonObject());
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void dailyCannotSpanMultipleDaysOrAcceptInvalidDates() {
        for (String end : new String[]{"2026-10-10", "2026-10-32", "2026-10-09T00:00:00", "2201-01-01", "2026-10-08"}) {
            JsonObject reply = daily(); first(reply).addProperty("endDate", end);
            assertFalse(end, ChatPresentation.parse(reply).available());
        }
    }
    @Test public void unknownTypeIsIgnoredWithoutHidingOtherValidBlocks() {
        JsonObject reply = daily(); JsonObject unknown = first(reply).deepCopy(); unknown.addProperty("type", "FUTURE_CHART");
        reply.getAsJsonArray("blocks").add(unknown);
        assertEquals(1, ChatPresentation.parse(reply).blocks.size());
    }
    @Test public void excessiveBlocksAndWrongArrayTypesAreRejected() {
        JsonObject reply = daily(); JsonObject block = first(reply).deepCopy();
        for (int i = 0; i < 3; i++) reply.getAsJsonArray("blocks").add(block.deepCopy());
        assertFalse(ChatPresentation.parse(reply).available());
        for (String raw : new String[]{"null", "{}", "true", "\"[]\""}) {
            JsonObject malformed = daily(); malformed.add("blocks", JsonParser.parseString(raw));
            assertFalse(ChatPresentation.parse(malformed).available());
        }
    }
    @Test public void trendsAlignByDateAndFillOnlyAxisNotMeasurements() {
        JsonObject reply = trend();
        ChatPresentation.Block block = ChatPresentation.parse(reply).blocks.get(0);
        assertEquals(3, block.points.size());
        assertEquals(LocalDate.of(2026, 10, 7), block.points.get(0).date);
        assertEquals(new BigDecimal("1700"), block.points.get(0).consumedCalories);
        assertNull(block.points.get(1).consumedCalories);
        assertFalse(block.points.get(1).foodRecorded);
        assertEquals(BigDecimal.ZERO, block.points.get(2).consumedCalories);
        assertTrue(block.points.get(2).foodRecorded);
        assertNull(block.points.get(2).burnedCalories);
    }
    @Test public void missingRecordFlagsOverrideEvenNumericZeros() {
        JsonObject reply = trend(); JsonObject point = first(reply).getAsJsonArray("points").get(0).getAsJsonObject();
        point.addProperty("foodRecorded", false); point.addProperty("consumedCalories", 0);
        ChatPresentation.Point parsed = ChatPresentation.parse(reply).blocks.get(0).points.get(2);
        assertNull(parsed.consumedCalories); assertNull(parsed.carbohydrate);
        point.addProperty("foodRecorded", "true");
        assertFalse(ChatPresentation.parse(reply).blocks.get(0).points.get(2).foodRecorded);
    }
    @Test public void duplicateOutOfRangeAndUndatedPointsRejectTheWholeGraph() {
        JsonObject reply = trend(); JsonArray points = first(reply).getAsJsonArray("points"); points.add(points.get(0).deepCopy());
        assertFalse(ChatPresentation.parse(reply).available());
        for (String day : new String[]{"2026-10-06", "2026-10-10", "not-a-date"}) {
            reply = trend(); first(reply).getAsJsonArray("points").get(0).getAsJsonObject().addProperty("date", day);
            assertFalse(ChatPresentation.parse(reply).available());
        }
    }
    @Test public void thirtyOneDaysIsBoundedAndLargerRangesAreRejected() {
        JsonObject reply = trend(); first(reply).addProperty("startDate", "2026-09-09");
        assertEquals(31, ChatPresentation.parse(reply).blocks.get(0).points.size());
        first(reply).addProperty("startDate", "2026-09-08"); assertFalse(ChatPresentation.parse(reply).available());
        reply = trend(); for (int i = 0; i < 30; i++) first(reply).getAsJsonArray("points").add(new JsonObject());
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void mealsExposeOnlyValidatedCatalogReferenceAndProvidedPortion() {
        ChatPresentation.Block block = ChatPresentation.parse(meals()).blocks.get(0);
        ChatPresentation.Meal meal = block.meals.get(0);
        assertEquals(42, meal.foodMasterId); assertEquals("검증된 식사", meal.name);
        assertEquals(new BigDecimal("180.5"), meal.amount); assertEquals("g", meal.unit);
        assertEquals(block.startDate, meal.date); assertEquals(new BigDecimal("430"), meal.nutrition.calories);
        assertNull(meal.nutrition.fat); assertEquals("공식 메뉴 자료", meal.sourceLabel);
    }
    @Test public void invalidIdsAmountsAndUnsupportedUnitsCannotOpenARecordAction() {
        for (String id : new String[]{"0", "-1", "1.5", "9223372036854775808", "1e99999999", "\"42\""}) {
            JsonObject reply = meals(); meal(reply).add("foodMasterId", JsonParser.parseString(id));
            assertFalse(id, ChatPresentation.parse(reply).available());
        }
        for (String amount : new String[]{"0", "-1", "1e99999999", "2001", "180.005", "\"180\""}) {
            JsonObject reply = meals(); meal(reply).add("amount", JsonParser.parseString(amount));
            assertFalse(amount, ChatPresentation.parse(reply).available());
        }
        for (String unit : new String[]{"kg", "컵", "ML", "", "g/ml"}) {
            JsonObject reply = meals(); meal(reply).addProperty("unit", unit);
            assertFalse(unit, ChatPresentation.parse(reply).available());
        }
    }
    @Test public void duplicateMealsAreNotRepeatedAndFourthMealRejectsPayload() {
        JsonObject reply = meals(); JsonArray rows = first(reply).getAsJsonArray("meals"); rows.add(rows.get(0).deepCopy());
        assertEquals(1, ChatPresentation.parse(reply).blocks.get(0).meals.size());
        rows.add(rows.get(0).deepCopy()); rows.add(rows.get(0).deepCopy());
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void snapshotsAreImmutableAndIndependentFromMutableJson() {
        JsonObject reply = meals(); ChatPresentation data = ChatPresentation.parse(reply);
        meal(reply).addProperty("amount", 900); meal(reply).addProperty("name", "changed");
        assertEquals(new BigDecimal("180.5"), data.blocks.get(0).meals.get(0).amount);
        assertEquals("검증된 식사", data.blocks.get(0).meals.get(0).name);
        assertThrows(UnsupportedOperationException.class, () -> data.blocks.clear());
        assertThrows(UnsupportedOperationException.class, () -> data.blocks.get(0).meals.clear());
        assertThrows(UnsupportedOperationException.class, () -> ChatPresentation.parse(trend()).blocks.get(0).points.clear());
    }
    @Test public void invalidTitleAndReasonTextAreBoundedWithoutInventingContent() {
        JsonObject reply = meals(); first(reply).addProperty("title", "a".repeat(101)); meal(reply).addProperty("reason", "a".repeat(401));
        ChatPresentation.Block parsed = ChatPresentation.parse(reply).blocks.get(0);
        assertEquals("", parsed.title); assertEquals("", parsed.meals.get(0).reason);
    }
    @Test public void nullOrWrongOptionalStructuresNeverThrow() {
        for (String raw : new String[]{"null", "true", "{}", "[]", "1"}) {
            JsonObject reply = daily(); first(reply).add("targets", JsonParser.parseString(raw));
            assertTrue(ChatPresentation.parse(reply).available());
            reply = meals(); first(reply).add("meals", JsonParser.parseString(raw));
            assertFalse(ChatPresentation.parse(reply).available());
        }
    }
    private static JsonObject daily() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"NUTRIENT_PROGRESS\",\"title\":\"섭취 기록\",\"startDate\":\"2026-10-09\",\"endDate\":\"2026-10-09\",\"consumed\":{\"calories\":1200.5,\"carbohydrate\":120,\"protein\":60,\"fat\":35},\"targets\":{\"calories\":2000,\"carbohydrate\":250,\"protein\":100,\"fat\":66.7}}]}").getAsJsonObject();
    }
    private static JsonObject trend() {
        JsonObject reply = daily(); JsonObject block = first(reply); block.addProperty("type", "ENERGY_TREND"); block.addProperty("startDate", "2026-10-07");
        block.add("points", JsonParser.parseString("[{\"date\":\"2026-10-09\",\"consumedCalories\":0,\"burnedCalories\":0,\"carbohydrate\":0,\"foodRecorded\":true,\"exerciseRecorded\":false},{\"date\":\"2026-10-07\",\"consumedCalories\":1700,\"burnedCalories\":200,\"carbohydrate\":210,\"foodRecorded\":true,\"exerciseRecorded\":true}]"));
        return reply;
    }
    private static JsonObject meals() {
        JsonObject reply = daily(); first(reply).addProperty("type", "MEAL_OPTIONS");
        first(reply).add("meals", JsonParser.parseString("[{\"foodMasterId\":42,\"name\":\"검증된 식사\",\"amount\":180.5,\"unit\":\"g\",\"nutrition\":{\"calories\":430,\"protein\":28,\"fat\":null},\"reason\":\"기록과 비교한 식사\",\"sourceLabel\":\"공식 메뉴 자료\"}]")); return reply;
    }
    private static JsonObject first(JsonObject reply) { return reply.getAsJsonArray("blocks").get(0).getAsJsonObject(); }
    private static JsonObject meal(JsonObject reply) { return first(reply).getAsJsonArray("meals").get(0).getAsJsonObject(); }
}
