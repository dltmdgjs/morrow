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

    @Test public void evidenceCardsRetainServerValuesWithoutParsingTheOriginalEvidence() {
        JsonObject source = payload(); block(source).add("evidenceCards", evidenceCards());
        ChatPresentation.Block parsed = ChatPresentation.parse(source).blocks.get(0);
        assertEquals(3, parsed.evidenceCards.size());
        ChatPresentation.EvidenceCard weight = parsed.evidenceCards.get(0);
        assertEquals("WEIGHT", weight.category); assertEquals("체중 변화", weight.title);
        assertEquals("63.4 → 62.2 kg", weight.value);
        assertEquals("11/1~11/13 · 13일 측정", weight.details.get(0));
        assertEquals("1689.2 kcal", parsed.evidenceCards.get(1).value);
        assertEquals("식사 13일 기록 · 기록한 날 기준 평균", parsed.evidenceCards.get(1).details.get(0));
        assertEquals("390분", parsed.evidenceCards.get(2).value);
        assertEquals("운동 11일 기록", parsed.evidenceCards.get(2).details.get(0));
        assertEquals("기록 소모량 2019 kcal", parsed.evidenceCards.get(2).details.get(1));
        assertEquals("24일에는 식사 4건이 기록돼 있어요.", parsed.insight.evidence.get(0));
        assertThrows(UnsupportedOperationException.class, () -> parsed.evidenceCards.clear());
        assertThrows(UnsupportedOperationException.class, () -> weight.details.clear());
        block(source).getAsJsonArray("evidenceCards").get(0).getAsJsonObject().addProperty("value", "changed");
        assertEquals("63.4 → 62.2 kg", weight.value);
    }

    @Test public void absentOrEmptyCardsKeepTheOriginalInsightAvailable() {
        for (String value : new String[]{null, "[]", "null"}) {
            JsonObject source = payload();
            if (value != null) block(source).add("evidenceCards", JsonParser.parseString(value));
            ChatPresentation parsed = ChatPresentation.parse(source);
            assertTrue(parsed.hasRecordInsight()); assertTrue(parsed.blocks.get(0).evidenceCards.isEmpty());
            assertEquals(2, parsed.blocks.get(0).insight.evidence.size());
        }
    }

    @Test public void malformedOptionalCardsDoNotHideTheInsightOrLegacyEvidence() {
        for (String value : new String[]{"{}", "true", "[null]", "[1]", "[{}]"}) {
            JsonObject source = payload(); block(source).add("evidenceCards", JsonParser.parseString(value));
            assertCardsFallBack(source);
        }
        for (String field : new String[]{"category", "title", "value", "details"}) {
            JsonObject source = payload(); JsonArray cards = evidenceCards();
            cards.get(0).getAsJsonObject().remove(field); block(source).add("evidenceCards", cards);
            assertCardsFallBack(source);
        }
        for (String category : new String[]{"", "OTHER", "weight", "WEIGHT\n"}) {
            JsonObject source = payload(); JsonArray cards = evidenceCards();
            cards.get(0).getAsJsonObject().addProperty("category", category); block(source).add("evidenceCards", cards);
            assertCardsFallBack(source);
        }
        for (String field : new String[]{"title", "value"}) {
            for (String value : new String[]{"", "  ", "가".repeat(field.equals("title") ? 25 : 181), "앞\n뒤"}) {
                JsonObject source = payload(); JsonArray cards = evidenceCards();
                cards.get(0).getAsJsonObject().addProperty(field, value); block(source).add("evidenceCards", cards);
                assertCardsFallBack(source);
            }
        }
        for (String details : new String[]{"null", "{}", "[1]", "[\"\"]", "[\"a\",\"b\",\"c\",\"d\"]"}) {
            JsonObject source = payload(); JsonArray cards = evidenceCards();
            cards.get(0).getAsJsonObject().add("details", JsonParser.parseString(details)); block(source).add("evidenceCards", cards);
            assertCardsFallBack(source);
        }
        JsonObject source = payload(); JsonArray cards = evidenceCards();
        cards.get(0).getAsJsonObject().add("details", JsonParser.parseString("[\"" + "가".repeat(101) + "\"]"));
        block(source).add("evidenceCards", cards); assertCardsFallBack(source);
        source = payload(); cards = evidenceCards();
        cards.add(cards.get(0).deepCopy()); cards.add(cards.get(1).deepCopy());
        block(source).add("evidenceCards", cards); assertCardsFallBack(source);
    }

    @Test public void genericRecordCardsCanRetainLongEvidenceAndEmptyDetails() {
        JsonObject source = payload();
        block(source).add("evidenceCards", JsonParser.parseString("[{\"category\":\"RECORD\",\"title\":\"확인한 기록\","
                + "\"value\":\"24일에는 식사 4건이 기록돼 있어요.\",\"details\":[]}]").getAsJsonArray());
        ChatPresentation.Block parsed = ChatPresentation.parse(source).blocks.get(0);
        assertEquals(1, parsed.evidenceCards.size()); assertTrue(parsed.evidenceCards.get(0).details.isEmpty());
        assertEquals(parsed.insight.evidence.get(0), parsed.evidenceCards.get(0).value);
        JsonObject card = block(source).getAsJsonArray("evidenceCards").get(0).getAsJsonObject();
        card.addProperty("title", "가".repeat(24)); card.addProperty("value", "나".repeat(180));
        card.add("details", JsonParser.parseString("[\"" + "다".repeat(100) + "\",\"짧은 보조 설명\",\"마지막 보조 설명\"]"));
        ChatPresentation.EvidenceCard bounded = ChatPresentation.parse(source).blocks.get(0).evidenceCards.get(0);
        assertEquals(24, bounded.title.length()); assertEquals(180, bounded.value.length());
        assertEquals(3, bounded.details.size()); assertEquals(100, bounded.details.get(0).length());
    }

    private static void assertCardsFallBack(JsonObject source) {
        ChatPresentation parsed = ChatPresentation.parse(source);
        assertTrue(parsed.hasRecordInsight()); assertTrue(parsed.blocks.get(0).evidenceCards.isEmpty());
        assertEquals(2, parsed.blocks.get(0).insight.evidence.size());
    }
    private static JsonArray evidenceCards() {
        return JsonParser.parseString("[{\"category\":\"WEIGHT\",\"title\":\"체중 변화\",\"value\":\"63.4 → 62.2 kg\","
                + "\"details\":[\"11/1~11/13 · 13일 측정\",\"-1.2 kg · 현재 목표 60 kg\"]},"
                + "{\"category\":\"FOOD\",\"title\":\"기록일 평균 섭취\",\"value\":\"1689.2 kcal\","
                + "\"details\":[\"식사 13일 기록 · 기록한 날 기준 평균\",\"단백질 평균 76.5 g\",\"현재 하루 섭취 목표 1780 kcal\"]},"
                + "{\"category\":\"EXERCISE\",\"title\":\"운동 기록\",\"value\":\"390분\","
                + "\"details\":[\"운동 11일 기록\",\"기록 소모량 2019 kcal\"]}]").getAsJsonArray();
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
