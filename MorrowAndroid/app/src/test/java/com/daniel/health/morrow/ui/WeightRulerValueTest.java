package com.daniel.health.morrow.ui;

import java.math.BigDecimal;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class WeightRulerValueTest {
    @Test public void validationPreservesAcceptedInstanceAndScale() {
        for (String text : new String[]{"70", "70.0", "70.20", "70.25", "0.01", "9999.99", "1E+3"}) {
            BigDecimal value = new BigDecimal(text);
            assertSame(value, WeightRulerValue.requireValid(value));
            assertEquals(value.scale(), WeightRulerValue.requireValid(value).scale());
        }
    }

    @Test public void validationRejectsNullNonpositiveAndOutOfRangeValues() {
        assertThrows(IllegalArgumentException.class, () -> WeightRulerValue.requireValid(null));
        for (String text : new String[]{"0", "0.00", "-0.01", "-70", "10000", "10000.00", "1E+4"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> WeightRulerValue.requireValid(new BigDecimal(text)));
        }
    }

    @Test public void validationMatchesPayloadRawScaleLimit() {
        for (String text : new String[]{"70.123", "70.2500", "70.000", "0.0100", "0.001"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> WeightRulerValue.requireValid(new BigDecimal(text)));
        }
    }

    @Test public void displayKeepsMeaningfulHundredthsAndAtLeastOneDecimal() {
        assertEquals("70.25", WeightRulerValue.display(new BigDecimal("70.25")));
        assertEquals("70.2", WeightRulerValue.display(new BigDecimal("70.20")));
        assertEquals("70.0", WeightRulerValue.display(new BigDecimal("70.00")));
        assertEquals("70.0", WeightRulerValue.display(new BigDecimal("70")));
        assertEquals("0.01", WeightRulerValue.display(new BigDecimal("0.01")));
        assertEquals("0.1", WeightRulerValue.display(new BigDecimal("0.10")));
        assertEquals("9999.99", WeightRulerValue.display(new BigDecimal("9999.99")));
        assertEquals("1000.0", WeightRulerValue.display(new BigDecimal("1E+3")));
    }

    @Test public void zeroAdjustmentPreservesOriginalValueScaleAndBoundaryPrecision() {
        for (String text : new String[]{"70.25", "70.20", "0.01", "9999.99", "1E+3"}) {
            BigDecimal value = new BigDecimal(text);
            assertSame(value, WeightRulerValue.adjust(value, 0));
            assertEquals(value.scale(), WeightRulerValue.adjust(value, 0).scale());
        }
    }

    @Test public void nonzeroAdjustmentRoundsHalfUpBeforeAddingTenths() {
        assertDecimal("70.4", WeightRulerValue.adjust(new BigDecimal("70.25"), 1));
        assertDecimal("70.2", WeightRulerValue.adjust(new BigDecimal("70.25"), -1));
        assertDecimal("70.3", WeightRulerValue.adjust(new BigDecimal("70.24"), 1));
        assertDecimal("70.1", WeightRulerValue.adjust(new BigDecimal("70.24"), -1));
        assertDecimal("70.6", WeightRulerValue.adjust(new BigDecimal("70.26"), 3));
        assertDecimal("70.0", WeightRulerValue.adjust(new BigDecimal("70.26"), -3));
    }

    @Test public void adjustmentClampsAtAdjustableBoundaries() {
        assertDecimal("0.1", WeightRulerValue.adjust(new BigDecimal("0.01"), -1));
        assertDecimal("0.1", WeightRulerValue.adjust(new BigDecimal("0.01"), 1));
        assertDecimal("0.2", WeightRulerValue.adjust(new BigDecimal("0.05"), 1));
        assertDecimal("0.1", WeightRulerValue.adjust(new BigDecimal("0.1"), -1));
        assertDecimal("9999.9", WeightRulerValue.adjust(new BigDecimal("9999.99"), 1));
        assertDecimal("9999.9", WeightRulerValue.adjust(new BigDecimal("9999.99"), -1));
        assertDecimal("9999.9", WeightRulerValue.adjust(new BigDecimal("9999.9"), 1));
        assertDecimal("9999.8", WeightRulerValue.adjust(new BigDecimal("9999.9"), -1));
    }

    @Test public void adjustmentHandlesExtremeStepCountsWithoutOverflow() {
        assertDecimal("9999.9", WeightRulerValue.adjust(new BigDecimal("70.25"), Integer.MAX_VALUE));
        assertDecimal("0.1", WeightRulerValue.adjust(new BigDecimal("70.25"), Integer.MIN_VALUE));
    }

    @Test public void adjustmentRejectsInvalidStartingValuesEvenForZeroSteps() {
        assertThrows(IllegalArgumentException.class, () -> WeightRulerValue.adjust(null, 0));
        assertThrows(IllegalArgumentException.class,
                () -> WeightRulerValue.adjust(new BigDecimal("0"), 0));
        assertThrows(IllegalArgumentException.class,
                () -> WeightRulerValue.adjust(new BigDecimal("70.123"), 1));
    }

    @Test public void snappingRoundsHalfUpToTenthsUsingDecimalDoubleRepresentation() {
        assertDecimal("70.2", WeightRulerValue.snap(70.24));
        assertDecimal("70.3", WeightRulerValue.snap(70.25));
        assertDecimal("70.3", WeightRulerValue.snap(70.26));
        assertDecimal("70.4", WeightRulerValue.snap(70.35));
        assertDecimal("70.0", WeightRulerValue.snap(70.0));
    }

    @Test public void snappingClampsAllFiniteValuesToAdjustableBoundaries() {
        assertDecimal("0.1", WeightRulerValue.snap(0.0));
        assertDecimal("0.1", WeightRulerValue.snap(-0.0));
        assertDecimal("0.1", WeightRulerValue.snap(-70.25));
        assertDecimal("0.1", WeightRulerValue.snap(Double.MIN_VALUE));
        assertDecimal("0.1", WeightRulerValue.snap(-Double.MAX_VALUE));
        assertDecimal("0.1", WeightRulerValue.snap(0.04));
        assertDecimal("0.1", WeightRulerValue.snap(0.05));
        assertDecimal("0.1", WeightRulerValue.snap(0.1));
        assertDecimal("9999.9", WeightRulerValue.snap(9999.9));
        assertDecimal("9999.9", WeightRulerValue.snap(9999.99));
        assertDecimal("9999.9", WeightRulerValue.snap(Double.MAX_VALUE));
    }

    @Test public void snappingRejectsNaNAndBothInfinities() {
        for (double value : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> WeightRulerValue.snap(value));
        }
    }

    @Test public void constantsExposeOneDecimalAdjustableRange() {
        assertEquals(new BigDecimal("0.1"), WeightRulerValue.MIN_ADJUSTABLE);
        assertEquals(new BigDecimal("9999.9"), WeightRulerValue.MAX_ADJUSTABLE);
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(new BigDecimal(expected), actual);
    }
}
