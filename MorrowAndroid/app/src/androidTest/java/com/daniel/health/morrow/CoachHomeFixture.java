package com.daniel.health.morrow;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;

/** Synthetic coach/room responses; other read-only home data delegates to the mission fixture. */
final class CoachHomeFixture extends Dispatcher {
    static final String FIRST_TITLE = "합성 첫 대화";
    static final String SECOND_TITLE = "합성 두 번째 대화";
    static final String OLDER_TITLE = "합성 이전 대화";
    final MissionCollectionFixture missions = new MissionCollectionFixture();
    final AtomicInteger listGets = new AtomicInteger(), firstPageGets = new AtomicInteger(), moreGets = new AtomicInteger();
    final AtomicInteger historyGets = new AtomicInteger(), legacyHistoryGets = new AtomicInteger(), deletes = new AtomicInteger();
    final AtomicInteger roomCreates = new AtomicInteger(), messagePosts = new AtomicInteger(), unexpectedChatWrites = new AtomicInteger();
    final AtomicInteger nextListFailure = new AtomicInteger();
    final Set<Long> deleted = ConcurrentHashMap.newKeySet();
    private final AtomicReference<Gate> nextFirstPageGate = new AtomicReference<>(), nextDeleteGate = new AtomicReference<>();
    private final CopyOnWriteArrayList<Gate> gates = new CopyOnWriteArrayList<>();
    volatile boolean empty, manyRooms;
    volatile long lastHistoryRoom, lastDeletedRoom;
    volatile String lastBeforeId;

    @Override public MockResponse dispatch(RecordedRequest request) {
        String path = request.getPath().split("\\?")[0];
        String method = request.getMethod();
        if (path.equals("/api/members/17/workout-plans") && "GET".equals(method)) {
            JsonObject empty = new JsonObject(); empty.addProperty("date", missions.day.get().toString());
            empty.add("plans", new JsonArray()); return json(empty);
        }
        if (path.equals("/api/members/17/chat/rooms")) {
            if ("GET".equals(method)) {
                listGets.incrementAndGet();
                String before = request.getRequestUrl().queryParameter("beforeId");
                lastBeforeId = before;
                if (before == null) firstPageGets.incrementAndGet(); else moreGets.incrementAndGet();
                if (before == null && !await(nextFirstPageGate.getAndSet(null))) return error(503);
                int failure = nextListFailure.getAndSet(0);
                return failure == 0 ? json(rooms(before)) : error(failure);
            }
            if ("POST".equals(method)) {
                roomCreates.incrementAndGet();
                return json(room(901L, "합성 새 대화")).setResponseCode(201);
            }
        }
        if (path.startsWith("/api/members/17/chat/rooms/")) {
            String[] segments = path.split("/");
            long id = Long.parseLong(segments[6]);
            if (segments.length == 7 && "DELETE".equals(method)) {
                deletes.incrementAndGet(); lastDeletedRoom = id; deleted.add(id);
                if (!await(nextDeleteGate.getAndSet(null))) return error(503);
                return new MockResponse().setResponseCode(204);
            }
            if (segments.length == 8 && "messages".equals(segments[7]) && "GET".equals(method)) {
                historyGets.incrementAndGet(); lastHistoryRoom = id;
                return json(messages(id));
            }
            if ("POST".equals(method)) { messagePosts.incrementAndGet(); return error(400); }
        }
        if (path.equals("/api/members/17/chat/messages") && "GET".equals(method)) {
            legacyHistoryGets.incrementAndGet(); return json(messages(0));
        }
        if (path.contains("/chat/") && !"GET".equals(method)) {
            unexpectedChatWrites.incrementAndGet(); return error(400);
        }
        return missions.dispatch(request);
    }

    private JsonObject rooms(String before) {
        JsonObject response = new JsonObject(); JsonArray rows = new JsonArray();
        if (!empty) {
            if (manyRooms) {
                for (long id = 201; id <= 230; id++) add(rows, id, "합성 대화 " + (id - 200));
            } else if (before == null) {
                add(rows, 201L, FIRST_TITLE); add(rows, 202L, SECOND_TITLE);
            } else {
                // Deliberate overlap proves append/deduplication preserves the first page.
                add(rows, 202L, SECOND_TITLE); add(rows, 203L, OLDER_TITLE);
            }
        }
        response.add("rooms", rows);
        boolean more = !empty && !manyRooms && before == null;
        response.addProperty("hasMore", more);
        if (more) response.addProperty("nextBeforeId", 202L); else response.add("nextBeforeId", JsonNull.INSTANCE);
        return response;
    }
    private void add(JsonArray rows, long id, String title) { if (!deleted.contains(id)) rows.add(room(id, title)); }
    Gate holdNextFirstPage() { return hold(nextFirstPageGate); }
    Gate holdNextDelete() { return hold(nextDeleteGate); }
    void releaseAll() { for (Gate gate : gates) gate.release(); }
    private Gate hold(AtomicReference<Gate> slot) {
        Gate gate = new Gate();
        if (!slot.compareAndSet(null, gate)) throw new IllegalStateException("Fixture gate already installed");
        gates.add(gate); return gate;
    }
    private static boolean await(Gate gate) {
        if (gate == null) return true;
        gate.started.countDown();
        try { return gate.released.await(45, TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
    }
    static final class Gate {
        private final CountDownLatch started = new CountDownLatch(1), released = new CountDownLatch(1);
        boolean isStarted() { return started.getCount() == 0; }
        void release() { released.countDown(); }
    }
    private static JsonObject room(long id, String title) {
        JsonObject room = new JsonObject(); room.addProperty("id", id); room.addProperty("title", title);
        room.addProperty("updatedAt", "2026-10-09T03:00:00Z"); return room;
    }
    private static JsonObject messages(long id) {
        JsonObject response = new JsonObject(); JsonArray rows = new JsonArray();
        JsonObject user = new JsonObject(); user.addProperty("id", id * 10 + 1); user.addProperty("role", "USER");
        user.addProperty("content", "합성 질문 " + id); user.addProperty("responseStatus", "COMPLETED");
        user.addProperty("createdAt", "2026-10-09T03:00:00Z"); rows.add(user);
        JsonObject assistant = new JsonObject(); assistant.addProperty("id", id * 10 + 2); assistant.addProperty("role", "ASSISTANT");
        assistant.addProperty("content", "합성 답변 " + id); assistant.addProperty("createdAt", "2026-10-09T03:00:01Z"); rows.add(assistant);
        response.add("messages", rows); response.addProperty("hasMore", false); response.add("nextBeforeId", JsonNull.INSTANCE); return response;
    }
    private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
    private static MockResponse error(int status) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
            .setBody("{\"message\":\"합성 채팅 목록 오류\"}"); }
}
