package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;

/** Immutable, date-aligned measured data for the statistics screen. Never fills missing values. */
public final class StatisticsChartData {
    private static final BigDecimal MAX_WEIGHT = new BigDecimal("9999.99");
    private static final BigDecimal MAX_CALORIES = BigDecimal.valueOf(Integer.MAX_VALUE);
    private static final int MAX_NUMBER_TEXT_LENGTH = 64;
    public final LocalDate start, end;
    private final double[] weights, intake, burned;
    private final int weightCount, intakeCount, burnedCount, firstWeightIndex, lastWeightIndex;
    private final Long intakeTotal, burnedTotal;

    private StatisticsChartData(LocalDate start, LocalDate end, Series weights, Series intake, Series burned) {
        this.start = start; this.end = end;
        this.weights = weights.values; this.intake = intake.values; this.burned = burned.values;
        weightCount = weights.count; intakeCount = intake.count; burnedCount = burned.count;
        firstWeightIndex = weights.firstIndex; lastWeightIndex = weights.lastIndex;
        // A total is only known when every requested day has a real value, including real zeros.
        intakeTotal = intake.count == intake.values.length ? intake.total : null;
        burnedTotal = burned.count == burned.values.length ? burned.total : null;
    }

    /** A stale or malformed response cannot be shown as an empty or differently dated chart. */
    public static StatisticsChartData parse(LocalDate start, LocalDate end, JsonObject response) {
        if (start == null || end == null || end.isBefore(start))
            throw new IllegalArgumentException("Statistics range must be ordered");
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (days != 7 && days != 30)
            throw new IllegalArgumentException("Statistics chart requires an inclusive 7 or 30 day range");
        if (response == null || !start.equals(date(response.get("startDate")))
                || !end.equals(date(response.get("endDate"))))
            throw new IllegalArgumentException("Statistics reply must match the requested range");
        int count = (int) days;
        return new StatisticsChartData(start, end,
                series(response, "weights", "weight", start, end, count, true),
                series(response, "dailyCaloriesIntake", "value", start, end, count, false),
                series(response, "dailyCaloriesBurned", "value", start, end, count, false));
    }

    private static Series series(JsonObject response, String key, String valueKey,
            LocalDate start, LocalDate end, int count, boolean weight) {
        JsonElement raw = response.get(key);
        if (raw == null || !raw.isJsonArray())
            throw new IllegalArgumentException("Statistics series is required: " + key);
        JsonArray rows = raw.getAsJsonArray();
        if (rows.size() > count) throw new IllegalArgumentException("Statistics dates must be unique");
        Series result = new Series(count);
        for (JsonElement element : rows) {
            if (!element.isJsonObject()) throw new IllegalArgumentException("Statistics point must be an object");
            JsonObject row = element.getAsJsonObject();
            LocalDate date = date(row.get("date"));
            if (date.isBefore(start) || date.isAfter(end))
                throw new IllegalArgumentException("Statistics date is outside the requested range");
            int index = (int) ChronoUnit.DAYS.between(start, date);
            if (!Double.isNaN(result.values[index]))
                throw new IllegalArgumentException("Statistics dates must be unique");
            BigDecimal value = number(row.get(valueKey));
            BigDecimal normalized = value.stripTrailingZeros();
            if (weight ? value.signum() <= 0 || value.compareTo(MAX_WEIGHT) > 0 || normalized.scale() > 2
                    : value.signum() < 0 || value.compareTo(MAX_CALORIES) > 0 || normalized.scale() > 0)
                throw new IllegalArgumentException("Statistics value is outside its recorded domain");
            result.values[index] = value.doubleValue();
            result.count++;
            result.firstIndex = result.firstIndex < 0 ? index : Math.min(result.firstIndex, index);
            result.lastIndex = Math.max(result.lastIndex, index);
            if (!weight) result.total += value.longValueExact();
        }
        return result;
    }

    private static LocalDate date(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Statistics date is required");
        try { return LocalDate.parse(value.getAsString()); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid statistics date", invalid); }
    }

    private static BigDecimal number(JsonElement value) {
        if (value == null || !value.isJsonPrimitive())
            throw new IllegalArgumentException("Statistics number is required");
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (!primitive.isNumber()) throw new IllegalArgumentException("Statistics value must be numeric");
        String text = primitive.getAsString();
        if (text.length() > MAX_NUMBER_TEXT_LENGTH)
            throw new IllegalArgumentException("Statistics number is too long");
        try {
            BigDecimal parsed = new BigDecimal(text);
            // Bound exponent expansion before comparison and stripping trailing zeros.
            if (parsed.scale() < -10 || parsed.scale() > 18 || (long) parsed.precision() - parsed.scale() > 10)
                throw new IllegalArgumentException("Statistics number is too large");
            return parsed;
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Invalid statistics number", invalid);
        }
    }

    private static final class Series {
        final double[] values;
        int count, firstIndex = -1, lastIndex = -1;
        long total;
        Series(int count) { values = new double[count]; Arrays.fill(values, Double.NaN); }
    }

    public int dayCount() { return weights.length; }
    public LocalDate dateAt(int index) {
        if (index < 0 || index >= dayCount()) throw new IndexOutOfBoundsException("Invalid statistics day index");
        return start.plusDays(index);
    }
    public double[] weights() { return weights.clone(); }
    public double[] intake() { return intake.clone(); }
    public double[] burned() { return burned.clone(); }
    public int weightCount() { return weightCount; }
    public int intakeCount() { return intakeCount; }
    public int burnedCount() { return burnedCount; }
    public double firstWeight() { return firstWeightIndex < 0 ? Double.NaN : weights[firstWeightIndex]; }
    public double lastWeight() { return lastWeightIndex < 0 ? Double.NaN : weights[lastWeightIndex]; }
    public double weightChange() { return weightCount < 2 ? Double.NaN : lastWeight() - firstWeight(); }
    public LocalDate firstWeightDate() { return firstWeightIndex < 0 ? null : dateAt(firstWeightIndex); }
    public LocalDate lastWeightDate() { return lastWeightIndex < 0 ? null : dateAt(lastWeightIndex); }
    public Long intakeTotal() { return intakeTotal; }
    public Long burnedTotal() { return burnedTotal; }
}
