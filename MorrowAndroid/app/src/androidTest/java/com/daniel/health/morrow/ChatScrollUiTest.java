package com.daniel.health.morrow;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.widget.ScrollView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real conversation scrolling with long synthetic histories and a disposable in-memory account. */
@RunWith(AndroidJUnit4.class)
public final class ChatScrollUiTest {
    private static final int HISTORY_COUNT = 24;
    private static final long ANCHOR_ID = 1009;
    private CoachHomeFixture home;
    private ScrollChatFixture chat;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;

    @Before public void installOnlyTheE2eLoopbackFixture() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // Isolation is checked before replacing the singleton or launching any activity.
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        home = new CoachHomeFixture();
        chat = new ScrollChatFixture(home);
        server = new MockWebServer();
        server.setDispatcher(chat);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(memory::install);
    }

    @After public void releaseOnlyTheFixtureAndRestoreThePreviousGateway() throws Exception {
        if (chat != null) chat.releaseSend();
        if (home != null) home.releaseAll();
        try { if (scenario != null) scenario.close(); }
        finally {
            try { onMain(() -> { if (memory != null) memory.discard(); }); }
            finally { if (server != null) server.shutdown(); }
        }
    }

    @Test public void jumpButtonAppearsAwayFromBottomHidesNearBottomAndReturnsToLatestMessage() {
        openRoom(201);
        assertJumpVisible(false);

        scrollToOlderContent();
        assertJumpVisible(true);
        onView(tag("chat-jump-bottom")).check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            View button = root(activity).findViewWithTag("chat-jump-bottom");
            assertNotNull(button);
            int touchTarget = dp(activity, 48);
            assertTrue("The compact arrow must retain a 48dp touch target", button.getWidth() >= touchTarget && button.getHeight() >= touchTarget);
        });

        // Small bottom distance is not older-history browsing and should not show an arrow.
        scenario.onActivity(activity -> {
            ScrollView scroll = chatScroll(activity);
            scroll.scrollTo(0, maxScroll(scroll) - dp(activity, 24));
        });
        awaitUi(ui -> ui.distanceFromBottom > 0 && !ui.jumpVisible);
        scrollToOlderContent();
        onView(tag("chat-jump-bottom")).perform(click());
        awaitBottom();
        assertJumpVisible(false);
        onView(withText(ScrollChatFixture.title(201, 1024))).check(matches(isDisplayed()));
        assertNoUnexpectedMutation();
        assertEquals(1, chat.historyGets.get());
        assertEquals(0, chat.posts.get());
    }

    @Test public void heldLongReplyAlignsItsQuestionAndShowsAnswerBeginningEvenWhenReadingOlderMessages() {
        openRoom(201);
        chat.replyContent = ScrollChatFixture.longReply();
        onView(withContentDescription("코치 메시지")).perform(replaceText("스크롤 회귀 검증용 합성 질문"));
        onView(withContentDescription("메시지 보내기")).perform(click());
        awaitState(state -> state.chatSending && chat.sendStarted.getCount() == 0);
        scrollToOlderContent();
        int readingY = scrollY();
        assertJumpVisible(true);

        chat.releaseSend();
        awaitState(state -> !state.chatSending && state.messages.size() == HISTORY_COUNT + 2 && state.draft.isEmpty());
        awaitQuestionNearTop(2001);
        awaitUi(ui -> ui.jumpVisible && ui.distanceFromBottom > ui.viewportHeight
                && ui.messageTop(2002) > ui.messageBottom(2001) && ui.messageTop(2002) < ui.viewportHeight);
        assertTrue("The reply must leave the older reading position", scrollY() > readingY);
        onView(withText(ScrollChatFixture.REPLY_START)).check(matches(isDisplayed()));
        onView(withText(ScrollChatFixture.REPLY_SECOND_LINE)).check(matches(isDisplayed()));

        int questionTop = messageScreenTop(2001);
        int replyY = scrollY();
        View[] answerBeforeRender = new View[1];
        scenario.onActivity(activity -> {
            answerBeforeRender[0] = root(activity).findViewWithTag("chat-answer-2002");
            assertNotNull(answerBeforeRender[0]);
            LiveState state = state(activity);
            for (int index = 0; index < 4; index++) state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        scenario.onActivity(activity -> assertSame("Ordinary data refresh must reuse the native answer/media view",
                answerBeforeRender[0], root(activity).findViewWithTag("chat-answer-2002")));
        assertEquals("Ordinary renders must preserve the new question's reading position", replyY, scrollY());
        assertEquals(questionTop, messageScreenTop(2001));
        assertJumpVisible(true);

        // Only the explicit down arrow moves from the start of a long answer to its end.
        onView(tag("chat-jump-bottom")).perform(click());
        awaitBottom();
        onView(withText(ScrollChatFixture.REPLY_END)).check(matches(isDisplayed()));
        assertJumpVisible(false);
        assertEquals(1, chat.posts.get());
        assertEquals(0, home.roomCreates.get());
        assertNoUnexpectedMutation();
    }

    @Test public void structuredReplyKeepsItsQuestionAtTopAcrossSubsequentRenders() {
        openRoom(201);
        chat.replyPresentation=JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"NUTRIENT_PROGRESS\",\"title\":\"섭취 기록\",\"startDate\":\"2026-10-09\",\"endDate\":\"2026-10-09\",\"consumed\":{\"calories\":1200,\"carbohydrate\":125,\"protein\":60,\"fat\":35},\"targets\":{\"calories\":2000,\"carbohydrate\":250,\"protein\":100,\"fat\":66.7},\"points\":[],\"meals\":[]}]} ").getAsJsonObject();
        onView(withContentDescription("코치 메시지")).perform(replaceText("영양 그래픽 합성 질문"));
        onView(withContentDescription("메시지 보내기")).perform(click());
        awaitState(state -> state.chatSending && chat.sendStarted.getCount()==0);
        chat.releaseSend();
        awaitState(state -> !state.chatSending && state.messages.size()==HISTORY_COUNT+2);
        awaitQuestionNearTop(2001);
        onView(tag("chat-presentation")).check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            assertNotNull(root(activity).findViewWithTag("chat-macros"));
            state(activity).changed.setValue(state(activity).changed.getValue()+1);
        });
        idle();awaitQuestionNearTop(2001);
        onView(tag("chat-presentation")).check(matches(isDisplayed()));
        assertEquals(1,chat.posts.get());assertNoUnexpectedMutation();
    }

    @Test public void firstShortReplyInBrandNewChatAlignsQuestionWithBreathingRoom() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        awaitState(state -> !state.loading && state.missionCollection != null && !state.missionBusy);
        onView(tag("nav-coach")).perform(click());
        onView(tag("coach-new-chat-button")).perform(scrollTo(), click());
        awaitState(state -> state.chatOpen && state.roomId == null && state.messages.isEmpty());
        onView(withContentDescription("코치 메시지")).perform(replaceText("합성 첫 질문"));
        onView(withContentDescription("메시지 보내기")).perform(click());
        awaitState(state -> state.chatSending && state.messages.isEmpty() && chat.sendStarted.getCount() == 0);

        chat.releaseSend();
        awaitState(state -> !state.chatSending && Long.valueOf(901).equals(state.roomId)
                && state.messages.size() == 2 && state.draft.isEmpty());
        awaitQuestionNearTop(2001);
        awaitUi(ui -> ui.messageTop(2002) > ui.messageBottom(2001) && ui.messageBottom(2002) <= ui.viewportHeight);
        onView(withText("합성 첫 질문")).check(matches(isDisplayed()));
        onView(withText(ScrollChatFixture.SHORT_REPLY)).check(matches(isDisplayed()));

        // Even when the complete exchange is shorter than the viewport, a re-render must
        // retain the question's top position instead of removing its trailing breathing room.
        int questionTop = messageScreenTop(2001);
        scenario.onActivity(activity -> state(activity).changed.setValue(state(activity).changed.getValue() + 1));
        idle();
        awaitQuestionNearTop(2001);
        assertEquals(questionTop, messageScreenTop(2001));
        assertEquals(1, chat.posts.get());
        assertEquals(1, home.roomCreates.get());
        assertEquals(0, chat.historyGets.get());
        assertNoUnexpectedMutation();
    }

    @Test public void retriedOlderQuestionUsesReturnedUserPairInsteadOfLatestPrecedingUser() {
        openRoom(201);
        chat.replyContent = ScrollChatFixture.longReply();
        scenario.onActivity(activity -> state(activity).retryChat(ANCHOR_ID));
        awaitState(state -> state.chatSending && chat.sendStarted.getCount() == 0);

        chat.releaseSend();
        awaitState(state -> !state.chatSending && state.messages.size() == HISTORY_COUNT + 1
                && state.messages.get(HISTORY_COUNT).get("id").getAsLong() == 2002);
        awaitQuestionNearTop(ANCHOR_ID);
        awaitUi(ui -> ui.jumpVisible && ui.messageTop(1023) > ui.viewportHeight);
        scenario.onActivity(activity -> {
            JsonObject reply = state(activity).messages.get(HISTORY_COUNT);
            assertEquals("The response's returned user must be retained as local pairing metadata",
                    ANCHOR_ID, reply.get("replyToUserMessageId").getAsLong());
        });
        assertEquals(1, chat.retries.get());
        assertEquals(0, chat.posts.get());
        assertEquals(0, home.roomCreates.get());
        assertNoUnexpectedMutation();
    }

    @Test public void unchangedRendersAndHistoryRefreshPreserveOlderReadingPosition() {
        openRoom(201);
        readAnchor();
        int y = scrollY();
        int screenTop = messageScreenTop(ANCHOR_ID);

        scenario.onActivity(activity -> {
            LiveState state = state(activity);
            for (int index = 0; index < 4; index++) state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        assertEquals("An unrelated render must keep the current scroll position", y, scrollY());
        assertEquals(screenTop, messageScreenTop(ANCHOR_ID));
        assertJumpVisible(true);

        scenario.onActivity(activity -> state(activity).loadChat(false));
        awaitState(state -> !state.chatLoading && chat.historyGets.get() == 2 && state.messages.size() == HISTORY_COUNT);
        awaitUi(ui -> ui.scrollY == y && ui.jumpVisible);
        assertEquals("Refreshing identical messages must keep the visible message in place", screenTop, messageScreenTop(ANCHOR_ID));
        assertEquals(0, chat.posts.get());
        assertNoUnexpectedMutation();
    }

    @Test public void olderPaginationPreservesTheVisibleMessageAndDoesNotTreatPrependAsAReply() {
        openRoom(201);
        readAnchor();
        int screenTop = messageScreenTop(ANCHOR_ID);
        int beforeY = scrollY();
        scenario.onActivity(activity -> state(activity).loadChat(true));
        awaitState(state -> !state.chatLoading && state.messages.size() == HISTORY_COUNT + 20 && !state.hasMore);
        awaitUi(ui -> ui.jumpVisible && ui.distanceFromBottom > ui.viewportHeight);

        assertTrue("Prepending older content must compensate its height instead of jumping to the bottom", scrollY() > beforeY);
        assertEquals("The same reading anchor must retain its screen offset after prepend", screenTop, messageScreenTop(ANCHOR_ID));
        assertEquals("1001", chat.lastBeforeId);
        assertEquals(1, chat.olderGets.get());
        assertEquals(2, chat.historyGets.get());
        assertEquals(0, chat.posts.get());
        assertNoUnexpectedMutation();
    }

    @Test public void changedAssistantIdAndOverlappingRoomHistoryUseIdentityInsteadOfMessageCount() {
        openRoom(201);
        scrollToOlderContent();
        chat.replaceNewestAssistant = true;
        scenario.onActivity(activity -> state(activity).loadChat(false));
        awaitState(state -> !state.chatLoading && state.messages.size() == HISTORY_COUNT
                && state.messages.get(HISTORY_COUNT - 1).get("id").getAsLong() == 1124);
        awaitQuestionNearTop(1023);
        awaitUi(ui -> ui.jumpVisible && ui.distanceFromBottom > ui.viewportHeight);
        onView(withText(ScrollChatFixture.title(201, 1124))).check(matches(isDisplayed()));
        onView(tag("chat-jump-bottom")).perform(click());
        awaitBottom();
        assertJumpVisible(false);
        onView(withText(ScrollChatFixture.REPLY_END)).check(matches(isDisplayed()));

        // Reset to the original IDs, then switch to a different room with exactly those IDs/count.
        chat.replaceNewestAssistant = false;
        scenario.onActivity(activity -> state(activity).loadChat(false));
        awaitState(state -> !state.chatLoading && state.messages.get(HISTORY_COUNT - 1).get("id").getAsLong() == 1024);
        scrollToOlderContent();
        onView(withContentDescription("코치로 돌아가기")).perform(click());
        awaitState(state -> !state.chatOpen && !state.roomsLoading);
        openRoomList();
        onView(tag("chat-room-open-202")).inRoot(isDialog()).perform(scrollTo(), click());
        awaitState(state -> Long.valueOf(202).equals(state.roomId) && !state.chatLoading && state.messages.size() == HISTORY_COUNT);
        awaitBottom();
        assertJumpVisible(false);
        onView(withText(ScrollChatFixture.title(202, 1024))).check(matches(isDisplayed()));
        assertEquals(0, chat.posts.get());
        assertNoUnexpectedMutation();
    }

    private void openRoom(long room) {
        scenario = ActivityScenario.launch(LiveActivity.class);
        awaitState(state -> !state.loading && state.missionCollection != null && !state.missionBusy);
        onView(tag("nav-coach")).perform(click());
        openRoomList();
        onView(tag("chat-room-open-" + room)).inRoot(isDialog()).perform(scrollTo(), click());
        awaitState(state -> state.chatOpen && Long.valueOf(room).equals(state.roomId) && !state.chatLoading && state.messages.size() == HISTORY_COUNT);
        awaitBottom();
    }

    private void openRoomList() {
        onView(tag("coach-chat-list-button")).perform(scrollTo(), click());
        awaitState(state -> !state.roomsLoading && state.rooms.size() == 2);
    }

    private void readAnchor() {
        onView(tag("chat-message-" + ANCHOR_ID)).perform(scrollTo());
        awaitUi(ui -> ui.jumpVisible && ui.scrollY > 0 && ui.distanceFromBottom > ui.viewportHeight);
        assertTrue("The reading anchor must be visible", messageScreenTop(ANCHOR_ID) >= 0);
    }

    private void scrollToOlderContent() {
        scenario.onActivity(activity -> {
            ScrollView scroll = chatScroll(activity);
            assertTrue("The synthetic history must genuinely scroll", maxScroll(scroll) > scroll.getHeight());
            scroll.scrollTo(0, maxScroll(scroll) / 3);
        });
        awaitUi(ui -> ui.jumpVisible && ui.distanceFromBottom > ui.viewportHeight);
    }

    private int scrollY() {
        AtomicInteger value = new AtomicInteger();
        scenario.onActivity(activity -> value.set(chatScroll(activity).getScrollY()));
        return value.get();
    }

    private int messageScreenTop(long id) {
        AtomicInteger value = new AtomicInteger();
        scenario.onActivity(activity -> {
            View message = root(activity).findViewWithTag("chat-message-" + id);
            assertNotNull("The reading anchor must still exist after rendering", message);
            int[] location = new int[2];
            message.getLocationOnScreen(location);
            value.set(location[1]);
        });
        return value.get();
    }

    private void assertJumpVisible(boolean visible) { awaitUi(ui -> ui.jumpVisible == visible); }
    private void awaitQuestionNearTop(long id) {
        awaitUi(ui -> ui.viewportHeight > 0 && Math.abs(ui.messageTop(id) - ui.questionOffset) <= 2);
    }
    private void awaitBottom() { awaitUi(ui -> ui.viewportHeight > 0 && ui.maxScroll > ui.viewportHeight && ui.distanceFromBottom <= 2 && !ui.jumpVisible); }

    private void assertNoUnexpectedMutation() {
        assertEquals(0, home.messagePosts.get());
        assertEquals(0, home.unexpectedChatWrites.get());
        assertEquals(0, home.deletes.get());
        assertEquals(0, home.missions.recordWrites.get());
        assertEquals(0, home.missions.completes.get());
        assertEquals(0, home.missions.legacyCalls.get());
    }

    private void awaitState(Predicate<LiveState> expected) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        AtomicBoolean matched = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> matched.set(expected.test(state(activity))));
            if (matched.get()) { idle(); return; }
            SystemClock.sleep(30);
        }
        fail("Synthetic chat did not reach its expected state");
    }

    private void awaitUi(Predicate<ScrollSnapshot> expected) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean matched = new AtomicBoolean();
        ScrollSnapshot[] latest = new ScrollSnapshot[1];
        while (SystemClock.uptimeMillis() < deadline) {
            // Views and LiveState are always inspected on the activity's main thread.
            scenario.onActivity(activity -> {
                View found = root(activity).findViewWithTag("chat-scroll");
                if (!(found instanceof ScrollView)) return;
                ScrollView scroll = (ScrollView) found;
                View jump = root(activity).findViewWithTag("chat-jump-bottom");
                latest[0] = new ScrollSnapshot(scroll, jump);
                matched.set(expected.test(latest[0]));
            });
            if (matched.get()) { idle(); return; }
            SystemClock.sleep(30);
        }
        fail("Chat scrolling did not reach its expected state: " + latest[0]);
    }

    private static ScrollView chatScroll(LiveActivity activity) {
        View found = root(activity).findViewWithTag("chat-scroll");
        assertTrue("The active conversation must expose its actual ScrollView", found instanceof ScrollView);
        return (ScrollView) found;
    }
    private static int maxScroll(ScrollView scroll) {
        return scroll.getChildCount() == 0 ? 0 : Math.max(0, scroll.getChildAt(0).getHeight() - scroll.getHeight() + scroll.getPaddingTop() + scroll.getPaddingBottom());
    }
    private static int dp(LiveActivity activity, int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    private static org.hamcrest.Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static final class ScrollSnapshot {
        final int scrollY, maxScroll, viewportHeight, distanceFromBottom, questionOffset;
        final boolean jumpVisible;
        final Map<Long, Integer> messageTops = new HashMap<>(), messageBottoms = new HashMap<>();
        ScrollSnapshot(ScrollView scroll, View jump) {
            scrollY = scroll.getScrollY();
            maxScroll = maxScroll(scroll);
            viewportHeight = scroll.getHeight();
            distanceFromBottom = maxScroll - scrollY;
            jumpVisible = jump != null && jump.isShown();
            questionOffset = Math.round(12 * scroll.getResources().getDisplayMetrics().density);
            if (scroll.getChildCount() == 0 || !(scroll.getChildAt(0) instanceof android.view.ViewGroup)) return;
            android.view.ViewGroup page = (android.view.ViewGroup) scroll.getChildAt(0);
            int[] viewportLocation = new int[2];
            scroll.getLocationOnScreen(viewportLocation);
            for (int index = 0; index < page.getChildCount(); index++) {
                View message = page.getChildAt(index);
                Object value = message.getTag();
                if (!(value instanceof String) || !((String) value).startsWith("chat-message-")) continue;
                long id = Long.parseLong(((String) value).substring("chat-message-".length()));
                int[] location = new int[2];
                message.getLocationOnScreen(location);
                int top = location[1] - viewportLocation[1];
                messageTops.put(id, top);
                messageBottoms.put(id, top + message.getHeight());
            }
        }
        int messageTop(long id) { return messageTops.getOrDefault(id, Integer.MIN_VALUE); }
        int messageBottom(long id) { return messageBottoms.getOrDefault(id, Integer.MAX_VALUE); }
        @Override public String toString() {
            return "y=" + scrollY + ", max=" + maxScroll + ", viewport=" + viewportHeight + ", bottomDistance=" + distanceFromBottom
                    + ", jumpVisible=" + jumpVisible + ", messageTops=" + messageTops;
        }
    }

    /** Only known synthetic histories/new-room sends are replaced; unrelated reads use CoachHomeFixture. */
    private static final class ScrollChatFixture extends Dispatcher {
        static final String SHORT_REPLY = "합성 짧은 코치 답변입니다.";
        static final String REPLY_START = "합성 새 코치 답변입니다.";
        static final String REPLY_SECOND_LINE = "질문 바로 아래에서 답변의 시작을 읽습니다.";
        static final String REPLY_END = "합성 긴 답변의 마지막 줄입니다.";
        final CoachHomeFixture home;
        final AtomicInteger historyGets = new AtomicInteger(), olderGets = new AtomicInteger(), posts = new AtomicInteger(), retries = new AtomicInteger();
        final CountDownLatch sendStarted = new CountDownLatch(1), sendReleased = new CountDownLatch(1);
        volatile boolean replaceNewestAssistant;
        volatile String lastBeforeId;
        volatile String replyContent = SHORT_REPLY;
        volatile JsonObject replyPresentation;

        ScrollChatFixture(CoachHomeFixture home) { this.home = home; }

        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath().split("\\?")[0];
            if (path.equals("/api/members/17/chat/rooms/201/messages/1009/retry") && "POST".equals(request.getMethod())) {
                retries.incrementAndGet();
                if (!awaitReplyRelease()) return error();
                JsonObject response = new JsonObject();
                response.add("userMessage", message(ANCHOR_ID, "USER", content(201, ANCHOR_ID)));
                // Real retry responses identify the question through userMessage, not a replyTo field.
                response.add("assistantMessage", replyMessage());
                return json(response);
            }
            long room = path.equals("/api/members/17/chat/rooms/201/messages") ? 201
                    : path.equals("/api/members/17/chat/rooms/202/messages") ? 202
                    : path.equals("/api/members/17/chat/rooms/901/messages") ? 901 : 0;
            if (room == 0) return home.dispatch(request);
            if ("GET".equals(request.getMethod())) {
                historyGets.incrementAndGet();
                String before = request.getRequestUrl().queryParameter("beforeId");
                lastBeforeId = before;
                if (before != null) olderGets.incrementAndGet();
                return json(history(room, before));
            }
            if ((room == 201 || room == 901) && "POST".equals(request.getMethod())) {
                posts.incrementAndGet();
                String submitted = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject().get("message").getAsString();
                if (!awaitReplyRelease()) return error();
                JsonObject response = new JsonObject();
                response.add("userMessage", message(2001, "USER", submitted));
                // The real DTO has no replyToUserMessageId; pairing is retained locally from userMessage.
                response.add("assistantMessage", replyMessage());
                return json(response);
            }
            return home.dispatch(request);
        }

        private JsonObject history(long room, String before) {
            JsonArray messages = new JsonArray();
            // Both rooms intentionally have the same IDs/count. Older page overlaps ID 1001.
            long first = before == null ? 1001 : 981;
            long last = before == null ? 1024 : 1001;
            for (long id = first; id <= last; id++) {
                long responseId = before == null && room == 201 && replaceNewestAssistant && id == 1024 ? 1124 : id;
                JsonObject message = message(responseId, id % 2 == 1 ? "USER" : "ASSISTANT", content(room, responseId));
                if (responseId == 1124) message.addProperty("replyToUserMessageId", 1023);
                messages.add(message);
            }
            JsonObject response = new JsonObject();
            response.add("messages", messages);
            response.addProperty("hasMore", before == null);
            if (before == null) response.addProperty("nextBeforeId", 1001); else response.add("nextBeforeId", JsonNull.INSTANCE);
            return response;
        }

        static String content(long room, long id) {
            if (id == 1124) return title(room, id) + "\n" + longReply();
            return title(room, id) + "\n가상의 긴 대화 내용을 읽는 위치입니다.\n실제 계정, 기록, API와 연결되지 않습니다.";
        }
        static String longReply() {
            StringBuilder content = new StringBuilder(REPLY_START).append('\n').append(REPLY_SECOND_LINE);
            for (int index = 1; index <= 32; index++)
                content.append('\n').append("합성 답변 본문 ").append(index).append(" · 실제 계정이나 AI API를 사용하지 않습니다.");
            return content.append('\n').append(REPLY_END).toString();
        }
        static String title(long room, long id) { return "합성 스크롤 대화 " + room + " 메시지 " + id; }
        private static JsonObject message(long id, String role, String content) {
            JsonObject message = new JsonObject();
            message.addProperty("id", id);
            message.addProperty("role", role);
            message.addProperty("content", content);
            message.addProperty("createdAt", "2026-10-09T03:00:00Z");
            if ("USER".equals(role)) message.addProperty("responseStatus", "COMPLETED");
            return message;
        }
        private JsonObject replyMessage() {
            JsonObject response=message(2002,"ASSISTANT",replyContent);
            if(replyPresentation!=null)response.add("presentation",replyPresentation.deepCopy());
            return response;
        }
        private boolean awaitReplyRelease() {
            sendStarted.countDown();
            try { return sendReleased.await(45, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return false; }
        }
        void releaseSend() { sendReleased.countDown(); }
        private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
        private static MockResponse error() { return new MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json").setBody("{\"message\":\"합성 스크롤 응답 실패\"}"); }
    }
}
