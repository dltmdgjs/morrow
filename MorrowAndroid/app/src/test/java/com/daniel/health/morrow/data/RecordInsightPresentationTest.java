package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

public final class RecordInsightPresentationTest {
    @Test public void insightIsBoundedImmutableAndRetainsTheExactRecordScope() {
        JsonObject source = payload(); ChatPresentation parsed = ChatPresentation.parse(source);
        assertTrue(parsed.hasRecordInsight()); assertEquals(2, parsed.blocks.size());
        ChatPresentation.RecordInsight insight = parsed.blocks.get(0).insight;
        assertEquals(7, insight.totalDays); assertEquals(2, insight.foodRecordedDays); assertEquals(1, insight.exerciseRecordedDays);
        assertEquals(2, insight.evidence.size()); assertEquals(2, insight.detailNotes.size());
        source.getAsJsonArray("blocks").get(0).getAsJsonObject().getAsJsonObject("insight").addProperty("headline", "changed");
        assertEquals("기록이 있는 날부터 식사와 운동을 함께 살펴봤어요.", insight.headline);
        assertThrows(UnsupportedOperationException.class, () -> insight.evidence.clear());
        assertThrows(UnsupportedOperationException.class, () -> insight.detailNotes.clear());
    }
    @Test public void badCoverageCannotHideTheOriginalAnswer() {
        for (String value : new String[]{"-1", "8", "1.5", "\"2\"", "null", "1e99999999"}) {
            JsonObject source = payload(); insight(source).add("foodRecordedDays", JsonParser.parseString(value));
            assertFalse(value, ChatPresentation.parse(source).hasRecordInsight());
        }
        for (int days : new int[]{0, 6, 8, 32}) {
            JsonObject source = payload(); insight(source).addProperty("totalDays", days);
            assertFalse(ChatPresentation.parse(source).hasRecordInsight());
        }
    }
    @Test public void blankLongAndControlTextCannotBecomeAnInsight() {
        for (String key : new String[]{"headline", "meaning", "nextStep"}) {
            for (String value : new String[]{"", "  ", "a".repeat(181), "앞\n뒤", "앞\u0000뒤"}) {
                JsonObject source = payload(); insight(source).addProperty(key, value);
                assertFalse(key + ":" + value, ChatPresentation.parse(source).hasRecordInsight());
            }
            JsonObject source = payload(); insight(source).remove(key);
            assertFalse(ChatPresentation.parse(source).hasRecordInsight());
        }
    }
    @Test public void excessiveDuplicateOrNonStringFactsAreRejectedRatherThanTruncated() {
        for (String raw : new String[]{"[]", "[\"근거\",\"근거\"]", "[\"a\",\"b\",\"c\"]", "[null]", "[1]", "[\"\"]"}) {
            JsonObject source = payload(); insight(source).add("evidence", JsonParser.parseString(raw));
            assertFalse(raw, ChatPresentation.parse(source).hasRecordInsight());
        }
        JsonObject source = payload(); insight(source).add("detailNotes", JsonParser.parseString("[\"a\",\"b\",\"c\",\"d\",\"e\"]"));
        assertFalse(ChatPresentation.parse(source).hasRecordInsight());
        source = payload(); insight(source).addProperty("futureVersion", 2);
        assertFalse(ChatPresentation.parse(source).hasRecordInsight());
    }
    @Test public void insightCannotCarryNumericOrInteractiveDataAndDuplicateInsightsRejectTheSnapshot() {
        for (String key : new String[]{"consumed", "targets", "points", "meals", "analysisOptions", "workouts"}) {
            JsonObject source = payload(); block(source).add(key, JsonParser.parseString(key.equals("consumed") || key.equals("targets") ? "{}" : "[{}]"));
            assertFalse(key, ChatPresentation.parse(source).hasRecordInsight());
        }
        JsonObject source = payload(); source.getAsJsonArray("blocks").add(block(source).deepCopy());
        assertFalse(ChatPresentation.parse(source).available());
    }
    @Test public void malformedInsightPreservesLegacyGraphWithoutHidingTextAndMissingDoesNotBecomeZero() {
        JsonObject source = payload(); insight(source).addProperty("meaning", true);
        ChatPresentation parsed = ChatPresentation.parse(source);
        assertTrue(parsed.available()); assertFalse(parsed.hasRecordInsight());
        assertEquals(ChatPresentation.Type.ENERGY_TREND, parsed.blocks.get(0).type);
        assertNull(parsed.blocks.get(0).points.get(6).consumedCalories);
        assertNull(parsed.blocks.get(0).points.get(6).burnedCalories);
        assertFalse(parsed.blocks.get(0).points.get(6).foodRecorded);
    }
    @Test public void legacyAndFuturePayloadsNeverAcquireAnInsight() {
        JsonObject source = payload(); source.getAsJsonArray("blocks").remove(0);
        assertTrue(ChatPresentation.parse(source).available()); assertFalse(ChatPresentation.parse(source).hasRecordInsight());
        source = payload(); source.addProperty("version", 2);
        assertFalse(ChatPresentation.parse(source).available()); assertFalse(ChatPresentation.parse(source).hasRecordInsight());
    }

    private static JsonObject block(JsonObject value) { return value.getAsJsonArray("blocks").get(0).getAsJsonObject(); }
    private static JsonObject insight(JsonObject value) { return block(value).getAsJsonObject("insight"); }
    private static JsonObject payload() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":["
                + "{\"type\":\"RECORD_INSIGHT\",\"title\":\"이번 주 기록\",\"startDate\":\"2026-10-19\",\"endDate\":\"2026-10-25\","
                + "\"insight\":{\"headline\":\"기록이 있는 날부터 식사와 운동을 함께 살펴봤어요.\","
                + "\"meaning\":\"식사 기록이 이틀뿐이라 주간 섭취 부족을 단정하지 않았어요.\","
                + "\"evidence\":[\"24일에는 식사 4건이 기록돼 있어요.\",\"24일에는 운동 65분이 기록돼 있어요.\"],"
                + "\"nextStep\":\"다음 식사는 평소 먹었던 메뉴와 목표를 함께 비교해 골라보세요.\","
                + "\"totalDays\":7,\"foodRecordedDays\":2,\"exerciseRecordedDays\":1,"
                + "\"detailNotes\":[\"기록된 식사만 합산했어요.\",\"미기록일은 실제 섭취나 운동 여부를 뜻하지 않아요.\"]}},"
                + "{\"type\":\"ENERGY_TREND\",\"title\":\"기록 비교\",\"startDate\":\"2026-10-19\",\"endDate\":\"2026-10-25\","
                + "\"points\":[{\"date\":\"2026-10-23\",\"foodRecorded\":true,\"exerciseRecorded\":false,\"consumedCalories\":446},"
                + "{\"date\":\"2026-10-24\",\"foodRecorded\":true,\"exerciseRecorded\":true,\"consumedCalories\":1085,\"burnedCalories\":443},"
                + "{\"date\":\"2026-10-25\",\"foodRecorded\":false,\"exerciseRecorded\":false,\"consumedCalories\":0,\"burnedCalories\":0}]}]}").getAsJsonObject();
    }
}
