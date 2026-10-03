package com.daniel.health.morrow.data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Explicit demonstration data, independent of the existing app, remote DTOs and accounts.
 * Changes live in memory only; a new journal restores the sample instead of loading user data.
 * Serialization is provided only for optional Android activity-state restoration.
 */
public final class DemoJournal implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Type { MEAL, ACTIVITY, WEIGHT }

    /** An immutable sample record. IDs are unique within this journal until resetDemo(). */
    public static final class Entry implements Serializable {
        private static final long serialVersionUID = 1L;

        public final long id;
        public final Type type;
        public final String label;
        public final String detail;
        public final LocalDate date;
        public final LocalTime time;
        public final double number;

        private Entry(long id, Type type, String label, double number,
                      LocalDate date, LocalTime time) {
            this.id = id;
            this.type = type;
            this.label = label;
            this.number = number;
            this.date = date;
            this.time = time;
            String amount = BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
            this.detail = amount + (type == Type.MEAL ? " kcal"
                    : type == Type.ACTIVITY ? "분" : "kg");
        }
    }

    private final LocalDate demoDate;
    private final List<Entry> records = new ArrayList<>();
    private long nextId;

    public DemoJournal(LocalDate today) {
        demoDate = Objects.requireNonNull(today, "today");
        resetDemo();
    }

    /** Restores the same sample date and values; no storage or network is accessed. */
    public void resetDemo() {
        records.clear();
        nextId = 1L;
        append(Type.WEIGHT, "아침 체중", 71.5, demoDate, LocalTime.of(7, 40));
        append(Type.MEAL, "통밀 토스트와 달걀", 480, demoDate, LocalTime.of(8, 30));
        append(Type.MEAL, "든든한 한식 점심", 860, demoDate, LocalTime.of(12, 15));
        append(Type.ACTIVITY, "가벼운 산책", 35, demoDate, LocalTime.of(18, 20));
        append(Type.WEIGHT, "아침 체중", 72.1, demoDate.minusDays(6), LocalTime.of(7, 40));
        append(Type.WEIGHT, "아침 체중", 72.0, demoDate.minusDays(5), LocalTime.of(7, 40));
        // Four days ago intentionally has no record; a chart must keep that gap visible.
        append(Type.WEIGHT, "아침 체중", 71.8, demoDate.minusDays(3), LocalTime.of(7, 40));
        append(Type.WEIGHT, "아침 체중", 71.9, demoDate.minusDays(2), LocalTime.of(7, 40));
        append(Type.WEIGHT, "아침 체중", 71.6, demoDate.minusDays(1), LocalTime.of(7, 40));
    }

    /** Returns an immutable, chronological snapshot of records for exactly one day. */
    public List<Entry> entries(LocalDate date) {
        Objects.requireNonNull(date, "date");
        List<Entry> result = new ArrayList<>();
        for (Entry entry : records) {
            if (entry.date.equals(date)) result.add(entry);
        }
        result.sort(Comparator.comparing((Entry entry) -> entry.time)
                .thenComparingLong(entry -> entry.id));
        return Collections.unmodifiableList(result);
    }

    public int getCalories(LocalDate date) {
        return total(Type.MEAL, date);
    }

    public int getActivityMinutes(LocalDate date) {
        return total(Type.ACTIVITY, date);
    }

    /**
     * Returns the last recorded weight on or before date, or null if none is available.
     * For daily charts use entries(date) instead, so missing days are not interpolated.
     */
    public Double latestWeight(LocalDate date) {
        Objects.requireNonNull(date, "date");
        Entry latest = null;
        Comparator<Entry> order = Comparator.comparing((Entry entry) -> entry.date)
                .thenComparing(entry -> entry.time).thenComparingLong(entry -> entry.id);
        for (Entry entry : records) {
            if (entry.type == Type.WEIGHT && !entry.date.isAfter(date)
                    && (latest == null || order.compare(entry, latest) > 0)) {
                latest = entry;
            }
        }
        return latest == null ? null : latest.number;
    }

    /** Adds a sample only. number means kcal, minutes, or kg according to type. */
    public Entry add(Type type, String label, double number, LocalDate date) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(date, "date");
        if (label == null || label.isBlank()) {
            throw new IllegalArgumentException("기록 이름을 입력해 주세요.");
        }
        if (!Double.isFinite(number) || number <= 0) {
            throw new IllegalArgumentException("0보다 큰 숫자를 입력해 주세요.");
        }
        if (type == Type.WEIGHT && number > 250) {
            throw new IllegalArgumentException("체중은 250kg 이하로 입력해 주세요.");
        }
        return append(type, label.strip(), number, date, LocalTime.now());
    }

    public boolean remove(long id) {
        return records.removeIf(entry -> entry.id == id);
    }

    private Entry append(Type type, String label, double number, LocalDate date, LocalTime time) {
        Entry entry = new Entry(nextId++, type, label, number, date, time);
        records.add(entry);
        return entry;
    }

    private int total(Type type, LocalDate date) {
        Objects.requireNonNull(date, "date");
        double total = 0;
        for (Entry entry : records) {
            if (entry.type == type && entry.date.equals(date)) total += entry.number;
        }
        // Protect the UI from overflow even when a prototype receives unrealistic input.
        return (int) Math.min(Integer.MAX_VALUE, Math.round(total));
    }
}
