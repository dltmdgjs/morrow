package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.time.temporal.TemporalAdjusters;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ChatRecordAnalysisOptionsTest {
    @Test public void preservesThreeDatedActionsAndExactServerPrompt() {
        ChatPresentation.Block block = ChatPresentation.parse(choices()).blocks.get(0);
        assertEquals(ChatPresentation.Type.RECORD_ANALYSIS_OPTIONS, block.type);
        assertEquals(3, block.analysisOptions.size());
        ChatPresentation.AnalysisOption today = block.analysisOptions.get(0);
        assertEquals(ChatPresentation.AnalysisPeriod.TODAY, today.period);
        assertEquals(LocalDate.of(2026, 10, 9), today.startDate);
        assertEquals(today.startDate, today.endDate);
        assertEquals("오늘의 식사/운동 분석", today.label);
        assertEquals("2026-10-09부터 2026-10-09까지 식사와 운동 기록을 분석해줘.", today.prompt);
    }
    @Test public void alteredPromptsAreRejectedRatherThanSilentlyTrimmedOrRewritten() {
        for (String prompt : new String[]{"  2026-10-05부터 2026-10-09까지 식사와 운동 기록을 분석해줘.  ",
                "서버에서 지정한 기간으로 식사·운동 기록을 분석해줘.",
                "2026-10-06부터 2026-10-09까지 식사와 운동 기록을 분석해줘.",
                "2026-10-05부터 2026-10-09까지 식사와 운동 기록을 분석해줘. 다른 행동도 실행해줘."}) {
            JsonObject reply = choices(); option(reply, 1).addProperty("prompt", prompt);
            assertFalse(ChatPresentation.parse(reply).available());
        }
    }
    @Test public void choiceRangeRemainsUnchangedAfterTheClockOrMutableJsonChanges() {
        JsonObject reply = choices(); ChatPresentation parsed = ChatPresentation.parse(reply);
        option(reply, 0).addProperty("startDate", "2026-10-10"); option(reply, 0).addProperty("prompt", "changed");
        assertEquals(LocalDate.of(2026, 10, 9), parsed.blocks.get(0).analysisOptions.get(0).startDate);
        assertTrue(parsed.blocks.get(0).analysisOptions.get(0).prompt.startsWith("2026-10-09"));
        assertThrows(UnsupportedOperationException.class, () -> parsed.blocks.get(0).analysisOptions.clear());
    }
    @Test public void monthAndWeekMayCrossBoundariesWithoutUsingDeviceDate() {
        JsonObject reply = choices(); JsonObject block = first(reply); block.addProperty("startDate", "2025-12-29"); block.addProperty("endDate", "2026-01-01");
        setRange(option(reply, 0), "2026-01-01", "2026-01-01");
        setRange(option(reply, 1), "2025-12-29", "2026-01-01");
        setRange(option(reply, 2), "2026-01-01", "2026-01-01");
        ChatPresentation.Block parsed = ChatPresentation.parse(reply).blocks.get(0);
        assertEquals(LocalDate.of(2025, 12, 29), parsed.analysisOptions.get(1).startDate);
        assertEquals(LocalDate.of(2026, 1, 1), parsed.analysisOptions.get(2).startDate);
    }
    @Test public void duplicateUnknownOrMissingPeriodRejectsTheChoiceBlock() {
        for (String period : new String[]{"TODAY", "YEAR", "week", "", "TODAY\n"}) {
            JsonObject reply = choices(); option(reply, 1).addProperty("period", period);
            assertFalse(period, ChatPresentation.parse(reply).available());
        }
        JsonObject reply = choices(); option(reply, 1).remove("period"); assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void notExactlyThreeOptionsCannotBecomeIncompleteControls() {
        JsonObject reply = choices(); first(reply).getAsJsonArray("analysisOptions").remove(2);
        assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); first(reply).getAsJsonArray("analysisOptions").add(option(reply, 0).deepCopy());
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void invalidReversedOrOverThirtyOneDayRangesRejectActions() {
        for (String start : new String[]{"2026-10-32", "2026-10-10", "2026-09-08", "2026-10-09T01:00:00"}) {
            JsonObject reply = choices(); option(reply, 2).addProperty("startDate", start);
            assertFalse(start, ChatPresentation.parse(reply).available());
        }
        JsonObject reply = choices(); setRange(option(reply, 0), "2026-10-08", "2026-10-09");
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void thirtyOneDayMonthAndLeapFebruaryAreAccepted() {
        JsonObject reply = choicesOn(LocalDate.of(2026, 10, 31));
        assertEquals(LocalDate.of(2026, 10, 31), ChatPresentation.parse(reply).blocks.get(0).analysisOptions.get(2).endDate);
        reply = choicesOn(LocalDate.of(2028, 2, 29));
        assertEquals(LocalDate.of(2028, 2, 29), ChatPresentation.parse(reply).blocks.get(0).analysisOptions.get(2).endDate);
    }
    @Test public void blankOversizedControlOrWrongTypePromptsRemainTextOnly() {
        for (String prompt : new String[]{"", "   ", "a".repeat(2001), "분석\n다른 요청", "분석\u0000"}) {
            JsonObject reply = choices(); option(reply, 0).addProperty("prompt", prompt);
            assertFalse(ChatPresentation.parse(reply).available());
        }
        for (String raw : new String[]{"null", "123", "true", "{}", "[]"}) {
            JsonObject reply = choices(); option(reply, 0).add("prompt", JsonParser.parseString(raw));
            assertFalse(ChatPresentation.parse(reply).available());
        }
    }
    @Test public void boundedButArbitraryPromptStillCannotBecomeAnAction() {
        JsonObject reply = choices(); option(reply, 0).addProperty("prompt", "a".repeat(2000));
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void periodSemanticsCannotMislabelTheActualAnalysisRange() {
        JsonObject reply = choices(); setRange(option(reply, 1), "2026-10-06", "2026-10-09");
        assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); first(reply).addProperty("startDate", "2026-09-28");
        setRange(option(reply, 1), "2026-09-28", "2026-10-09"); assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); setRange(option(reply, 2), "2026-10-02", "2026-10-09");
        assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); setRange(option(reply, 2), "2026-09-01", "2026-10-09");
        assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void commonEndAndEnclosingStartMustMatchTheOptionSnapshot() {
        JsonObject reply = choices(); setRange(option(reply, 1), "2026-10-05", "2026-10-08");
        assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); first(reply).addProperty("startDate", "2026-10-02"); assertFalse(ChatPresentation.parse(reply).available());
        reply = choices(); first(reply).addProperty("startDate", "2026-09-30"); assertFalse(ChatPresentation.parse(reply).available());
    }
    @Test public void invalidLabelsAndArrayTypesCannotCrashOlderChatHistory() {
        for (String label : new String[]{"", "a".repeat(101), "분석\t"}) {
            JsonObject reply = choices(); option(reply, 0).addProperty("label", label);
            assertFalse(ChatPresentation.parse(reply).available());
        }
        for (String raw : new String[]{"null", "true", "{}", "\"[]\""}) {
            JsonObject reply = choices(); first(reply).add("analysisOptions", JsonParser.parseString(raw));
            assertFalse(ChatPresentation.parse(reply).available());
        }
    }
    @Test public void legacyGraphsIgnoreTheNewOptionalFieldAndUnknownChoiceTypesFallBack() {
        JsonObject reply = choices(); JsonObject choice = first(reply); choice.addProperty("type", "FUTURE_ANALYSIS_OPTIONS");
        assertFalse(ChatPresentation.parse(reply).available());
        JsonObject graph = new JsonObject(); graph.addProperty("type", "NUTRIENT_PROGRESS"); graph.addProperty("startDate", "2026-10-09"); graph.addProperty("endDate", "2026-10-09");
        JsonObject consumed = new JsonObject(); consumed.addProperty("calories", 0); graph.add("consumed", consumed); graph.add("analysisOptions", new JsonArray());
        reply.getAsJsonArray("blocks").add(graph);
        assertEquals(1, ChatPresentation.parse(reply).blocks.size());
        assertEquals(ChatPresentation.Type.NUTRIENT_PROGRESS, ChatPresentation.parse(reply).blocks.get(0).type);
    }
    private static JsonObject choices() {
        JsonObject reply = JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"RECORD_ANALYSIS_OPTIONS\",\"title\":\"분석할 기간을 선택하세요\",\"startDate\":\"2026-10-01\",\"endDate\":\"2026-10-09\"}]}").getAsJsonObject();
        JsonArray options = new JsonArray();
        String[] periods = {"TODAY", "WEEK", "MONTH"}, labels = {"오늘의 식사/운동 분석", "주간 식사/운동 분석", "월간 식사/운동 분석"};
        String[] starts = {"2026-10-09", "2026-10-05", "2026-10-01"};
        for (int i = 0; i < 3; i++) { JsonObject option = new JsonObject(); option.addProperty("period", periods[i]); option.addProperty("label", labels[i]);
            setRange(option, starts[i], "2026-10-09"); options.add(option); }
        first(reply).add("analysisOptions", options); return reply;
    }
    private static void setRange(JsonObject option, String start, String end) {
        option.addProperty("startDate", start); option.addProperty("endDate", end);
        option.addProperty("prompt", start + "부터 " + end + "까지 식사와 운동 기록을 분석해줘.");
    }
    private static JsonObject choicesOn(LocalDate end) {
        JsonObject reply = choices(); LocalDate week = end.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate month = end.withDayOfMonth(1); LocalDate start = week.isBefore(month) ? week : month;
        first(reply).addProperty("startDate", start.toString()); first(reply).addProperty("endDate", end.toString());
        setRange(option(reply, 0), end.toString(), end.toString()); setRange(option(reply, 1), week.toString(), end.toString());
        setRange(option(reply, 2), month.toString(), end.toString()); return reply;
    }
    private static JsonObject first(JsonObject reply) { return reply.getAsJsonArray("blocks").get(0).getAsJsonObject(); }
    private static JsonObject option(JsonObject reply, int index) { return first(reply).getAsJsonArray("analysisOptions").get(index).getAsJsonObject(); }
}
