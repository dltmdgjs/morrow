package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Selects a dated, real starting value without inventing a previous weight. */
public final class WeightScaleSeed {
    private static final BigDecimal MAXIMUM = new BigDecimal("9999.99");
    private WeightScaleSeed() { }

    public enum Source { ORIGINAL_RECORD, SELECTED_DAY, PREVIOUS_RECORD, CACHED_CURRENT, STARTING_TICK }

    public static final class Seed {
        public final BigDecimal weight;
        public final Source source;
        public final LocalDate date;
        public final boolean confirmed;
        private Seed(BigDecimal weight, Source source, LocalDate date) {
            this.weight = weight; this.source = source; this.date = date;
            confirmed = source != Source.STARTING_TICK;
        }
    }

    public static Seed resolve(LocalDate selectedDate, JsonObject originalRecord,
            JsonObject dayRecordWeight, JsonObject previousRecord, JsonObject cachedMember, LocalDate today) {
        BigDecimal original = validWeight(originalRecord, "weight");
        if (original != null) return new Seed(original, Source.ORIGINAL_RECORD, date(originalRecord));
        BigDecimal day = validWeight(dayRecordWeight, "weight");
        LocalDate dayDate = date(dayRecordWeight);
        if (day != null && selectedDate != null && selectedDate.equals(dayDate))
            return new Seed(day, Source.SELECTED_DAY, dayDate);
        BigDecimal previous = validWeight(previousRecord, "weight");
        LocalDate previousDate = date(previousRecord);
        if (previous != null && selectedDate != null && previousDate != null && previousDate.isBefore(selectedDate))
            return new Seed(previous, Source.PREVIOUS_RECORD, previousDate);
        BigDecimal current = validWeight(cachedMember, "currentWeight");
        if (current != null && selectedDate != null && selectedDate.equals(today))
            return new Seed(current, Source.CACHED_CURRENT, null);
        // A visible ruler origin, not measured data; the owner requires adjustment or confirmation before saving.
        return new Seed(new BigDecimal("70.0"), Source.STARTING_TICK, null);
    }

    public static BigDecimal validWeight(JsonObject object, String key) {
        if (object == null) return null;
        try {
            JsonElement raw = object.get(key);
            if (raw == null || raw.isJsonNull() || !raw.isJsonPrimitive()) return null;
            BigDecimal value = raw.getAsBigDecimal().stripTrailingZeros();
            return value.signum() > 0 && value.compareTo(MAXIMUM) <= 0 && value.scale() <= 2 ? value : null;
        } catch (RuntimeException ignored) { return null; }
    }

    public static LocalDate date(JsonObject record) {
        try { return LocalDate.parse(record.get("date").getAsString()); }
        catch (RuntimeException ignored) { return null; }
    }

    public static String display(BigDecimal weight) {
        BigDecimal value = weight.stripTrailingZeros();
        return value.setScale(Math.max(1, value.scale())).toPlainString();
    }
}
