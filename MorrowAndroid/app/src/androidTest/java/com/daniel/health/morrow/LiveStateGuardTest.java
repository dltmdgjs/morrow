package com.daniel.health.morrow;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.assertEquals;

/** Guard-only tests: no activity, session, gateway, timer, or server is started. */
@RunWith(AndroidJUnit4.class)
public final class LiveStateGuardTest {
    @Test public void creatingRoomPreventsChangingOrClosingTheConversation() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            LiveState state = seededState();
            state.creatingRoom = true;
            state.chatSending = true;
            state.roomId = null;
            Snapshot expected = new Snapshot(state);

            state.newChat();
            expected.assertUnchanged(state);
            state.closeChat();
            expected.assertUnchanged(state);
            state.openChat(99L, "다른 채팅");
            expected.assertUnchanged(state);
        });
    }

    @Test public void pendingAnswerPreventsSendAndRetryWithoutTouchingDraftOrGateway() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            LiveState state = seededState();
            state.pendingUserId = 41L;
            state.roomId = 12L;
            state.chatSending = false;
            state.chatLoading = false;
            state.chatOpen = false;
            Snapshot expected = new Snapshot(state);

            // No gateway is initialized. A missing guard would reach it and fail this test.
            state.sendChat("새로 보내려는 질문");
            expected.assertUnchanged(state);
            state.retryChat(40L);
            expected.assertUnchanged(state);
        });
    }

    private static LiveState seededState() {
        // LiveState creates its Handler on the main thread, but these guard paths never post work.
        LiveState state = new LiveState();
        state.chatOpen = true;
        state.roomTitle = "현재 채팅";
        state.draft = "아직 보내지 않은 초안";
        state.submittedContent = "이전에 보낸 질문";
        state.clientRequestId = "guard-test-request";
        state.chatError = "현재 안내";
        state.pendingUserId = 41L;
        state.nextBeforeId = 40L;
        state.hasMore = true;
        state.pollPaused = true;
        state.scroll[2] = 123;
        JsonObject message = new JsonObject();
        message.addProperty("id", 41L);
        message.addProperty("content", "기존 질문");
        state.messages.add(message);
        return state;
    }

    private static final class Snapshot {
        final Long roomId, pendingUserId, nextBeforeId;
        final String roomTitle, draft, submittedContent, clientRequestId, chatError;
        final boolean chatOpen, chatLoading, chatSending, creatingRoom, hasMore, pollPaused, roomsLoading;
        final int scroll;
        final Integer revision;
        final List<JsonObject> messages;

        Snapshot(LiveState state) {
            roomId = state.roomId; pendingUserId = state.pendingUserId; nextBeforeId = state.nextBeforeId;
            roomTitle = state.roomTitle; draft = state.draft; submittedContent = state.submittedContent;
            clientRequestId = state.clientRequestId; chatError = state.chatError;
            chatOpen = state.chatOpen; chatLoading = state.chatLoading; chatSending = state.chatSending;
            creatingRoom = state.creatingRoom; hasMore = state.hasMore; pollPaused = state.pollPaused;
            roomsLoading = state.roomsLoading; scroll = state.scroll[2]; revision = state.changed.getValue();
            messages = new ArrayList<>();
            for (JsonObject message : state.messages) messages.add(message.deepCopy());
        }

        void assertUnchanged(LiveState state) {
            assertEquals(roomId, state.roomId); assertEquals(pendingUserId, state.pendingUserId);
            assertEquals(nextBeforeId, state.nextBeforeId); assertEquals(roomTitle, state.roomTitle);
            assertEquals(draft, state.draft); assertEquals(submittedContent, state.submittedContent);
            assertEquals(clientRequestId, state.clientRequestId); assertEquals(chatError, state.chatError);
            assertEquals(chatOpen, state.chatOpen); assertEquals(chatLoading, state.chatLoading);
            assertEquals(chatSending, state.chatSending); assertEquals(creatingRoom, state.creatingRoom);
            assertEquals(hasMore, state.hasMore); assertEquals(pollPaused, state.pollPaused);
            assertEquals(roomsLoading, state.roomsLoading); assertEquals(scroll, state.scroll[2]);
            assertEquals(messages, state.messages);
            assertEquals("Guarded actions must not emit a changed screen", revision, state.changed.getValue());
        }
    }
}
