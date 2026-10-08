package com.daniel.health.morrow.data;

import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SmoothWeightCurveTest {
    @Test public void missingDaysRetainDateSpacingButNeverAddMeasurementsOrExtrapolate() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{Double.NaN, 70, Double.NaN,
                Double.NaN, 69, Double.NaN, 68, Double.NaN});
        assertEquals(8, curve.slotCount());
        assertEquals(3, curve.pointCount());
        assertEquals(2, curve.segmentCount());
        assertEquals(1, curve.dayIndex(0));
        assertEquals(4, curve.dayIndex(1));
        assertEquals(6, curve.dayIndex(2));
        assertEquals(2, curve.control1Day(0), 0);
        assertEquals(3, curve.control2Day(0), 0);
        assertTrue(curve.hasInternalGap());
        assertMonotoneBounded(curve);
    }

    @Test public void invalidWeightsAreMissingAndCallerMutationCannotChangePoints() {
        double[] source = {0, -2, Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, 65.25, 64.8};
        SmoothWeightCurve curve = SmoothWeightCurve.from(source);
        source[5] = 99;
        assertEquals(2, curve.pointCount());
        assertEquals(65.25, curve.weight(0), 0);
        assertEquals(5, curve.dayIndex(0));
        assertFalse(curve.hasInternalGap());
    }

    @Test public void leadingAndTrailingGapsAreNotInternalConnections() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{Double.NaN, 70, 71, Double.NaN});
        assertEquals(2, curve.pointCount());
        assertFalse(curve.hasInternalGap());
    }

    @Test public void emptyAndEntirelyInvalidInputsHaveNoRangeOrSegments() {
        for (double[] input : new double[][]{null, new double[0],
                {Double.NaN, Double.POSITIVE_INFINITY, 0, -1}}) {
            SmoothWeightCurve curve = SmoothWeightCurve.from(input);
            assertEquals(0, curve.pointCount());
            assertEquals(0, curve.segmentCount());
            assertTrue(Double.isNaN(curve.minimum()));
            assertTrue(Double.isNaN(curve.maximum()));
        }
    }

    @Test public void oneMeasurementPreservesItsDateAndSitsAtVerticalCenter() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{Double.NaN, Double.NaN, 71});
        assertEquals(1, curve.pointCount());
        assertEquals(0, curve.segmentCount());
        assertEquals(2, curve.dayIndex(0));
        assertEquals(.5, curve.normalizedValue(0), 0);
        assertEquals(71, curve.minimum(), 0);
        assertEquals(71, curve.maximum(), 0);
    }

    @Test public void constantWeightsFormFiniteHorizontalSegmentsAcrossMissingDays() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{70, Double.NaN, 70, 70});
        for (int i = 0; i < curve.pointCount(); i++) assertEquals(.5, curve.normalizedValue(i), 0);
        for (int i = 0; i < curve.segmentCount(); i++) {
            assertEquals(.5, curve.control1Value(i), 0);
            assertEquals(.5, curve.control2Value(i), 0);
        }
        assertMonotoneBounded(curve);
    }

    @Test public void twoMeasurementsUseOneStraightCubicConnection() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{70, Double.NaN, Double.NaN, 73});
        assertEquals(1 / 3.0, curve.control1Value(0), 1e-14);
        assertEquals(2 / 3.0, curve.control2Value(0), 1e-14);
        assertEquals(.5, evaluate(curve, 0, .5), 1e-14);
        assertMonotoneBounded(curve);
    }

    @Test public void unevenDateSpacingPreservesSmoothDerivativesAndHasNoOvershoot() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{60, 60.1, Double.NaN,
                Double.NaN, Double.NaN, 75, 75.01, 76});
        assertMonotoneBounded(curve);
        assertContinuousDerivatives(curve);
        assertTrue("A smoothed irregular series should differ from a raw polyline",
                Math.abs(curve.control2Value(0) - 2 * curve.normalizedValue(1) / 3) > 1e-8);
    }

    @Test public void alternatingPeaksStayInsideRealEndpointWeightsAndFlattenAtExtrema() {
        SmoothWeightCurve curve = SmoothWeightCurve.from(new double[]{70, 90, 60, Double.NaN, 85, 72});
        assertMonotoneBounded(curve);
        assertContinuousDerivatives(curve);
        for (int i = 1; i < curve.pointCount() - 1; i++) {
            assertEquals(curve.normalizedValue(i), curve.control2Value(i - 1), 1e-14);
            assertEquals(curve.normalizedValue(i), curve.control1Value(i), 1e-14);
        }
    }

    @Test public void extremePositiveFiniteWeightsDoNotProduceInvalidCoordinates() {
        for (double[] source : new double[][]{{Double.MIN_VALUE, 1, Double.MAX_VALUE},
                {Double.MIN_VALUE, 2 * Double.MIN_VALUE, 3 * Double.MIN_VALUE},
                {Double.MAX_VALUE / 2, Math.nextDown(Double.MAX_VALUE), Double.MAX_VALUE}}) {
            SmoothWeightCurve curve = SmoothWeightCurve.from(source);
            assertMonotoneBounded(curve);
            assertContinuousDerivatives(curve);
        }
    }

    @Test public void randomDateGapsAndSharpChangesKeepEverySegmentMonotoneAndSmooth() {
        Random random = new Random(9327);
        for (int example = 0; example < 300; example++) {
            double[] values = new double[28];
            for (int i = 0; i < values.length; i++) {
                values[i] = random.nextInt(4) == 0 ? Double.NaN : 40 + random.nextInt(8000) / 100.0;
            }
            SmoothWeightCurve curve = SmoothWeightCurve.from(values);
            assertMonotoneBounded(curve);
            assertContinuousDerivatives(curve);
        }
    }

    private static void assertContinuousDerivatives(SmoothWeightCurve curve) {
        for (int point = 1; point < curve.pointCount() - 1; point++) {
            double before = 3 * (curve.normalizedValue(point) - curve.control2Value(point - 1))
                    / (curve.dayIndex(point) - curve.dayIndex(point - 1));
            double after = 3 * (curve.control1Value(point) - curve.normalizedValue(point))
                    / (curve.dayIndex(point + 1) - curve.dayIndex(point));
            assertEquals(before, after, 1e-12);
        }
    }

    private static void assertMonotoneBounded(SmoothWeightCurve curve) {
        for (int i = 0; i < curve.segmentCount(); i++) {
            double from = curve.normalizedValue(i), to = curve.normalizedValue(i + 1);
            double min = Math.min(from, to), max = Math.max(from, to);
            assertTrue(Double.isFinite(curve.control1Value(i)));
            assertTrue(Double.isFinite(curve.control2Value(i)));
            assertTrue(curve.control1Value(i) >= min - 1e-12 && curve.control1Value(i) <= max + 1e-12);
            assertTrue(curve.control2Value(i) >= min - 1e-12 && curve.control2Value(i) <= max + 1e-12);
            double previous = from;
            for (int sample = 0; sample <= 100; sample++) {
                double value = evaluate(curve, i, sample / 100.0);
                assertTrue(value >= min - 1e-12 && value <= max + 1e-12);
                assertTrue(from <= to ? value >= previous - 1e-12 : value <= previous + 1e-12);
                previous = value;
            }
        }
    }

    private static double evaluate(SmoothWeightCurve curve, int segment, double fraction) {
        double rest = 1 - fraction;
        return rest * rest * rest * curve.normalizedValue(segment)
                + 3 * rest * rest * fraction * curve.control1Value(segment)
                + 3 * rest * fraction * fraction * curve.control2Value(segment)
                + fraction * fraction * fraction * curve.normalizedValue(segment + 1);
    }
}
