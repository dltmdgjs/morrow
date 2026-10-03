package com.daniel.health.morrow.data;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.LocalDate;
import java.util.List;

import static org.junit.Assert.*;

public class DemoJournalTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 28);
    private DemoJournal journal;

    @Before public void setUp() {
        journal = new DemoJournal(TODAY);
    }

    @Test public void startsWithExplicitDemoTotals() {
        assertEquals(4, journal.entries(TODAY).size());
        assertEquals(1340, journal.getCalories(TODAY));
        assertEquals(35, journal.getActivityMinutes(TODAY));
        assertEquals(71.5, journal.latestWeight(TODAY), 0.0);
    }

    @Test public void emptyDayIsNotConfusedWithDemoDay() {
        LocalDate emptyDay = TODAY.minusDays(8);
        assertTrue(journal.entries(emptyDay).isEmpty());
        assertEquals(0, journal.getCalories(emptyDay));
        assertEquals(0, journal.getActivityMinutes(emptyDay));
        assertNull(journal.latestWeight(emptyDay));
    }

    @Test public void sevenDayChartHasRealRecordedWeightsAndOneMissingDay() {
        double[] expected = {72.1, 72.0, Double.NaN, 71.8, 71.9, 71.6, 71.5};
        for (int day = 0; day < expected.length; day++) {
            LocalDate date = TODAY.minusDays(6 - day);
            List<DemoJournal.Entry> entries = journal.entries(date);
            long weightCount = entries.stream()
                    .filter(entry -> entry.type == DemoJournal.Type.WEIGHT).count();
            if (Double.isNaN(expected[day])) {
                assertEquals(0, weightCount);
            } else {
                assertEquals(1, weightCount);
                double actual = entries.stream()
                        .filter(entry -> entry.type == DemoJournal.Type.WEIGHT)
                        .findFirst().get().number;
                assertEquals(expected[day], actual, 0.0);
            }
        }
    }

    @Test public void addsOnlyToSelectedDayAndFormatsUnits() {
        LocalDate tomorrow = TODAY.plusDays(1);
        DemoJournal.Entry meal = journal.add(DemoJournal.Type.MEAL, "  사과  ", 95, tomorrow);
        DemoJournal.Entry activity = journal.add(DemoJournal.Type.ACTIVITY, "걷기", 20, tomorrow);
        DemoJournal.Entry weight = journal.add(DemoJournal.Type.WEIGHT, "체중", 71.2, tomorrow);
        assertEquals("사과", meal.label);
        assertEquals("95 kcal", meal.detail);
        assertEquals("20분", activity.detail);
        assertEquals("71.2kg", weight.detail);
        assertEquals(tomorrow, meal.date);
        assertNotNull(meal.time);
        assertEquals(95, journal.getCalories(tomorrow));
        assertEquals(20, journal.getActivityMinutes(tomorrow));
        assertEquals(1340, journal.getCalories(TODAY));
        assertEquals(71.5, journal.latestWeight(TODAY), 0.0);
        assertEquals(71.2, journal.latestWeight(tomorrow), 0.0);
    }

    @Test public void latestWeightCarriesForwardButNeverLooksAhead() {
        journal.add(DemoJournal.Type.WEIGHT, "나중 기록", 70, TODAY.plusDays(3));
        journal.add(DemoJournal.Type.WEIGHT, "이전 기록", 72, TODAY.minusDays(8));
        assertEquals(72, journal.latestWeight(TODAY.minusDays(7)), 0.0);
        assertEquals(71.5, journal.latestWeight(TODAY.plusDays(1)), 0.0);
        assertEquals(70, journal.latestWeight(TODAY.plusDays(4)), 0.0);
    }

    @Test public void removesExactlyOneRecordAndUpdatesTotals() {
        DemoJournal.Entry added = journal.add(DemoJournal.Type.MEAL, "간식", 100, TODAY);
        assertEquals(1440, journal.getCalories(TODAY));
        assertTrue(journal.remove(added.id));
        assertEquals(1340, journal.getCalories(TODAY));
        assertFalse(journal.remove(added.id));
        assertFalse(journal.remove(-1));
    }

    @Test public void resetRestoresDemoAndDiscardsMemoryEdits() {
        long firstId = journal.entries(TODAY).get(0).id;
        journal.remove(firstId);
        journal.add(DemoJournal.Type.MEAL, "간식", 100, TODAY.plusDays(1));
        journal.resetDemo();
        assertEquals(4, journal.entries(TODAY).size());
        assertEquals(1340, journal.getCalories(TODAY));
        assertEquals(71.5, journal.latestWeight(TODAY), 0.0);
        assertTrue(journal.entries(TODAY.plusDays(1)).isEmpty());
    }

    @Test public void separateJournalsDoNotShareChanges() {
        journal.add(DemoJournal.Type.MEAL, "간식", 100, TODAY);
        DemoJournal freshSession = new DemoJournal(TODAY);
        assertEquals(1440, journal.getCalories(TODAY));
        assertEquals(1340, freshSession.getCalories(TODAY));
    }

    @Test public void entriesAreChronologicalImmutableSnapshots() {
        List<DemoJournal.Entry> snapshot = journal.entries(TODAY);
        for (int index = 1; index < snapshot.size(); index++) {
            assertFalse(snapshot.get(index).time.isBefore(snapshot.get(index - 1).time));
        }
        try {
            snapshot.clear();
            fail("Snapshot must not expose journal mutation");
        } catch (UnsupportedOperationException expected) {
            // Expected: UI consumers cannot accidentally mutate the backing data.
        }
        journal.add(DemoJournal.Type.MEAL, "간식", 100, TODAY);
        assertEquals(4, snapshot.size());
        assertEquals(5, journal.entries(TODAY).size());
    }

    @Test public void invalidEntriesDoNotChangeState() {
        for (double number : new double[]{0, -1, Double.NaN,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            expectInvalid(() -> journal.add(DemoJournal.Type.MEAL, "식사", number, TODAY));
        }
        expectInvalid(() -> journal.add(DemoJournal.Type.MEAL, "  ", 10, TODAY));
        expectInvalid(() -> journal.add(DemoJournal.Type.MEAL, null, 10, TODAY));
        expectInvalid(() -> journal.add(DemoJournal.Type.WEIGHT, "체중", 250.1, TODAY));
        assertEquals(4, journal.entries(TODAY).size());
        assertEquals(1340, journal.getCalories(TODAY));
    }

    @Test public void supportsWeightUpperBoundaryAndDecimalSummaryRounding() {
        LocalDate tomorrow = TODAY.plusDays(1);
        journal.add(DemoJournal.Type.WEIGHT, "체중", 250, tomorrow);
        journal.add(DemoJournal.Type.MEAL, "식사", 10.25, tomorrow);
        journal.add(DemoJournal.Type.MEAL, "간식", 10.25, tomorrow);
        assertEquals(250, journal.latestWeight(tomorrow), 0.0);
        assertEquals(21, journal.getCalories(tomorrow));
    }

    @Test public void largePrototypeInputCannotOverflowToNegativeSummary() {
        journal.add(DemoJournal.Type.MEAL, "큰 입력", Double.MAX_VALUE, TODAY);
        assertEquals(Integer.MAX_VALUE, journal.getCalories(TODAY));
    }

    @Test public void supportsOptionalActivityStateSerialization() throws Exception {
        DemoJournal.Entry added = journal.add(DemoJournal.Type.MEAL, "간식", 100, TODAY);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(journal);
        }
        DemoJournal restored;
        try (ObjectInputStream input = new ObjectInputStream(
                new ByteArrayInputStream(bytes.toByteArray()))) {
            restored = (DemoJournal) input.readObject();
        }
        assertEquals(1440, restored.getCalories(TODAY));
        assertEquals(5, restored.entries(TODAY).size());
        DemoJournal.Entry next = restored.add(DemoJournal.Type.ACTIVITY, "걷기", 10, TODAY);
        assertEquals(added.id + 1, next.id);
    }

    private static void expectInvalid(Runnable action) {
        try {
            action.run();
            fail("Invalid data must be rejected");
        } catch (IllegalArgumentException expected) {
            // Expected: validation happens before adding anything to the journal.
        }
    }
}
