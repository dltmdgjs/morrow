package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.data.MissionCollection;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.MissionCollectionView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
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
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real LiveActivity with synthetic loopback responses; no user account, health writes, or provider. */
@RunWith(AndroidJUnit4.class)
public final class MissionCollectionUiTest {
    private Context target;
    private MockWebServer server;
    private MissionCollectionFixture responses;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;
    private ActivityLifecycleCallback tracker;
    private final AtomicInteger recordActivities = new AtomicInteger();

    @Before public void installOnlyDisposableLoopbackFixture() throws Exception {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // These checks must precede fixture creation, singleton replacement, and activity launch.
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        responses = new MissionCollectionFixture();
        server = new MockWebServer();
        server.setDispatcher(responses);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        String loopback = server.url("/").newBuilder().host("127.0.0.1").build().toString();
        memory = new MissionCollectionMemoryGateway(loopback);
        onMain(() -> {
            memory.install();
            tracker = (activity, stage) -> {
                if (activity instanceof RecordActivity && stage == Stage.CREATED) recordActivities.incrementAndGet();
            };
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(tracker);
        });
    }

    @After public void closeOnlyFixtureActivityAndRestoreThePreviousGateway() throws Exception {
        try {
            if (scenario != null) scenario.close();
        } finally {
            try {
                onMain(() -> {
                    if (tracker != null) ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(tracker);
                    if (memory != null) memory.discard();
                });
            } finally {
                if (server != null) server.shutdown();
            }
        }
    }

