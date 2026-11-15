package com.daniel.health.morrow;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.isRoot;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/** Production coach UI with synthetic loopback rooms and a disposable in-memory account only. */
@RunWith(AndroidJUnit4.class)
public final class CoachHomeUiTest {
    private CoachHomeFixture fixture;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;

    @Before public void installOnlyTheE2eLoopbackFixture() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // Abort before replacing the singleton or starting an activity in a normal app build.
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        fixture = new CoachHomeFixture(); server = new MockWebServer(); server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(memory::install);
    }

    @After public void closeOnlyTheFixtureActivityAndRestoreThePreviousGateway() throws Exception {
        // A failed assertion must never leave a disposable HTTP dispatcher waiting on a gate.
        if (fixture != null) fixture.releaseAll();
        try { if (scenario != null) scenario.close(); }
        finally {
            try { onMain(() -> { if (memory != null) memory.discard(); }); }
            finally { if (server != null) server.shutdown(); }
        }
    }

    @Test public void coachHomeKeepsQuickActionsBeforeMissionsAndMovesRoomRowsIntoTheListButton() throws Exception {
        launch();
        scenario.onActivity(activity -> assertNull(root(activity).findViewWithTag("mission-collection")));
        coach();
        scenario.onActivity(activity -> {
            View home = root(activity).findViewWithTag("coach-home");
            View quick = root(activity).findViewWithTag("coach-quick-actions");
            View missions = root(activity).findViewWithTag("mission-collection");
            assertNotNull(home); assertNotNull(quick); assertNotNull(missions);
            assertTrue("Quick actions must appear before today's missions", order(home, quick) < order(home, missions));
            assertTrue(order(home, quick) >= 0);
            assertNotNull(home.findViewWithTag("coach-chat-list-button"));
            assertNotNull(home.findViewWithTag("coach-new-chat-button"));
            assertNull(root(activity).findViewWithTag("chat-room-open-201"));
            assertNull(root(activity).findViewWithTag("chat-rooms-sheet"));
        });
        assertEquals("Coach home itself must not fetch the popup list", 0, fixture.listGets.get());
        onView(withText("식사·운동·건강 기록에 대해 질문하세요.")).check(doesNotExist());
        assertNoUnexpectedMutation();
        captureIfRequested("01-coach-home.png");
    }

    @Test public void delayedListUpdatesTheSameSheetAndUnrelatedChangedEventsNeverStartAnotherGet() {
        launch(); coach(); CoachHomeFixture.Gate gate = fixture.holdNextFirstPage();
        openList();
        awaitState(state -> state.roomsLoading && gate.isStarted());
        onView(tag("chat-rooms-loading")).inRoot(isDialog()).check(matches(isDisplayed()));
        AtomicReference<View> initialBody = new AtomicReference<>();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> { assertNull(missing); initialBody.set(view); });
        gate.release();
        awaitState(state -> !state.roomsLoading && state.rooms.size() == 2);
        onView(tag("chat-room-open-201")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(tag("chat-room-open-202")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertNoLegacyEntry();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> assertSame(initialBody.get(), view));
        scenario.onActivity(activity -> {
            LiveState state = state(activity);
            for (int index = 0; index < 4; index++) state.changed.setValue(state.changed.getValue() + 1);
        });
        idle(); SystemClock.sleep(150);
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> assertSame(initialBody.get(), view));
        assertNoLegacyEntry();
        assertEquals(1, fixture.listGets.get()); assertEquals(1, fixture.firstPageGets.get());
        assertNoUnexpectedMutation();
    }

    @Test public void newChatButtonStartsAnUnsavedConversationWithoutCreatingAnEmptyRoom() {
        launch(); coach();
        onView(tag("coach-new-chat-button")).perform(scrollTo(), click());
        awaitState(state -> state.chatOpen && state.roomId == null && state.messages.isEmpty());
        onView(tag("chat-rooms-sheet")).check(doesNotExist());
        onView(withText("질문마다 채팅이 저장됩니다.\n건강 기록은 이 계정의 데이터만 참고합니다.")).check(doesNotExist());
        assertEquals(0, fixture.listGets.get()); assertEquals(0, fixture.historyGets.get());
        assertNoUnexpectedMutation();
    }

    @Test public void selectingARoomDismissesTheSheetAndReadsExactlyThatRoomsMessages() {
        launch(); coach(); openList(); awaitRooms();
        clickSheet("chat-room-open-202");
        awaitState(state -> state.chatOpen && Long.valueOf(202).equals(state.roomId) && !state.chatLoading && state.messages.size() == 2);
        onView(tag("chat-rooms-sheet")).check(doesNotExist());
        onView(withText("합성 질문 202")).check(matches(isDisplayed()));
        scenario.onActivity(activity -> assertEquals(CoachHomeFixture.SECOND_TITLE, state(activity).roomTitle));
        assertEquals(1, fixture.historyGets.get()); assertEquals(202L, fixture.lastHistoryRoom);
        assertEquals(1, fixture.listGets.get()); assertNoUnexpectedMutation();
    }

    @Test public void deletingARoomRequiresConfirmationThenSendsOneDeleteAndRefreshesTheOpenSheet() {
        launch(); coach(); openList(); awaitRooms();
        clickSheet("chat-room-delete-201");
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
        idle(); assertEquals(0, fixture.deletes.get());
        onView(tag("chat-room-open-201")).inRoot(isDialog()).check(matches(isDisplayed()));
        CoachHomeFixture.Gate gate = fixture.holdNextDelete();
        clickSheet("chat-room-delete-201");
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
        awaitState(state -> state.roomsLoading && gate.isStarted());
        onView(tag("chat-rooms-refresh")).inRoot(isDialog()).check(matches(not(isEnabled())));
        onView(tag("chat-room-delete-201")).inRoot(isDialog()).check(matches(not(isEnabled())));
        scenario.onActivity(activity -> state(activity).deleteRoom(201));
        gate.release();
        awaitState(state -> !state.roomsLoading && state.rooms.size() == 1);
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(tag("chat-room-open-201")).check(doesNotExist());
        onView(tag("chat-room-open-202")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(1, fixture.deletes.get()); assertEquals(201L, fixture.lastDeletedRoom);
        assertEquals(2, fixture.listGets.get()); assertNoUnexpectedMutation();
    }

    @Test public void moreUsesTheCursorAndAppendsUniqueRowsWithoutReplacingTheFirstPage() {
        launch(); coach(); openList(); awaitRooms();
        clickSheet("chat-rooms-more");
        awaitState(state -> !state.roomsLoading && state.rooms.size() == 3 && !state.roomsHaveMore);
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> {
            assertEquals(3, roomRows(view));
            assertNotNull(view.findViewWithTag("chat-room-open-201"));
            assertNotNull(view.findViewWithTag("chat-room-open-202"));
            assertNotNull(view.findViewWithTag("chat-room-open-203"));
        });
        onView(tag("chat-rooms-more")).check(doesNotExist());
        assertEquals("202", fixture.lastBeforeId);
        assertEquals(1, fixture.firstPageGets.get()); assertEquals(1, fixture.moreGets.get());
        assertEquals(2, fixture.listGets.get()); assertNoUnexpectedMutation();
    }

    @Test public void errorsStayInTheSheetAndOnlyAnExplicitRefreshRetriesTheList() {
        launch(); coach(); fixture.nextListFailure.set(503); openList();
        awaitState(state -> !state.roomsLoading && !state.roomsError.isEmpty());
        onView(tag("chat-rooms-error")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(1, fixture.listGets.get());
        scenario.onActivity(activity -> state(activity).changed.setValue(state(activity).changed.getValue() + 1));
        idle(); SystemClock.sleep(150); assertEquals(1, fixture.listGets.get());
        fixture.nextListFailure.set(404); clickSheet("chat-rooms-refresh");
        awaitState(state -> !state.roomsLoading && state.roomsError.contains("서버 업데이트"));
        onView(tag("chat-rooms-error")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(2, fixture.listGets.get());
        clickSheet("chat-rooms-refresh"); awaitRooms();
        onView(tag("chat-rooms-error")).check(doesNotExist());
        onView(tag("chat-room-open-201")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(3, fixture.listGets.get()); assertNoUnexpectedMutation();
    }

    @Test public void emptyListHasNoLegacyEntryAndNeverReadsHistoryOrCreatesANewRoom() {
        launch(); coach(); fixture.empty = true; openList();
        awaitState(state -> !state.roomsLoading && state.rooms.isEmpty() && state.roomsError.isEmpty());
        onView(tag("chat-rooms-empty")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertNoLegacyEntry();
        scenario.onActivity(activity -> {
            LiveState state = state(activity);
            assertFalse("Opening an empty list must not open a legacy or new conversation", state.chatOpen);
            assertNull(state.roomId);
            state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(tag("chat-rooms-empty")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertNoLegacyEntry();
        assertEquals(1, fixture.listGets.get()); assertEquals(0, fixture.historyGets.get());
        assertNoUnexpectedMutation();
    }

    @Test public void stopAndRotationDismissTheSheetAndDelayedRepliesNeverReopenIt() {
        launch(); coach(); openList(); awaitRooms();
        AtomicReference<View> sheet = new AtomicReference<>();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> sheet.set(view));
        scenario.moveToState(Lifecycle.State.CREATED);
        onMain(() -> assertFalse("A stopped activity must not retain the popup window", sheet.get().isAttachedToWindow()));
        scenario.moveToState(Lifecycle.State.RESUMED); awaitState(CoachHomeUiTest::ready);
        onView(tag("chat-rooms-sheet")).check(doesNotExist());
        assertEquals(1, fixture.listGets.get());
        CoachHomeFixture.Gate gate = fixture.holdNextFirstPage(); openList();
        awaitState(state -> state.roomsLoading && gate.isStarted());
        onView(tag("chat-rooms-loading")).inRoot(isDialog()).check(matches(isDisplayed()));
        scenario.recreate(); awaitState(CoachHomeUiTest::ready);
        onView(tag("chat-rooms-sheet")).check(doesNotExist());
        scenario.onActivity(activity -> assertTrue("The reply remains held across recreation", state(activity).roomsLoading));
        gate.release(); awaitState(state -> ready(state) && !state.roomsLoading);
        onView(tag("chat-rooms-sheet")).check(doesNotExist());
        assertEquals(2, fixture.listGets.get());
        openList(); awaitRooms();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(3, fixture.listGets.get()); assertNoUnexpectedMutation();
    }

    @Test public void thirtyDelayedRoomsExpandToTheHeightCapAndKeepScrollFocusAndAllChildrenOnUnrelatedUpdates() throws Exception {
        launch(); coach(); fixture.manyRooms = true;
        CoachHomeFixture.Gate gate = fixture.holdNextFirstPage(); openList();
        awaitState(state -> state.roomsLoading && gate.isStarted());
        onView(tag("chat-rooms-loading")).inRoot(isDialog()).check(matches(isDisplayed()));
        AtomicReference<View> body = new AtomicReference<>(); AtomicInteger initialHeight = new AtomicInteger();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> {
            assertNull(missing); body.set(view); initialHeight.set(bottomSheet(view).getHeight());
        });
        gate.release(); awaitState(state -> !state.roomsLoading && state.rooms.size() == 30 && !state.roomsHaveMore);
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> {
            assertSame(body.get(), view); assertEquals(30, roomRows(view));
            View sheet = bottomSheet(view);
            int cap = Math.round(view.getResources().getDisplayMetrics().heightPixels * .88f);
            assertEquals("A long, newly loaded list must request the configured height cap", cap, sheet.getLayoutParams().height);
            assertTrue("The sheet must grow beyond the earlier loading content", sheet.getHeight() > initialHeight.get());
            assertTrue("The visible sheet must remain capped", sheet.getHeight() <= cap + 1);
        });
        onView(tag("chat-rooms-more")).check(doesNotExist());
        captureIfRequested("02-chat-rooms-thirty-top.png");
        onView(tag("chat-room-open-230")).inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
        AtomicReference<View> last = new AtomicReference<>(); AtomicReference<List<View>> children = new AtomicReference<>();
        AtomicInteger position = new AtomicInteger(); AtomicBoolean accessible = new AtomicBoolean();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> {
            assertNull(missing); View row = view.findViewWithTag("chat-room-open-230"); assertNotNull(row);
            row.setFocusableInTouchMode(true); assertTrue("The final row must accept keyboard focus", row.requestFocus());
            // Devices without an enabled accessibility service may decline this action. Preserve
            // the actual before-state either way; a service-enabled run also verifies active focus.
            row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            accessible.set(row.isAccessibilityFocused()); last.set(row);
            assertSame(row, view.findFocus()); position.set(containingScroll(view).getScrollY());
            assertTrue("The final row must be reachable by scrolling", position.get() > 0);
            List<View> direct = new ArrayList<>(); ViewGroup group = (ViewGroup)view;
            for (int index = 0; index < group.getChildCount(); index++) direct.add(group.getChildAt(index));
            children.set(direct);
        });
        captureIfRequested("03-chat-rooms-thirty-last.png");
        scenario.onActivity(activity -> {
            LiveState state = state(activity);
            for (int index = 0; index < 4; index++) state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        onView(tag("chat-rooms-sheet")).inRoot(isDialog()).check((view, missing) -> {
            assertSame(body.get(), view); ViewGroup group = (ViewGroup)view;
            assertEquals(children.get().size(), group.getChildCount());
            for (int index = 0; index < group.getChildCount(); index++) assertSame("An unchanged snapshot must not recreate list children", children.get().get(index), group.getChildAt(index));
            assertSame(last.get(), view.findViewWithTag("chat-room-open-230"));
            assertSame(last.get(), view.findFocus()); assertTrue(last.get().hasFocus());
            assertEquals(accessible.get(), last.get().isAccessibilityFocused());
            assertEquals(position.get(), containingScroll(view).getScrollY());
        });
        onView(tag("chat-room-open-230")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertEquals(1, fixture.listGets.get()); assertEquals(0, fixture.moreGets.get()); assertNoUnexpectedMutation();
    }

    private void launch() { scenario = ActivityScenario.launch(LiveActivity.class); awaitState(CoachHomeUiTest::ready); }
    private void coach() { onView(tag("nav-coach")).perform(click()); idle(); }
    private void openList() { onView(tag("coach-chat-list-button")).perform(scrollTo(), click()); }
    private void awaitRooms() { awaitState(state -> !state.roomsLoading && state.rooms.size() == 2 && state.roomsError.isEmpty()); }
    private void awaitState(Predicate<LiveState> expected) {
        long deadline = SystemClock.uptimeMillis() + 15000; AtomicBoolean matched = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> matched.set(expected.test(state(activity))));
            if (matched.get()) { idle(); return; }
            SystemClock.sleep(30);
        }
        fail("Synthetic coach screen did not reach its expected state");
    }
    private void assertNoUnexpectedMutation() {
        assertEquals("Opening or selecting a saved room must not create an empty room", 0, fixture.roomCreates.get());
        assertEquals("Room navigation must not send a coach question", 0, fixture.messagePosts.get());
        assertEquals(0, fixture.unexpectedChatWrites.get());
        assertEquals(0, fixture.missions.recordWrites.get());
        assertEquals(0, fixture.missions.legacyCalls.get());
        assertEquals(0, fixture.missions.completes.get());
    }
    private void assertNoLegacyEntry() {
        onView(tag("chat-rooms-legacy")).check(doesNotExist());
        onView(withText("이전 버전 대화 보기")).check(doesNotExist());
        assertEquals("The room list must not read legacy conversation history", 0, fixture.legacyHistoryGets.get());
    }
    private static boolean ready(LiveState state) { return !state.loading && state.missionCollection != null && !state.missionBusy; }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static org.hamcrest.Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private static void clickSheet(String value) { onView(tag(value)).inRoot(isDialog()).perform(scrollTo(), click()); }
    private static int roomRows(View view) {
        int count = view.getTag() instanceof String && ((String) view.getTag()).startsWith("chat-room-open-") ? 1 : 0;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) count += roomRows(((ViewGroup) view).getChildAt(index));
        return count;
    }
    private static int order(View parent, View sought) { int[] index = {0}; return findOrder(parent, sought, index); }
    private static int findOrder(View node, View sought, int[] index) {
        int current = index[0]++; if (node == sought) return current;
        if (node instanceof ViewGroup) for (int child = 0; child < ((ViewGroup) node).getChildCount(); child++) {
            int result = findOrder(((ViewGroup) node).getChildAt(child), sought, index); if (result >= 0) return result;
        }
        return -1;
    }
    private static View bottomSheet(View body) {
        View sheet = body.getRootView().findViewById(com.google.android.material.R.id.design_bottom_sheet);
        assertNotNull("Missing bottom-sheet container", sheet); return sheet;
    }
    private static ScrollView containingScroll(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) { if (parent instanceof ScrollView) return (ScrollView)parent; parent = parent.getParent(); }
        throw new AssertionError("Room list must remain scrollable");
    }
    /** Opt-in evidence of fixture UI only; ordinary runs neither capture nor write images. */
    private static void captureIfRequested(String filename) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("coachHomeScreenshots"))) return;
        // Espresso idle/scroll assertions describe the view tree, not the already presented
        // surface. Observe a fresh draw of the focused window (including a dialog), then let
        // two display frames pass before reading pixels from the compositor.
        AtomicReference<View> windowRoot = new AtomicReference<>();
        AtomicReference<ViewTreeObserver> observer = new AtomicReference<>();
        AtomicReference<ViewTreeObserver.OnDrawListener> drawListener = new AtomicReference<>();
        AtomicBoolean usesCommitCallback = new AtomicBoolean();
        CountDownLatch drawn = new CountDownLatch(1), presented = new CountDownLatch(1);
        Runnable committed = drawn::countDown;
        onView(isRoot()).check((view, missing) -> {
            assertNull(missing); windowRoot.set(view); observer.set(view.getViewTreeObserver());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.isHardwareAccelerated()) {
                usesCommitCallback.set(true); observer.get().registerFrameCommitCallback(committed);
            } else {
                // API 26-28/software rendering cannot report a swap-chain commit. Posting
                // from onDraw waits for that traversal to return before the display barrier.
                ViewTreeObserver.OnDrawListener listener = () -> view.post(committed);
                drawListener.set(listener); observer.get().addOnDrawListener(listener);
            }
            view.invalidate();
        });
        try {
            assertTrue("The capture window must submit a fresh draw", drawn.await(5, TimeUnit.SECONDS));
            onMain(() -> windowRoot.get().postOnAnimation(() -> windowRoot.get().postOnAnimation(presented::countDown)));
            assertTrue("The captured frame must reach the display", presented.await(5, TimeUnit.SECONDS));
        } finally {
            onMain(() -> {
                if (!observer.get().isAlive()) return;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && usesCommitCallback.get()) observer.get().unregisterFrameCommitCallback(committed);
                if (drawListener.get() != null) observer.get().removeOnDrawListener(drawListener.get());
            });
        }
        idle(); Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap); Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        File directory = target.getExternalFilesDir("coach-home-synthetic"); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
}
