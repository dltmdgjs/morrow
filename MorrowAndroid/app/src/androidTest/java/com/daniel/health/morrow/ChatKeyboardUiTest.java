package com.daniel.health.morrow;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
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
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/** Actual IME visibility with synthetic loopback responses and an in-memory account only. */
@RunWith(AndroidJUnit4.class)
public final class ChatKeyboardUiTest {
    private static final String REPLY = "합성 코치 답변입니다.";
    private static final String FAILURE = "합성 전송 실패";
    private CoachHomeFixture home;
    private HeldChatFixture chat;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;

    @Before public void installOnlyTheE2eLoopbackFixture() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // Check isolation before replacing the gateway or opening an activity.
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        home = new CoachHomeFixture();
        chat = new HeldChatFixture(home);
        server = new MockWebServer();
        server.setDispatcher(chat);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(memory::install);
    }

    @After public void restoreThePreviousGatewayAndReleaseOnlyFixtureRequests() throws Exception {
        if (chat != null) chat.release();
        if (home != null) home.releaseAll();
        try { if (scenario != null) scenario.close(); }
        finally {
            try { onMain(() -> { if (memory != null) memory.discard(); }); }
            finally { if (server != null) server.shutdown(); }
        }
    }

    @Test public void typedSendHidesImeBeforeReplyAndReplyDoesNotReopenIt() {
        openNewChat();
        String content = "키보드 숨김 합성 질문";
        writeWithKeyboard(content);

        send();
        awaitHeldSend();
        awaitIme(false);
        assertDraft(content);
        onView(withContentDescription("메시지 보내기")).check(matches(not(isEnabled()))).perform(click());
        assertEquals("A disabled send must not dispatch another message", 1, chat.posts.get());

        chat.release();
        awaitState(state -> !state.chatSending && state.messages.size() == 2 && state.draft.isEmpty());
        onView(withText(REPLY)).check(matches(isDisplayed()));
        assertImeRemainsHidden();
        assertEquals(1, home.roomCreates.get());
        assertEquals(1, chat.posts.get());
        assertEquals(content, chat.submitted);
        assertNoOtherWrites();

        writeWithKeyboard("다음 합성 질문");
        assertDraft("다음 합성 질문");
    }

    @Test public void blankSendKeepsKeyboardAndExactUnsubmittedDraft() {
        openNewChat();
        String spaces = "   ";
        writeWithKeyboard(spaces);

        send();
        awaitIme(true);
        assertDraft(spaces);
        onView(withContentDescription("코치 메시지")).check((view, missing) -> {
            assertNull(missing);
            assertEquals("메시지를 입력하세요.", ((EditText) view).getError().toString());
        });
        scenario.onActivity(activity -> {
            assertFalse(state(activity).chatSending);
            assertNull(state(activity).roomId);
        });
        assertEquals(0, home.roomCreates.get());
        assertEquals(0, chat.posts.get());
        assertNoOtherWrites();
    }

    @Test public void failedSendKeepsDraftWithoutReopeningKeyboardOnAsyncRender() {
        chat.fail = true;
        openNewChat();
        String content = "실패 후 유지할 합성 초안";
        writeWithKeyboard(content);

        send();
        awaitHeldSend();
        awaitIme(false);
        assertDraft(content);
        chat.release();
        awaitState(state -> !state.chatSending && FAILURE.equals(state.chatError));
        assertDraft(content);
        onView(withText(FAILURE)).check(matches(isDisplayed()));
        assertImeRemainsHidden();
        assertEquals(1, home.roomCreates.get());
        assertEquals(1, chat.posts.get());
        assertNoOtherWrites();

        onView(withContentDescription("코치 메시지")).perform(click());
        awaitIme(true);
        assertDraft(content);
    }

    @Test public void conversationQuickRecommendationAlsoHidesAnOpenKeyboard() {
        openNewChat();
        writeWithKeyboard("");

        onView(withText("오늘 운동 추천")).perform(scrollTo(), click());
        awaitHeldSend();
        awaitIme(false);
        assertEquals("오늘 할 운동을 추천해줘.", chat.submitted);
        chat.release();
        awaitState(state -> !state.chatSending && state.messages.size() == 2 && state.draft.isEmpty());
        assertImeRemainsHidden();
        assertEquals(1, home.roomCreates.get());
        assertEquals(1, chat.posts.get());
        assertNoOtherWrites();
    }

    private void openNewChat() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        awaitState(state -> !state.loading && state.missionCollection != null && !state.missionBusy);
        onView(withTagValue(is((Object) "nav-coach"))).perform(click());
        onView(withTagValue(is((Object) "coach-new-chat-button"))).perform(scrollTo(), click());
        awaitState(state -> state.chatOpen && state.roomId == null && state.messages.isEmpty());
    }

    private void writeWithKeyboard(String content) {
        // Tap like a user. Never dismiss the keyboard from the test before sending.
        onView(withContentDescription("코치 메시지")).perform(click(), replaceText(content));
        awaitIme(true);
        assertDraft(content);
    }

    private static void send() { onView(withContentDescription("메시지 보내기")).perform(click()); }

    private void awaitHeldSend() {
        awaitState(state -> state.chatSending && !state.creatingRoom && chat.started.getCount() == 0);
        assertEquals(1, chat.posts.get());
    }

    private void assertDraft(String expected) {
        scenario.onActivity(activity -> assertEquals(expected, state(activity).draft));
        onView(withContentDescription("코치 메시지")).check(matches(withText(expected)));
    }

    private void assertNoOtherWrites() {
        assertEquals(0, home.messagePosts.get());
        assertEquals(0, home.unexpectedChatWrites.get());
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

    private void awaitIme(boolean visible) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        AtomicBoolean matched = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> {
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root(activity));
                matched.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime()) == visible
                        && (!visible || insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > 0));
            });
            if (matched.get()) { idle(); return; }
            SystemClock.sleep(30);
        }
        fail("Actual IME did not become " + (visible ? "visible" : "hidden") + " before timeout");
    }

    private void assertImeRemainsHidden() {
        awaitIme(false);
        // Async rendering and its posted focus/scroll work must not reopen the keyboard.
        long deadline = SystemClock.uptimeMillis() + 300;
        do {
            idle();
            scenario.onActivity(activity -> {
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root(activity));
                assertNotNull("Actual root insets are required", insets);
                assertFalse("A reply/error render must keep the keyboard hidden", insets.isVisible(WindowInsetsCompat.Type.ime()));
            });
            SystemClock.sleep(30);
        } while (SystemClock.uptimeMillis() < deadline);
    }

    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    /** Existing fixture defaults are unchanged; only the new synthetic room's send is held. */
    private static final class HeldChatFixture extends Dispatcher {
        final CoachHomeFixture home;
        final CountDownLatch started = new CountDownLatch(1), released = new CountDownLatch(1);
        final AtomicInteger posts = new AtomicInteger();
        volatile boolean fail;
        volatile String submitted;

        HeldChatFixture(CoachHomeFixture home) { this.home = home; }

        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath().split("\\?")[0];
            if (!"POST".equals(request.getMethod()) || !"/api/members/17/chat/rooms/901/messages".equals(path)) {
                return home.dispatch(request);
            }
            posts.incrementAndGet();
            JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
            submitted = body.get("message").getAsString();
            started.countDown();
            try {
                if (!released.await(45, TimeUnit.SECONDS)) return error();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return error();
            }
            if (fail) return error();
            JsonObject response = new JsonObject();
            JsonObject user = message(9011L, "USER", submitted);
            user.addProperty("responseStatus", "COMPLETED");
            response.add("userMessage", user);
            response.add("assistantMessage", message(9012L, "ASSISTANT", REPLY));
            return json(response);
        }

        void release() { released.countDown(); }

        private static JsonObject message(long id, String role, String content) {
            JsonObject message = new JsonObject();
            message.addProperty("id", id);
            message.addProperty("role", role);
            message.addProperty("content", content);
            message.addProperty("createdAt", "2026-10-09T03:00:00Z");
            return message;
        }

        private static MockResponse error() {
            JsonObject body = new JsonObject();
            body.addProperty("message", FAILURE);
            return json(body).setResponseCode(400);
        }

        private static MockResponse json(JsonObject body) {
            return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString());
        }
    }
}
