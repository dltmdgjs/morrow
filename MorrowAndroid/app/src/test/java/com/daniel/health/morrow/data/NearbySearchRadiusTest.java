package com.daniel.health.morrow.data;

import org.junit.Test;
import static org.junit.Assert.*;

/** Pure radius-choice policy tests; no location, Android device, or provider request. */
public final class NearbySearchRadiusTest {
    private static final int[] METERS = {100, 300, 500, 1000, 1500, 3000, 5000};
    private static final String[] LABELS = {"100m", "300m", "500m", "1km", "1.5km", "3km", "5km"};

    @Test public void defaultPreservesExistingOnePointFiveKilometerSearch() {
        assertEquals(1500, NearbySearchRadius.DEFAULT_METERS);
        assertEquals("1.5km", NearbySearchRadius.label(NearbySearchRadius.DEFAULT_METERS));
        assertEquals(4, NearbySearchRadius.indexOf(NearbySearchRadius.DEFAULT_METERS));
    }

    @Test public void supportedChoicesAreAscendingWithinTheExistingServerLimits() {
        assertArrayEquals(METERS, NearbySearchRadius.optionsMeters());
        int previous = 0;
        for (int radius : NearbySearchRadius.optionsMeters()) {
            assertTrue(radius >= 100 && radius <= 5000);
            assertTrue(radius > previous);
            previous = radius;
        }
    }

    @Test public void everyChoiceHasAnExactUserLabelAndMatchingIndex() {
        assertArrayEquals(LABELS, NearbySearchRadius.labels());
        for (int index = 0; index < METERS.length; index++) {
            assertEquals(index, NearbySearchRadius.indexOf(METERS[index]));
            assertEquals(LABELS[index], NearbySearchRadius.label(METERS[index]));
        }
    }

    @Test public void callerCannotMutateSupportedRadiusChoices() {
        int[] choices = NearbySearchRadius.optionsMeters();
        choices[0] = 0;
        assertArrayEquals(METERS, NearbySearchRadius.optionsMeters());
        assertEquals(0, NearbySearchRadius.indexOf(100));
    }

    @Test public void callerCannotMutateVisibleRadiusLabels() {
        String[] labels = NearbySearchRadius.labels();
        labels[0] = "changed outside the policy";
        assertArrayEquals(LABELS, NearbySearchRadius.labels());
        assertEquals("100m", NearbySearchRadius.label(100));
    }

    @Test public void unsupportedValuesCannotBecomeMisleadingChoiceLabelsOrIndexes() {
        for (int unsupported : new int[]{Integer.MIN_VALUE, -1, 0, 99, 101, 200, 999, 1501, 5001, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> NearbySearchRadius.indexOf(unsupported));
            assertThrows(IllegalArgumentException.class, () -> NearbySearchRadius.label(unsupported));
        }
    }
}