    @Test public void defaultFourItemsShowTwoGroupsAllCategoriesAndZeroOfFourProgress() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            View root = root(activity);
            assertRows(root, 101, 102, 103, 104);
            assertEquals(activity.getString(R.string.mission_basic), text(root, "mission-group-basic"));
            assertEquals(activity.getString(R.string.mission_personal), text(root, "mission-group-personal"));
            assertEquals(activity.getString(R.string.mission_progress, 0, 4), text(root, "mission-progress"));
            assertEquals(activity.getString(R.string.mission_reward_rule, 10), text(root, "mission-reward"));
            int[] categories = {R.string.mission_category_activity, R.string.mission_category_nutrition,
                    R.string.mission_category_hydration, R.string.mission_category_recovery};
            for (int index = 0; index < categories.length; index++) {
                View details = root.findViewWithTag("mission-details-" + (101 + index));
                String category = activity.getString(categories[index]);
                assertTrue(containsText(details, activity.getString(R.string.mission_category_details, category)));
                assertTrue(details.getContentDescription().toString().contains(category));
                assertTrue(root.findViewWithTag("mission-complete-" + (101 + index)).isEnabled());
            }
            assertEquals(2, state(activity).missionCollection.basicCount);
            assertEquals(2, state(activity).missionCollection.personalCount);
            assertTrue(state(activity).missionError.isEmpty());
        });
        captureIfRequested("01-four-item-list.png", "mission-collection");
        assertNoRecordOrLegacyMutation();
        assertEquals(0, responses.ensures.get());
        assertEquals(0, responses.completes.get());
    }

    @Test public void lastItemsDetailsExplainTheActionAndCompleteOnlyThatItemWithoutOpeningAnEditor() throws Exception {
        launch();
        JsonObject last = responses.current.get().getAsJsonArray("items").get(3).getAsJsonObject();
        String message = target.getString(R.string.mission_category_recovery) + "\n\n"
                + last.get("description").getAsString() + "\n\n"
                + target.getString(R.string.mission_details_reason, last.get("reason").getAsString());
        clickTag("mission-details-104");
        onView(withText(last.get("title").getAsString())).inRoot(isDialog()).check(matches(withText(last.get("title").getAsString())));
        onView(withText(message)).inRoot(isDialog()).check(matches(withText(message)));
        onView(withId(android.R.id.button1)).inRoot(isDialog()).check(matches(withText(target.getString(R.string.mission_confirm_action))));
        assertDialogHasNoRecordAction();
        assertEquals(0, responses.completes.get());
        captureIfRequested("02-personal-action-details.png");
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
        awaitState(value -> ready(value) && value.missionCollection.item(104).isCompleted());
        scenario.onActivity(activity -> {
            MissionCollection collection = state(activity).missionCollection;
            assertEquals(4, collection.totalCount);
            assertEquals(1, collection.completedCount);
            assertFalse(collection.isCompleted());
            for (long id : new long[]{101, 102, 103}) assertFalse(collection.item(id).isCompleted());
            assertRows(root(activity), 101, 102, 103, 104);
            assertEquals(activity.getString(R.string.mission_progress, 1, 4), text(root(activity), "mission-progress"));
            assertEquals(activity.getString(R.string.mission_done), text(root(activity), "mission-complete-104"));
            assertFalse(root(activity).findViewWithTag("mission-complete-104").isEnabled());
            assertTrue(root(activity).findViewWithTag("mission-complete-103").isEnabled());
        });
        captureIfRequested("03-selected-item-completed.png", "mission-collection");
        assertEquals(104L, responses.lastCompletedId);
        assertEquals(1, responses.completes.get());
        assertNoRecordOrLegacyMutation();
    }

    @Test public void cancellingCompletionDoesNotMutateTheCollectionOrSendAnyPost() {
        launch();
        JsonObject before = responses.current.get().deepCopy();
        clickTag("mission-complete-102");
        onView(withText(target.getString(R.string.mission_confirm_title))).inRoot(isDialog()).check(matches(withText(target.getString(R.string.mission_confirm_title))));
        onView(withId(android.R.id.button2)).inRoot(isDialog()).check(matches(withText(target.getString(R.string.mission_confirm_cancel))));
        assertDialogHasNoRecordAction();
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
        idle();
        scenario.onActivity(activity -> {
            assertEquals(0, state(activity).missionCollection.completedCount);
            for (MissionCollection.Item item : state(activity).missionCollection.items) assertFalse(item.isCompleted());
            assertEquals(activity.getString(R.string.mission_progress, 0, 4), text(root(activity), "mission-progress"));
            assertTrue(root(activity).findViewWithTag("mission-complete-102").isEnabled());
        });
        assertEquals(before, responses.current.get());
        assertEquals(0, responses.completes.get());
        assertEquals(0, responses.ensures.get());
        assertNoRecordOrLegacyMutation();
    }

    @Test public void recreationRetainsAllItemsAndTheCorrectCompletionTarget() {
        launch();
        JsonObject before = responses.current.get().deepCopy();
        scenario.recreate();
        awaitState(MissionCollectionUiTest::ready);
        scenario.onActivity(activity -> {
            assertRows(root(activity), 101, 102, 103, 104);
            assertEquals(4, state(activity).missionCollection.items.size());
            assertEquals(activity.getString(R.string.mission_progress, 0, 4), text(root(activity), "mission-progress"));
        });
        assertEquals(before, responses.current.get());
        assertEquals(0, responses.completes.get());
        clickTag("mission-complete-103");
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
        awaitState(value -> ready(value) && value.missionCollection.item(103).isCompleted());
        scenario.onActivity(activity -> {
            assertTrue(state(activity).missionCollection.item(103).isCompleted());
            assertFalse(state(activity).missionCollection.item(104).isCompleted());
            assertRows(root(activity), 101, 102, 103, 104);
        });
        assertEquals(103L, responses.lastCompletedId);
        assertEquals(1, responses.completes.get());
        assertNoRecordOrLegacyMutation();
    }

    @Test public void threeBasicItemsOmitTheEmptyPersonalGroupWithoutInventingRecommendations() {
        responses.current.set(MissionCollectionFixture.collection(responses.day.get(), 3, 0));
        launch();
        scenario.onActivity(activity -> {
            assertRows(root(activity), 101, 102, 103);
            assertNotNull(root(activity).findViewWithTag("mission-group-basic"));
            assertNull(root(activity).findViewWithTag("mission-group-personal"));
            assertEquals(activity.getString(R.string.mission_progress, 0, 3), text(root(activity), "mission-progress"));
            assertEquals(3, state(activity).missionCollection.basicCount);
            assertEquals(0, state(activity).missionCollection.personalCount);
        });
        assertEquals(0, responses.completes.get());
        assertEquals(0, responses.ensures.get());
        assertNoRecordOrLegacyMutation();
    }

    @Test public void fiveItemViewAt320DpAndLargeFontKeepsProgressGroupsAndActionsReadable() throws Exception {
        // Layout-only companion: MainActivity hosts the production view with synthetic data.
        // The actual LiveActivity/gateway journeys are the five tests above.
        AtomicReference<MissionCollectionView> view = new AtomicReference<>();
        AtomicInteger details = new AtomicInteger(), completes = new AtomicInteger(), retries = new AtomicInteger();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                DesignUi.Screen screen = DesignUi.screen(activity);
                screen.content.setPadding(DesignUi.dp(activity, 16), DesignUi.dp(activity, 16),
                        DesignUi.dp(activity, 16), DesignUi.dp(activity, 16));
                FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), DesignUi.dp(activity, 480));
                params.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(params);
                Configuration configuration = new Configuration(activity.getResources().getConfiguration());
                configuration.fontScale = 1.8f;
                ContextThemeWrapper fontContext = new ContextThemeWrapper(activity, activity.getTheme());
                fontContext.applyOverrideConfiguration(configuration);
                MissionCollectionView card = new MissionCollectionView(fontContext);
                card.update(MissionCollection.parse(MissionCollectionFixture.collection(responses.day.get(), 3, 2)),
                        false, 0, "", false, new MissionCollectionView.Listener() {
                            public void onDetails(MissionCollection.Item item) { details.incrementAndGet(); }
                            public void onComplete(MissionCollection.Item item) { completes.incrementAndGet(); }
                            public void onRetry() { retries.incrementAndGet(); }
                        });
                DesignUi.add(screen.content, card, 0);
                view.set(card);
            });
            idle();
            host.onActivity(activity -> {
                MissionCollectionView card = view.get();
                assertEquals(1.8f, card.getResources().getConfiguration().fontScale, .001f);
                assertRows(card, 101, 102, 103, 104, 105);
                assertTextFits((TextView) card.findViewWithTag("mission-progress"));
                assertTextFits((TextView) card.findViewWithTag("mission-reward"));
                assertTextFits((TextView) card.findViewWithTag("mission-group-basic"));
                assertTextFits((TextView) card.findViewWithTag("mission-group-personal"));
                for (long id = 101; id <= 105; id++) {
                    View row = card.findViewWithTag("mission-item-" + id);
                    View words = card.findViewWithTag("mission-details-" + id);
                    TextView action = card.findViewWithTag("mission-complete-" + id);
                    assertTrue(row.getHeight() >= DesignUi.dp(activity, 48));
                    assertTrue(words.getRight() <= action.getLeft());
                    assertTrue(action.getRight() <= row.getWidth());
                    assertTrue(words.getWidth() > 0 && action.getWidth() > 0);
                    assertTextFits(action);
                    assertTrue(action.isEnabled());
                    assertTrue(words.getContentDescription().toString().contains("실천 상세"));
                }
            });
            onView(withTagValue(is((Object) "mission-complete-105"))).perform(scrollTo(), click());
            captureIfRequested("04-five-items-320dp-large-font.png");
            assertEquals(1, completes.get());
            assertEquals(0, details.get());
            assertEquals(0, retries.get());
        }
        assertEquals(0, responses.completes.get());
        assertNoRecordOrLegacyMutation();
    }

    private void launch() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        awaitState(MissionCollectionUiTest::ready);
    }

    private static boolean ready(LiveState value) {
        return !value.loading && value.missionCollection != null && !value.missionBusy;
    }

    private void awaitState(Predicate<LiveState> condition) {
        long deadline = SystemClock.uptimeMillis() + 15000;
        AtomicBoolean matched = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> matched.set(condition.test(state(activity))));
            if (matched.get()) { idle(); return; }
            SystemClock.sleep(50);
        }
        fail("The expected synthetic mission screen state did not arrive");
    }

    private static LiveState state(LiveActivity activity) {
        return new ViewModelProvider(activity).get(LiveState.class);
    }

    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }

    private static void clickTag(String tag) {
        onView(withTagValue(is((Object) tag))).perform(scrollTo(), click());
    }

    private void assertDialogHasNoRecordAction() {
        for (String recordAction : new String[]{"운동 기록", "식사 기록", "기록 추가"})
            onView(withText(recordAction)).inRoot(isDialog()).check(doesNotExist());
    }

    private void assertNoRecordOrLegacyMutation() {
        assertEquals("Mission actions must never open RecordActivity", 0, recordActivities.get());
        assertEquals("Mission actions must never write a health record", 0, responses.recordWrites.get());
        assertEquals("Collection UI must never call a legacy singular endpoint", 0, responses.legacyCalls.get());
    }

    private static String text(View root, String tag) {
        View value = root.findViewWithTag(tag);
        assertTrue("Missing text view: " + tag, value instanceof TextView);
        return ((TextView) value).getText().toString();
    }

    private static void assertRows(View root, long... ids) {
        assertEquals(ids.length, countRows(root));
        for (long id : ids) {
            assertNotNull("Missing mission row " + id, root.findViewWithTag("mission-item-" + id));
            assertNotNull("Missing mission details " + id, root.findViewWithTag("mission-details-" + id));
            assertNotNull("Missing mission action " + id, root.findViewWithTag("mission-complete-" + id));
        }
    }

    private static int countRows(View root) {
        int count = root.getTag() instanceof String && ((String) root.getTag()).startsWith("mission-item-") ? 1 : 0;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) count += countRows(group.getChildAt(index));
        }
        return count;
    }

    private static boolean containsText(View root, String expected) {
        if (root instanceof TextView && expected.contentEquals(((TextView) root).getText())) return true;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++)
                if (containsText(group.getChildAt(index), expected)) return true;
        }
        return false;
    }

    private static void assertTextFits(TextView text) {
        Layout layout = text.getLayout();
        assertNotNull("Text was not laid out: " + text.getText(), layout);
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals("Text was truncated: " + text.getText(), 0, layout.getEllipsisCount(line));
            assertTrue("Text exceeds width: " + text.getText(), layout.getLineMax(line) <= width + 1);
        }
        assertTrue("Text exceeds height: " + text.getText(), layout.getHeight()
                <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }

    /** Opt-in fixture evidence; ordinary test runs do not capture or create image files. */
    private static void captureIfRequested(String filename, String... revealTags) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("missionCollectionScreenshots"))) return;
        for (String tag : revealTags) onView(withTagValue(is((Object) tag))).perform(scrollTo());
        idle();
        SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Synthetic mission screen capture must be available", bitmap);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        File directory = context.getExternalFilesDir("mission-collection-synthetic");
        assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            bitmap.recycle();
        }
    }

    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
}
