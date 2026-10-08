package com.daniel.health.morrow.data;

/**
 * Dated measured points with monotone, C1-continuous cubic Bezier connections.
 * Missing slots keep their date spacing but never become fabricated measurements.
 * The vertical coordinates are normalized, keeping even extreme finite weights safe.
 */
public final class SmoothWeightCurve {
    private final int slotCount;
    private final int[] days;
    private final double[] weights, normalized, control1, control2;
    private final double minimum, maximum;
    private final boolean internalGap;

    private SmoothWeightCurve(int slotCount, int[] days, double[] weights,
            double[] normalized, double[] control1, double[] control2,
            double minimum, double maximum, boolean internalGap) {
        this.slotCount = slotCount;
        this.days = days;
        this.weights = weights;
        this.normalized = normalized;
        this.control1 = control1;
        this.control2 = control2;
        this.minimum = minimum;
        this.maximum = maximum;
        this.internalGap = internalGap;
    }

    /** Positive finite values only; the result owns its points independently of the input. */
    public static SmoothWeightCurve from(double[] slots) {
        int length = slots == null ? 0 : slots.length;
        int count = 0;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        if (slots != null) for (double weight : slots) {
            if (!valid(weight)) continue;
            count++;
            min = Math.min(min, weight);
            max = Math.max(max, weight);
        }
        int[] days = new int[count];
        double[] weights = new double[count], normalized = new double[count];
        boolean internalGap = false;
        int point = 0;
        for (int day = 0; day < length; day++) {
            if (!valid(slots[day])) continue;
            if (point > 0 && day > days[point - 1] + 1) internalGap = true;
            days[point] = day;
            weights[point] = slots[day];
            // Positive weights guarantee max - min cannot overflow, unlike a signed range.
            normalized[point] = min == max ? .5 : (slots[day] - min) / (max - min);
            point++;
        }

        double[] control1 = new double[Math.max(0, count - 1)];
        double[] control2 = new double[control1.length];
        if (count > 1) {
            double[] secant = new double[count - 1], tangent = new double[count];
            for (int i = 0; i < secant.length; i++) {
                secant[i] = (normalized[i + 1] - normalized[i]) / (days[i + 1] - days[i]);
            }
            tangent[0] = secant[0];
            tangent[count - 1] = secant[count - 2];
            for (int i = 1; i < count - 1; i++) {
                double before = secant[i - 1], after = secant[i];
                if (before == 0 || after == 0 || Math.signum(before) != Math.signum(after)) {
                    tangent[i] = 0;
                } else {
                    // Date-gap-weighted harmonic means retain direction without accentuating peaks.
                    double gapBefore = days[i] - days[i - 1], gapAfter = days[i + 1] - days[i];
                    double w1 = 2 * gapAfter + gapBefore, w2 = gapAfter + 2 * gapBefore;
                    tangent[i] = (w1 + w2) / (w1 / before + w2 / after);
                }
            }
            for (int i = 0; i < secant.length; i++) {
                if (secant[i] == 0) {
                    tangent[i] = 0;
                    tangent[i + 1] = 0;
                    continue;
                }
                // Fritsch-Carlson bound: both Bezier controls stay between real endpoint weights.
                double alpha = tangent[i] / secant[i], beta = tangent[i + 1] / secant[i];
                double magnitude = Math.hypot(alpha, beta);
                if (magnitude > 3) {
                    double factor = 3 / magnitude;
                    tangent[i] *= factor;
                    tangent[i + 1] *= factor;
                }
            }
            for (int i = 0; i < control1.length; i++) {
                double thirdGap = (days[i + 1] - days[i]) / 3.0;
                control1[i] = normalized[i] + tangent[i] * thirdGap;
                control2[i] = normalized[i + 1] - tangent[i + 1] * thirdGap;
            }
        }
        return new SmoothWeightCurve(length, days, weights, normalized, control1, control2,
                count == 0 ? Double.NaN : min, count == 0 ? Double.NaN : max, internalGap);
    }

    public int slotCount() { return slotCount; }
    public int pointCount() { return days.length; }
    public int segmentCount() { return control1.length; }
    public int dayIndex(int point) { return days[point]; }
    public double weight(int point) { return weights[point]; }
    public double normalizedValue(int point) { return normalized[point]; }
    public double minimum() { return minimum; }
    public double maximum() { return maximum; }
    public boolean hasInternalGap() { return internalGap; }
    public double control1Day(int segment) { return days[segment] + (days[segment + 1] - days[segment]) / 3.0; }
    public double control2Day(int segment) { return days[segment + 1] - (days[segment + 1] - days[segment]) / 3.0; }
    public double control1Value(int segment) { return control1[segment]; }
    public double control2Value(int segment) { return control2[segment]; }

    private static boolean valid(double weight) {
        return weight > 0 && !Double.isNaN(weight) && !Double.isInfinite(weight);
    }
}
