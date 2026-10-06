package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.daniel.health.morrow.data.WeightScaleSeed.Source.*;

/** Pure fixture tests: no session, credentials, API calls, or network access. */
public class WeightScaleSeedTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 6);

    @Test public void originalRecordWinsOverDayPreviousAndCurrentCache() {
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY,
                record(TODAY, "71.25"), record(TODAY, "72.2"),
                record(TODAY.minusDays(1), "73.3"), member("74.4"), TODAY);

        assertSeed(seed, "71.25", ORIGINAL_RECORD, TODAY, true);
    }

    @Test public void changingEditorDatePreservesOriginalRecordAndItsActualDate() {
        LocalDate originalDate = TODAY.minusDays(1);
        LocalDate changedDate = TODAY.minusDays(4);
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(changedDate,
                record(originalDate, "71.25"), record(changedDate, "72.2"),
                record(changedDate.minusDays(1), "73.3"), member("74.4"), TODAY);

        assertSeed(seed, "71.25", ORIGINAL_RECORD, originalDate, true);
    }

    @Test public void selectedDayWinsOverPreviousRecordAndCurrentCache() {
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null,
                record(TODAY, "72.2"), record(TODAY.minusDays(1), "73.3"),
                member("74.4"), TODAY);

        assertSeed(seed, "72.2", SELECTED_DAY, TODAY, true);
    }

    @Test public void invalidOriginalValueFallsThroughToSelectedDay() {
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY,
                record(TODAY, "NaN"), record(TODAY, "72.2"), null, null, TODAY);

        assertSeed(seed, "72.2", SELECTED_DAY, TODAY, true);
    }

    @Test public void staleOrFutureSelectedDayRecordIsNotMistakenForCurrentDay() {
        LocalDate previousDate = TODAY.minusDays(2);
        for (LocalDate wrongDate : new LocalDate[]{TODAY.minusDays(1), TODAY.plusDays(1)}) {
            WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null,
                    record(wrongDate, "72.2"), record(previousDate, "73.3"),
                    member("74.4"), TODAY);

            assertSeed(seed, "73.3", PREVIOUS_RECORD, previousDate, true);
        }
    }

    @Test public void selectedDayRecordRequiresAValidMatchingDate() {
        for (JsonObject invalidDate : new JsonObject[]{object("{\"weight\":72.2}"),
                object("{\"date\":null,\"weight\":72.2}"),
                object("{\"date\":\"not-a-date\",\"weight\":72.2}")}) {
            WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null,
                    invalidDate, null, member("74.4"), TODAY);

            assertSeed(seed, "74.4", CACHED_CURRENT, null, true);
        }
    }

    @Test public void previousRecordWinsOverCurrentCacheEvenWhenOld() {
        LocalDate previousDate = TODAY.minusYears(3);
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null, null,
                record(previousDate, "69.75"), member("74.4"), TODAY);

        assertSeed(seed, "69.75", PREVIOUS_RECORD, previousDate, true);
        assertEquals("69.75", WeightScaleSeed.display(seed.weight));
    }

    @Test public void previousRecordMustBeStrictlyBeforeSelectedDate() {
        LocalDate selectedDate = TODAY.minusDays(3);
        for (LocalDate invalidDate : new LocalDate[]{selectedDate, selectedDate.plusDays(1), TODAY}) {
            WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(selectedDate, null, null,
                    record(invalidDate, "73.3"), member("74.4"), TODAY);

            assertSeed(seed, "70.0", STARTING_TICK, null, false);
        }
    }

    @Test public void previousRecordRequiresAValidDate() {
        for (JsonObject invalidDate : new JsonObject[]{object("{\"weight\":73.3}"),
                object("{\"date\":null,\"weight\":73.3}"),
                object("{\"date\":\"2026-02-30\",\"weight\":73.3}")}) {
            WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null, null,
                    invalidDate, member("74.4"), TODAY);

            assertSeed(seed, "74.4", CACHED_CURRENT, null, true);
        }
    }

    @Test public void cachedCurrentWeightIsAvailableOnlyForToday() {
        assertSeed(WeightScaleSeed.resolve(TODAY, null, null, null, member("74.4"), TODAY),
                "74.4", CACHED_CURRENT, null, true);
        for (LocalDate selectedDate : new LocalDate[]{TODAY.minusDays(1), TODAY.plusDays(1)}) {
            assertSeed(WeightScaleSeed.resolve(selectedDate, null, null, null, member("74.4"), TODAY),
                    "70.0", STARTING_TICK, null, false);
        }
    }

    @Test public void cacheUsesCurrentWeightNotGoalOrUnrelatedWeightFields() {
        JsonObject cache = object("{\"goalWeight\":65,\"weight\":73.3}");
        assertSeed(WeightScaleSeed.resolve(TODAY, null, null, null, cache, TODAY),
                "70.0", STARTING_TICK, null, false);
    }

    @Test public void missingOrInvalidValuesNeverBecomeConfirmedMeasuredWeight() {
        assertSeed(WeightScaleSeed.resolve(TODAY, null, null, null, null, TODAY),
                "70.0", STARTING_TICK, null, false);
        assertSeed(WeightScaleSeed.resolve(TODAY, record(TODAY, "0"),
                        record(TODAY, "-1"), record(TODAY.minusDays(1), "9999.991"),
                        member("Infinity"), TODAY),
                "70.0", STARTING_TICK, null, false);
    }

    @Test public void invalidDayAndPreviousValuesFallThroughToCurrentCache() {
        WeightScaleSeed.Seed seed = WeightScaleSeed.resolve(TODAY, null,
                record(TODAY, "10000"), record(TODAY.minusDays(1), "70.123"),
                member("74.4"), TODAY);

        assertSeed(seed, "74.4", CACHED_CURRENT, null, true);
    }

    @Test public void nullSelectedDateCannotConfirmDayPreviousOrCache() {
        assertSeed(WeightScaleSeed.resolve(null, null, record(TODAY, "72.2"),
                        record(TODAY.minusDays(1), "73.3"), member("74.4"), TODAY),
                "70.0", STARTING_TICK, null, false);
    }

    @Test public void validWeightRejectsMissingNullNonNumbersAndOutOfRangeValues() {
        assertNull(WeightScaleSeed.validWeight(null, "weight"));
        for (String json : new String[]{"{}", "{\"weight\":null}", "{\"weight\":{}}",
                "{\"weight\":[]}", "{\"weight\":true}", "{\"weight\":\"\"}"}) {
            assertNull(json, WeightScaleSeed.validWeight(object(json), "weight"));
        }
        for (String value : new String[]{"0", "-1", "NaN", "Infinity", "-Infinity",
                "10000", "9999.991", "70.123", "not-a-number"}) {
            assertNull(value, WeightScaleSeed.validWeight(record(TODAY, value), "weight"));
        }
    }

    @Test public void validWeightAcceptsPositiveBoundariesAndPreservesLegacySecondDecimal() {
        for (String value : new String[]{"0.01", "71.2", "71.25", "9999.99"}) {
            BigDecimal parsed = WeightScaleSeed.validWeight(record(TODAY, value), "weight");
            assertNotNull(value, parsed);
            assertEquals(value, 0, new BigDecimal(value).compareTo(parsed));
        }
        assertEquals("71.25", WeightScaleSeed.display(
                WeightScaleSeed.validWeight(object("{\"weight\":71.25}"), "weight")));
    }

    @Test public void displayUsesOneDecimalUnlessSecondDecimalIsMeaningful() {
        assertEquals("71.0", WeightScaleSeed.display(new BigDecimal("71")));
        assertEquals("71.0", WeightScaleSeed.display(new BigDecimal("71.00")));
        assertEquals("71.2", WeightScaleSeed.display(new BigDecimal("71.2")));
        assertEquals("71.2", WeightScaleSeed.display(new BigDecimal("71.20")));
        assertEquals("71.25", WeightScaleSeed.display(new BigDecimal("71.25")));
        assertEquals("0.01", WeightScaleSeed.display(new BigDecimal("0.01")));
        assertEquals("9999.99", WeightScaleSeed.display(new BigDecimal("9999.99")));
    }

    private static JsonObject record(LocalDate date, String weight) {
        JsonObject value = new JsonObject();
        value.addProperty("date", date.toString());
        value.addProperty("weight", weight);
        return value;
    }

    private static JsonObject member(String currentWeight) {
        JsonObject value = new JsonObject();
        value.addProperty("currentWeight", currentWeight);
        return value;
    }

    private static JsonObject object(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static void assertSeed(WeightScaleSeed.Seed seed, String weight,
            WeightScaleSeed.Source source, LocalDate date, boolean confirmed) {
        assertEquals(0, new BigDecimal(weight).compareTo(seed.weight));
        assertEquals(source, seed.source);
        assertEquals(date, seed.date);
        assertEquals(confirmed, seed.confirmed);
    }
}
