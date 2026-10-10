package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

public final class StatisticsChartDataTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 2);
    private static final LocalDate END = START.plusDays(6);

    @Test public void weekIsInclusiveAndPreservesEachRealMeasurementAndDate() {
        JsonObject reply = response(START, END);
        add(reply, "weights", START.plusDays(1), "weight", "70.25");
        add(reply, "weights", END, "weight", "69.50");
        fill(reply, "dailyCaloriesIntake", START, 7, 1800);
        fill(reply, "dailyCaloriesBurned", START, 7, 200);
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(7, data.dayCount());
        assertEquals(START, data.start); assertEquals(END, data.end);
        assertEquals(START, data.dateAt(0)); assertEquals(END, data.dateAt(6));
        assertEquals(2, data.weightCount());
        assertTrue(Double.isNaN(data.weights()[0]));
        assertEquals(70.25, data.weights()[1], 0);
        assertTrue(Double.isNaN(data.weights()[2]));
        assertTrue(Double.isNaN(data.weights()[5]));
        assertEquals(69.5, data.weights()[6], 0);
        assertEquals(START.plusDays(1), data.firstWeightDate()); assertEquals(END, data.lastWeightDate());
        assertEquals(70.25, data.firstWeight(), 0); assertEquals(69.5, data.lastWeight(), 0);
        assertEquals(-0.75, data.weightChange(), 0);
        assertEquals(7, data.intakeCount()); assertEquals(7, data.burnedCount());
        assertEquals(Long.valueOf(12600), data.intakeTotal()); assertEquals(Long.valueOf(1400), data.burnedTotal());
    }

    @Test public void thirtyDaysAlignAcrossYearBoundaryWithoutInventingWeights() {
        LocalDate start = LocalDate.of(2026, 12, 16), end = LocalDate.of(2027, 1, 14);
        JsonObject reply = response(start, end);
        add(reply, "weights", LocalDate.of(2026, 12, 31), "weight", "70");
        add(reply, "weights", LocalDate.of(2027, 1, 1), "weight", "69.8");
        fill(reply, "dailyCaloriesIntake", start, 30, 1000);
        fill(reply, "dailyCaloriesBurned", start, 30, 50);
        StatisticsChartData data = StatisticsChartData.parse(start, end, reply);
        assertEquals(30, data.dayCount()); assertEquals(end, data.dateAt(29));
        assertEquals(70, data.weights()[15], 0); assertEquals(69.8, data.weights()[16], 0);
        assertTrue(Double.isNaN(data.weights()[14])); assertTrue(Double.isNaN(data.weights()[17]));
        assertEquals(Long.valueOf(30000), data.intakeTotal()); assertEquals(Long.valueOf(1500), data.burnedTotal());
    }

    @Test public void sevenDaysAlignAcrossLeapDay() {
        LocalDate start = LocalDate.of(2028, 2, 26), end = LocalDate.of(2028, 3, 3);
        JsonObject reply = response(start, end);
        add(reply, "weights", LocalDate.of(2028, 2, 29), "weight", "70");
        StatisticsChartData data = StatisticsChartData.parse(start, end, reply);
        assertEquals(LocalDate.of(2028, 2, 29), data.dateAt(3));
        assertEquals(70, data.weights()[3], 0);
    }

    @Test public void unorderedSeriesUseDatesRatherThanResponseOrder() {
        JsonObject reply = response(START, END);
        add(reply, "weights", END, "weight", "69.5");
        add(reply, "weights", START, "weight", "71");
        add(reply, "weights", START.plusDays(3), "weight", "70");
        add(reply, "dailyCaloriesIntake", END, "value", "1500");
        add(reply, "dailyCaloriesIntake", START, "value", "1800");
        add(reply, "dailyCaloriesBurned", START.plusDays(3), "value", "300");
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(71, data.firstWeight(), 0); assertEquals(69.5, data.lastWeight(), 0);
        assertEquals(-1.5, data.weightChange(), 0);
        assertEquals(START, data.firstWeightDate()); assertEquals(END, data.lastWeightDate());
        assertEquals(1800, data.intake()[0], 0); assertEquals(1500, data.intake()[6], 0);
        assertEquals(300, data.burned()[3], 0);
        assertTrue(Double.isNaN(data.intake()[1])); assertTrue(Double.isNaN(data.burned()[0]));
    }

    @Test public void missingCaloriesStayUnknownAndDoNotProduceGuessedTotals() {
        JsonObject reply = response(START, END);
        add(reply, "dailyCaloriesIntake", START, "value", "0");
        add(reply, "dailyCaloriesIntake", END, "value", "1800");
        fill(reply, "dailyCaloriesBurned", START, 7, 0);
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(0, data.intake()[0], 0); assertEquals(1800, data.intake()[6], 0);
        assertTrue(Double.isNaN(data.intake()[1])); assertNull(data.intakeTotal());
        assertEquals(2, data.intakeCount()); assertEquals(7, data.burnedCount());
        assertEquals(Long.valueOf(0), data.burnedTotal());
    }

    @Test public void completeEmptyServerStatisticsHasRealZeroCaloriesButNoWeight() {
        JsonObject reply = response(START, END);
        fill(reply, "dailyCaloriesIntake", START, 7, 0);
        fill(reply, "dailyCaloriesBurned", START, 7, 0);
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(0, data.weightCount());
        assertTrue(Double.isNaN(data.firstWeight())); assertTrue(Double.isNaN(data.lastWeight()));
        assertTrue(Double.isNaN(data.weightChange()));
        assertNull(data.firstWeightDate()); assertNull(data.lastWeightDate());
        for (double value : data.weights()) assertTrue(Double.isNaN(value));
        for (double value : data.intake()) assertEquals(0, value, 0);
        for (double value : data.burned()) assertEquals(0, value, 0);
        assertEquals(Long.valueOf(0), data.intakeTotal()); assertEquals(Long.valueOf(0), data.burnedTotal());
    }

    @Test public void emptySeriesAreSparseUnknownValuesNotCompleteDailyZeroSeries() {
        StatisticsChartData data = StatisticsChartData.parse(START, END, response(START, END));
        assertEquals(0, data.intakeCount()); assertEquals(0, data.burnedCount());
        assertNull(data.intakeTotal()); assertNull(data.burnedTotal());
        for (double value : data.intake()) assertTrue(Double.isNaN(value));
        for (double value : data.burned()) assertTrue(Double.isNaN(value));
    }

    @Test public void oneWeightHasALatestMeasurementButNoClaimedChange() {
        JsonObject reply = response(START, END);
        add(reply, "weights", START.plusDays(3), "weight", "70.5");
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(1, data.weightCount());
        assertEquals(70.5, data.firstWeight(), 0); assertEquals(70.5, data.lastWeight(), 0);
        assertTrue(Double.isNaN(data.weightChange()));
        assertEquals(START.plusDays(3), data.lastWeightDate());
    }

    @Test public void totalsUseLongAndOriginalIntegersWithoutFloatRoundingOrIntOverflow() {
        JsonObject reply = response(START, END);
        fill(reply, "dailyCaloriesIntake", START, 7, Integer.MAX_VALUE);
        fill(reply, "dailyCaloriesBurned", START, 7, Integer.MAX_VALUE - 1);
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals((double) Integer.MAX_VALUE, data.intake()[0], 0);
        assertEquals(Long.valueOf(7L * Integer.MAX_VALUE), data.intakeTotal());
        assertEquals(Long.valueOf(7L * (Integer.MAX_VALUE - 1)), data.burnedTotal());
    }

    @Test public void equivalentNumericFormsPreserveKnownIntegerValuesAndDecimals() {
        JsonObject reply = response(START, END);
        add(reply, "weights", START, "weight", "7000e-2");
        add(reply, "weights", END, "weight", "69.8000");
        add(reply, "dailyCaloriesIntake", START, "value", "2e3");
        add(reply, "dailyCaloriesBurned", START, "value", "200.00");
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(70, data.firstWeight(), 0); assertEquals(69.8, data.lastWeight(), 0);
        assertEquals(2000, data.intake()[0], 0); assertEquals(200, data.burned()[0], 0);
    }

    @Test public void responseAndReturnedArraysCannotMutateDataOrMetrics() {
        JsonObject reply = response(START, END);
        add(reply, "weights", START, "weight", "70.5");
        fill(reply, "dailyCaloriesIntake", START, 7, 1800);
        fill(reply, "dailyCaloriesBurned", START, 7, 300);
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        data.weights()[0] = 90; data.intake()[0] = 1; data.burned()[0] = 2;
        reply.getAsJsonArray("weights").get(0).getAsJsonObject().addProperty("weight", 95);
        reply.getAsJsonArray("dailyCaloriesIntake").get(0).getAsJsonObject().addProperty("value", 999);
        reply.getAsJsonArray("dailyCaloriesBurned").get(0).getAsJsonObject().addProperty("value", 999);
        assertEquals(70.5, data.weights()[0], 0); assertEquals(70.5, data.lastWeight(), 0);
        assertEquals(1800, data.intake()[0], 0); assertEquals(300, data.burned()[0], 0);
        assertEquals(Long.valueOf(12600), data.intakeTotal()); assertEquals(Long.valueOf(2100), data.burnedTotal());
    }

    @Test public void absentNullOrWrongSeriesRejectTheReplyInsteadOfReportingNoRecords() {
        for (String key : new String[]{"weights", "dailyCaloriesIntake", "dailyCaloriesBurned"}) {
            JsonObject absent = response(START, END); absent.remove(key);
            rejects(absent);
            for (String raw : new String[]{"null", "{}", "false", "0", "\"[]\""}) {
                JsonObject reply = response(START, END); reply.add(key, JsonParser.parseString(raw)); rejects(reply);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> StatisticsChartData.parse(START, END, null));
    }

    @Test public void cachedDifferentPeriodAndOtherResponseBoundsAreRejected() {
        LocalDate thirtyStart = END.minusDays(29);
        rejects(response(thirtyStart, END));
        rejects(response(START.plusDays(1), END));
        rejects(response(START, END.minusDays(1)));
        for (String key : new String[]{"startDate", "endDate"}) {
            JsonObject absent = response(START, END); absent.remove(key); rejects(absent);
            for (String raw : new String[]{"null", "false", "20261002", "\"2026-10-32\"", "\"2026-10-02T00:00:00\""}) {
                JsonObject reply = response(START, END); reply.add(key, JsonParser.parseString(raw)); rejects(reply);
            }
        }
    }

    @Test public void malformedPointShapesAndDatesRejectEverySeries() {
        for (String key : new String[]{"weights", "dailyCaloriesIntake", "dailyCaloriesBurned"}) {
            for (String raw : new String[]{"null", "false", "0", "[]", "{}"}) {
                JsonObject reply = response(START, END); reply.getAsJsonArray(key).add(JsonParser.parseString(raw)); rejects(reply);
            }
            String valueKey = key.equals("weights") ? "weight" : "value";
            for (String rawDate : new String[]{"null", "false", "20261002", "\"2026-10-32\"", "\"2026-10-02T00:00:00\""}) {
                JsonObject reply = response(START, END);
                JsonObject row = point(START, valueKey, "70"); row.add("date", JsonParser.parseString(rawDate));
                reply.getAsJsonArray(key).add(row); rejects(reply);
            }
            JsonObject reply = response(START, END); JsonObject row = point(START, valueKey, "70"); row.remove("date");
            reply.getAsJsonArray(key).add(row); rejects(reply);
        }
    }

    @Test public void outOfRangeAndDuplicateDatesRejectEverySeries() {
        for (String key : new String[]{"weights", "dailyCaloriesIntake", "dailyCaloriesBurned"}) {
            String valueKey = key.equals("weights") ? "weight" : "value";
            for (LocalDate date : new LocalDate[]{START.minusDays(1), END.plusDays(1)}) {
                JsonObject reply = response(START, END); add(reply, key, date, valueKey, "70"); rejects(reply);
            }
            JsonObject reply = response(START, END);
            add(reply, key, START, valueKey, "70"); add(reply, key, START, valueKey, "71"); rejects(reply);
        }
    }

    @Test public void missingNonNumericNonFiniteAndOversizedNumbersRejectEverySeries() {
        for (String key : new String[]{"weights", "dailyCaloriesIntake", "dailyCaloriesBurned"}) {
            String valueKey = key.equals("weights") ? "weight" : "value";
            for (String raw : new String[]{"null", "false", "{}", "[]", "\"70\"", "\"NaN\"", "\"Infinity\"", "1e1000000", "1e-1000000"}) {
                JsonObject reply = response(START, END); JsonObject row = point(START, valueKey, "70");
                row.add(valueKey, JsonParser.parseString(raw)); reply.getAsJsonArray(key).add(row); rejects(reply);
            }
            JsonObject absent = response(START, END); JsonObject row = point(START, valueKey, "70"); row.remove(valueKey);
            absent.getAsJsonArray(key).add(row); rejects(absent);
            for (double raw : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
                JsonObject reply = response(START, END); row = point(START, valueKey, "70"); row.addProperty(valueKey, raw);
                reply.getAsJsonArray(key).add(row); rejects(reply);
            }
        }
    }

    @Test public void weightMustFitThePositiveTwoDecimalStoredDomain() {
        for (String raw : new String[]{"0", "-0.01", "9999.991", "10000", "70.001", "1e-3"}) {
            JsonObject reply = response(START, END); add(reply, "weights", START, "weight", raw); rejects(reply);
        }
        JsonObject reply = response(START, END); add(reply, "weights", START, "weight", "0.01");
        add(reply, "weights", END, "weight", "9999.99");
        StatisticsChartData data = StatisticsChartData.parse(START, END, reply);
        assertEquals(0.01, data.firstWeight(), 0); assertEquals(9999.99, data.lastWeight(), 0);
    }

    @Test public void caloriesMustBeNonnegativeIntegersWithinTheApiDomain() {
        for (String key : new String[]{"dailyCaloriesIntake", "dailyCaloriesBurned"}) {
            for (String raw : new String[]{"-1", "0.1", "200.5", "2147483648"}) {
                JsonObject reply = response(START, END); add(reply, key, START, "value", raw); rejects(reply);
            }
        }
    }

    @Test public void dateIndexesAreBoundedAndOnlySupportedInclusiveRangesAreAccepted() {
        StatisticsChartData data = StatisticsChartData.parse(START, END, response(START, END));
        assertThrows(IndexOutOfBoundsException.class, () -> data.dateAt(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> data.dateAt(7));
        assertThrows(IllegalArgumentException.class, () -> StatisticsChartData.parse(null, END, response(START, END)));
        assertThrows(IllegalArgumentException.class, () -> StatisticsChartData.parse(START, null, response(START, END)));
        assertThrows(IllegalArgumentException.class, () -> StatisticsChartData.parse(END, START, response(START, END)));
        for (int days : new int[]{1, 6, 8, 29, 31, Integer.MAX_VALUE}) {
            LocalDate end = START.plusDays(days - 1L);
            assertThrows(IllegalArgumentException.class, () -> StatisticsChartData.parse(START, end, response(START, end)));
        }
    }

    private static void rejects(JsonObject reply) {
        assertThrows(reply.toString(), IllegalArgumentException.class, () -> StatisticsChartData.parse(START, END, reply));
    }
    private static JsonObject response(LocalDate start, LocalDate end) {
        JsonObject reply = new JsonObject(); reply.addProperty("startDate", start.toString()); reply.addProperty("endDate", end.toString());
        reply.add("weights", new JsonArray()); reply.add("dailyCaloriesIntake", new JsonArray()); reply.add("dailyCaloriesBurned", new JsonArray());
        return reply;
    }
    private static void fill(JsonObject reply, String key, LocalDate start, int days, int value) {
        for (int i = 0; i < days; i++) add(reply, key, start.plusDays(i), "value", Integer.toString(value));
    }
    private static void add(JsonObject reply, String key, LocalDate date, String valueKey, String value) {
        reply.getAsJsonArray(key).add(point(date, valueKey, value));
    }
    private static JsonObject point(LocalDate date, String valueKey, String value) {
        JsonObject row = new JsonObject(); row.addProperty("date", date.toString());
        JsonElement number = JsonParser.parseString(value); row.add(valueKey, number); return row;
    }
}
