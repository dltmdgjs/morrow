package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Server-owned first-day/streak facts; missing/old/malformed metadata never earns fireworks. */
public final class RecordFeedbackPolicy {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN);
    private RecordFeedbackPolicy() { }

    public static final class Presentation {
        public final String title, subtitle, dailyKey;
        public final boolean celebrate, milestone;
        private Presentation(String title, String subtitle, String dailyKey, boolean celebrate, boolean milestone) {
            this.title = title; this.subtitle = subtitle; this.dailyKey = dailyKey;
            this.celebrate = celebrate; this.milestone = milestone;
        }
        public Presentation withoutCelebration(RecordSaveEvent event, LocalDate today) {
            return confirmation(event, today, "UPDATED".equals(event.operation));
        }
    }

    public static Presentation present(RecordSaveEvent event, LocalDate today) {
        if (event == null || today == null) return null;
        boolean edited = "UPDATED".equals(event.operation);
        JsonObject feedback = event.recordFeedback;
        try {
            if (feedback == null) return confirmation(event, today, edited);
            String kind = string(feedback, "kind");
            LocalDate date = LocalDate.parse(string(feedback, "recordDate"));
            LocalDate serverToday = LocalDate.parse(string(feedback, "today"));
            if (!date.equals(event.recordDate)) return confirmation(event, today, edited);
            if ("UPDATED".equals(kind)) return confirmation(event, today, true);
            if (!"FIRST_DAILY".equals(kind) || edited || !today.equals(serverToday) || !date.equals(today))
                return confirmation(event, today, edited);
            String key = string(feedback, "eventKey");
            if (!key.equals("record-day:" + date)) return confirmation(event, today, edited);
            JsonElement streak = feedback.get("currentStreak");
            if (streak == null || !streak.isJsonPrimitive() || !streak.getAsJsonPrimitive().isNumber())
                return confirmation(event, today, edited);
            int days = streak.getAsBigDecimal().intValueExact();
            if (days < 1 || days > 100_000) return confirmation(event, today, edited);
            JsonElement first = feedback.get("firstEver");
            boolean firstEver = first != null && first.isJsonPrimitive() && first.getAsJsonPrimitive().isBoolean()
                    && first.getAsBoolean() && days == 1;
            String title = firstEver ? "첫 기록을 남겼어요!" : days == 1 ? "오늘 첫 기록을 남겼어요!"
                    : days + "일 연속 기록했어요!";
            return new Presentation(title, days > 1 ? "오늘의 첫 기록을 남겼어요" : "",
                    key, true, days == 7 || days == 30);
        } catch (RuntimeException malformed) { return confirmation(event, today, edited); }
    }

    private static Presentation confirmation(RecordSaveEvent event, LocalDate today, boolean edited) {
        String prefix = event.recordDate.equals(today) ? "기록을 " : DAY.format(event.recordDate) + " 기록을 ";
        return new Presentation(prefix + (edited ? "수정했어요" : "저장했어요"), "", "", false, false);
    }

    private static String string(JsonObject value, String field) {
        JsonElement part = value.get(field);
        if (part == null || !part.isJsonPrimitive() || !part.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Invalid feedback");
        return part.getAsString();
    }
}
