package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ExerciseGuideStateTest {
    @Test public void historyLoadsOnlyThreeNewestAssistantMessagesAndRepeatedReadsNeverRefetch() {
        Fixture fixture = new Fixture(); List<JsonObject> messages = new ArrayList<>();
        for (int i = 1; i <= 8; i++) messages.add(message(i, "ASSISTANT", "운동 추천"));
        messages.add(message(9, "USER", "질문")); fixture.state.loadNewest(messages);
        assertEquals(Arrays.asList(8L, 7L, 6L), new ArrayList<>(fixture.callbacks.keySet()));
        for (ExerciseGuideState.Callback callback : fixture.callbacks.values()) callback.success(status("NO_MATCH"));
        for (int i = 0; i < 10; i++) { fixture.state.get(8); fixture.state.loadNewest(messages); }
        assertEquals(3, fixture.calls.get()); assertEquals(0, fixture.changes.get());
    }
    @Test public void failureIsSeparateAndRetryRequiresAnExplicitTap() {
        Fixture fixture = new Fixture(); JsonObject message = message(3, "ASSISTANT", "스쿼트 운동을 추천해요.");
        fixture.state.loadNewest(Arrays.asList(message)); fixture.callbacks.get(3L).failure();
        assertEquals(ExerciseGuides.Status.UNAVAILABLE, fixture.state.get(3).status);
        fixture.state.loadNewest(Arrays.asList(message)); assertEquals(1, fixture.calls.get());
        fixture.state.retry(message); fixture.state.retry(message); assertEquals(2, fixture.calls.get());
        fixture.callbacks.get(3L).success(ready()); assertEquals(ExerciseGuides.Status.READY, fixture.state.get(3).status);
        fixture.state.retry(message); assertEquals(2, fixture.calls.get());
    }
    @Test public void rapidNewRepliesKeepAtMostThreeRequestsAndQueueTheNewestReply() {
        Fixture fixture = new Fixture(); List<JsonObject> messages = new ArrayList<>();
        for (int i = 1; i <= 3; i++) messages.add(message(i, "ASSISTANT", "운동 추천"));
        fixture.state.loadNewest(messages); messages.add(message(4, "ASSISTANT", "운동 추천"));
        fixture.state.loadNewest(messages); assertEquals(3, fixture.calls.get());
        fixture.callbacks.get(3L).success(status("NO_MATCH")); assertEquals(4, fixture.calls.get());
        assertNotNull(fixture.callbacks.get(4L));
    }
    @Test public void ordinaryConversationsStaySilentWhenOptionalReferencesFail() {
        Fixture fixture = new Fixture(); fixture.state.loadNewest(Arrays.asList(message(3, "ASSISTANT", "좋은 하루 보내세요.")));
        fixture.callbacks.get(3L).failure(); assertEquals(ExerciseGuides.Status.NO_MATCH, fixture.state.get(3).status);
        assertEquals(0, fixture.changes.get());
    }
    @Test public void roomChangeCancelsAndDiscardsDelayedResults() {
        Fixture fixture = new Fixture(); fixture.state.loadNewest(Arrays.asList(message(3, "ASSISTANT", "운동 추천")));
        ExerciseGuideState.Callback delayed = fixture.callbacks.get(3L); fixture.state.reset(); delayed.success(ready());
        assertEquals(1, fixture.cancelled.get()); assertNull(fixture.state.get(3)); assertEquals(0, fixture.changes.get());
    }
    @Test public void lifecycleStopCancelsAndSameAccountReplacementCannotDisplayOldData() {
        Fixture fixture = new Fixture(); JsonObject message = message(3, "ASSISTANT", "운동 추천");
        fixture.state.loadNewest(Arrays.asList(message)); ExerciseGuideState.Callback stale = fixture.callbacks.get(3L);
        fixture.state.setActive(false); stale.success(ready()); assertNull(fixture.state.get(3));
        assertEquals(1, fixture.cancelled.get()); fixture.state.setActive(true); fixture.state.loadNewest(Arrays.asList(message));
        assertEquals(2, fixture.calls.get()); fixture.valid.set(false); fixture.callbacks.get(3L).success(ready());
        assertNull(fixture.state.get(3)); fixture.state.bindSession(() -> true); fixture.state.loadNewest(Arrays.asList(message));
        fixture.callbacks.get(3L).success(ready()); assertNotNull(fixture.state.get(3));
        fixture.state.clear(); assertNull(fixture.state.get(3));
    }
    @Test public void synchronousCallbacksAreSafeAndCompletedCallsDoNotBecomeInflight() {
        AtomicInteger calls = new AtomicInteger(), cancellations = new AtomicInteger();
        ExerciseGuideState state = new ExerciseGuideState((id, callback) -> {
            calls.incrementAndGet(); callback.success(ready()); return cancellations::incrementAndGet;
        }, () -> { }); state.bindSession(() -> true); state.setActive(true);
        List<JsonObject> messages = Arrays.asList(message(1, "ASSISTANT", "운동"));
        state.loadNewest(messages); state.loadNewest(messages); state.setActive(false);
        assertEquals(1, calls.get()); assertEquals(1, cancellations.get()); assertNotNull(state.get(1));
    }
    private static JsonObject message(long id, String role, String content) {
        JsonObject value = new JsonObject(); value.addProperty("id", id); value.addProperty("role", role); value.addProperty("content", content); return value;
    }
    private static JsonObject status(String status) { JsonObject value = new JsonObject(); value.addProperty("status", status); return value; }
    private static JsonObject ready() { return JsonParser.parseString("{\"status\":\"READY\",\"exercises\":[{\"title\":\"스쿼트\",\"videoUrl\":\"https://media.kspo.or.kr/fixture.mp4\"}]}").getAsJsonObject(); }
    private static final class Fixture {
        final Map<Long, ExerciseGuideState.Callback> callbacks = new LinkedHashMap<>();
        final AtomicInteger calls = new AtomicInteger(), cancelled = new AtomicInteger(), changes = new AtomicInteger();
        final AtomicBoolean valid = new AtomicBoolean(true);
        final ExerciseGuideState state = new ExerciseGuideState((id, callback) -> {
            calls.incrementAndGet(); callbacks.put(id, callback); return cancelled::incrementAndGet;
        }, changes::incrementAndGet);
        Fixture() { state.bindSession(valid::get); state.setActive(true); }
    }
}
