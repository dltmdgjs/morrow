package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Provider references only. Missing metadata is never replaced with AI-generated numbers or URLs. */
public final class ExerciseGuides {
    public enum Status { READY, NOT_CONFIGURED, UNAVAILABLE, NO_MATCH }
    public static final String SOURCE = "국민체력100";
    public static final String SOURCE_URL = "https://www.data.go.kr/data/15108846/openapi.do";
    public final Status status;
    public final String source, sourceUrl, message;
    public final List<Exercise> exercises;

    private ExerciseGuides(Status status, String message, List<Exercise> exercises) {
        this.status = status; this.message = message; this.source = SOURCE; this.sourceUrl = SOURCE_URL;
        this.exercises = Collections.unmodifiableList(exercises);
    }

    public static ExerciseGuides unavailable() {
        return new ExerciseGuides(Status.UNAVAILABLE, "자세 영상을 잠시 불러오지 못했어요.", Collections.emptyList());
    }

    public static ExerciseGuides parse(JsonObject value) {
        if (value == null) return unavailable();
        final Status status;
        try { status = Status.valueOf(string(value, "status", 32)); }
        catch (RuntimeException invalid) { return unavailable(); }
        List<Exercise> rows = new ArrayList<>();
        if (status == Status.READY && value.has("exercises") && value.get("exercises").isJsonArray()) {
            for (JsonElement row : value.getAsJsonArray("exercises")) {
                if (!row.isJsonObject() || rows.size() >= 4) continue;
                Exercise exercise = Exercise.parse(row.getAsJsonObject());
                if (exercise != null) rows.add(exercise);
            }
        }
        // A ready envelope without a usable public video must not render a misleading empty card.
        return new ExerciseGuides(status == Status.READY && rows.isEmpty() ? Status.NO_MATCH : status,
                status == Status.UNAVAILABLE ? unavailable().message : string(value, "message", 240), rows);
    }

    public static final class Exercise {
        public final String exerciseName, title, description, videoUrl, imageUrl, duration;
        public final String bodyPart, equipment, sets, repetitions, source, sourceUrl;
        private Exercise(JsonObject row, String title, String videoUrl) {
            exerciseName = string(row, "exerciseName", 300); this.title = title; this.videoUrl = videoUrl;
            description = string(row, "description", 4000); imageUrl = url(row, "imageUrl");
            duration = string(row, "duration", 100); bodyPart = string(row, "bodyPart", 300);
            equipment = string(row, "equipment", 300); sets = string(row, "sets", 100);
            repetitions = string(row, "repetitions", 100); source = SOURCE; sourceUrl = SOURCE_URL;
        }
        private static Exercise parse(JsonObject row) {
            String title = string(row, "title", 300);
            if (title.isEmpty()) title = string(row, "exerciseName", 300);
            String video = url(row, "videoUrl");
            return title.isEmpty() || video == null ? null : new Exercise(row, title, video);
        }
    }

    private static String string(JsonObject value, String key, int max) {
        if (!value.has(key) || !value.get(key).isJsonPrimitive()
                || !value.getAsJsonPrimitive(key).isString()) return "";
        String result = value.get(key).getAsString().trim();
        if (result.length() > max) return "";
        return result.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "");
    }

    private static String url(JsonObject value, String key) {
        if (!value.has(key) || !value.get(key).isJsonPrimitive()
                || !value.getAsJsonPrimitive(key).isString()) return null;
        return safePublicUrl(value.get(key).getAsString());
    }

    /** Do not launch file/content/javascript URLs, local hosts, credentials or custom schemes. */
    public static String safePublicUrl(String value) {
        if (value == null || value.isEmpty() || value.length() > 4096
                || value.matches(".*[\\s\\p{Cntrl}].*")) return null;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme(), host = uri.getHost();
            if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
                    || host == null || uri.getRawUserInfo() != null || uri.getPort() != -1
                    && uri.getPort() != 80 && uri.getPort() != 443) return null;
            host = host.toLowerCase(Locale.ROOT);
            // Provider media use DNS names. Reject all IP literals instead of relying on DNS or
            // imperfect IPv4/IPv6 private-range checks while opening a link on the device.
            if (!host.matches("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?") || !host.contains(".")
                    || !host.matches(".*\\.[a-z]{2,63}") || host.matches("[0-9.]+") || host.contains("..") || host.endsWith(".local")
                    || host.endsWith(".localhost") || host.endsWith(".internal")
                    || host.endsWith(".invalid") || host.endsWith(".test") || host.endsWith(".example")
                    || host.endsWith(".onion") || host.endsWith(".localdomain") || host.endsWith(".home.arpa")
                    || host.endsWith(".lan") || host.endsWith(".home")) return null;
            return uri.toASCIIString();
        } catch (Exception invalid) { return null; }
    }
}
