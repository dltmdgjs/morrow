package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import static com.daniel.health.morrow.data.Jsons.*;

/** Independent, optional chat enrichment. Never writes chat failure, draft or sending state. */
public final class ExerciseGuideState {
    public interface Request { void cancel(); }
    public interface Callback { void success(JsonObject value); void failure(); }
    public interface Loader { Request load(long assistantId, Callback callback); }
    private static final int AUTOMATIC_LIMIT = 3, CACHE_LIMIT = 24;
    private final Loader loader;
    private final Runnable changed;
    private final Map<Long, ExerciseGuides> cache = new LinkedHashMap<>();
    private final Map<Long, Flight> requests = new LinkedHashMap<>();
    private int generation;
    private boolean active;
    private BooleanSupplier session = () -> false;
    private List<JsonObject> newest = new ArrayList<>();

    public ExerciseGuideState(Loader loader, Runnable changed) { this.loader = loader; this.changed = changed; }
    public void bindSession(BooleanSupplier validity) { reset(); session = validity; }
    public void setActive(boolean active) {
        this.active = active;
        if (!active) cancelRequests();
    }
    public ExerciseGuides get(long messageId) { return session.getAsBoolean() ? cache.get(messageId) : null; }
    public void reset() { generation++; cancelRequests(); cache.clear(); newest.clear(); }
    public void clear() { active = false; reset(); session = () -> false; }
    private void cancelRequests() {
        List<Flight> pending = new ArrayList<>(requests.values()); requests.clear();
        for (Flight flight : pending) if (flight.request != null) flight.request.cancel();
    }

    /** Called by completed history/reply events and lifecycle resume, never by render/get. */
    public void loadNewest(List<JsonObject> messages) {
        if (!active || !session.getAsBoolean()) return;
        newest = new ArrayList<>(messages);
        int found = 0;
        for (int i = messages.size() - 1; i >= 0 && found < AUTOMATIC_LIMIT; i--) {
            JsonObject message = messages.get(i);
            if (!assistant(message)) continue;
            found++; load(message, false);
        }
    }

    public void retry(JsonObject message) {
        if (!assistant(message)) return;
        ExerciseGuides existing = get(id(message));
        if (existing != null && existing.status == ExerciseGuides.Status.UNAVAILABLE) load(message, true);
    }

    private void load(JsonObject message, boolean retry) {
        long messageId = id(message);
        if (!active || !session.getAsBoolean() || requests.size() >= AUTOMATIC_LIMIT || requests.containsKey(messageId)
                || !retry && cache.containsKey(messageId)) return;
        Flight flight = new Flight(generation, session); requests.put(messageId, flight);
        // Removing an unavailable notice during an explicit retry prevents rapid repeated taps.
        if (retry) { cache.remove(messageId); changed.run(); }
        Request request = loader.load(messageId, new Callback() {
            private boolean current() {
                return active && flight.generation == generation && flight.session.getAsBoolean()
                        && requests.get(messageId) == flight;
            }
            private void finish(ExerciseGuides value) {
                if (!current()) return;
                requests.remove(messageId);
                // Optional transport failures for ordinary conversations stay silent.
                if (value.status == ExerciseGuides.Status.UNAVAILABLE && !exerciseRelated(message))
                    value = ExerciseGuides.parse(noMatch());
                cache.put(messageId, value);
                while (cache.size() > CACHE_LIMIT) cache.remove(cache.keySet().iterator().next());
                if (value.status == ExerciseGuides.Status.READY || value.status == ExerciseGuides.Status.UNAVAILABLE)
                    changed.run();
                // A new reply arriving while three references are loading waits for this slot.
                loadNewest(newest);
            }
            public void success(JsonObject value) { finish(ExerciseGuides.parse(value)); }
            public void failure() { finish(ExerciseGuides.unavailable()); }
        });
        if (requests.get(messageId) == flight) flight.request = request;
        else if (request != null) request.cancel();
    }

    private static boolean assistant(JsonObject message) {
        return message != null && "ASSISTANT".equals(str(message, "role"))
                && id(message) > 0 && !str(message, "content").trim().isEmpty();
    }
    private static boolean exerciseRelated(JsonObject message) {
        return str(message, "content").matches("(?s).*(운동|스쿼트|푸시업|팔굽혀펴기|런지|플랭크|스트레칭|걷기|근력|체력|요가|필라테스).*");
    }
    private static JsonObject noMatch() { JsonObject value = new JsonObject(); value.addProperty("status", "NO_MATCH"); return value; }
    private static final class Flight {
        final int generation; final BooleanSupplier session; Request request;
        Flight(int generation, BooleanSupplier session) { this.generation = generation; this.session = session; }
    }
}
