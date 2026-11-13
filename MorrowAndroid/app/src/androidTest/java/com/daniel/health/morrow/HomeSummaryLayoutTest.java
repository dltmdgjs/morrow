package com.daniel.health.morrow;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Actual home/editor navigation with synthetic loopback reads only. No user session,
 * preferences, GPS, Google, AI, record mutation, or application database is accessed. */
@RunWith(AndroidJUnit4.class)
public final class HomeSummaryLayoutTest {
    private Context context;
    private Fixture fixture;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;
    private Configuration previousConfiguration;

    @Before public void isolateAllHomeReadsAndSessionInTheDisposablePackage() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture(); server = new MockWebServer(); server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        onMain(memory::install);
    }

    @After public void closeOnlySyntheticActivitiesAndRestoreThePreviousGateway() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        try {
            onMain(() -> {
                for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                    if (activity instanceof RecordActivity) activity.finish();
            });
            if (scenario != null) {
                if (previousConfiguration != null) scenario.onActivity(activity -> activity.getResources()
                        .updateConfiguration(previousConfiguration, activity.getResources().getDisplayMetrics()));
                scenario.close();
            }
        } finally {
            try { if (memory != null) onMain(memory::discard); }
            finally { if (server != null) server.shutdown(); }
        }
        if (fixture != null) {
            assertEquals("Home layout and editor navigation must never write a record or send AI input", 0, fixture.writes.get());
            assertEquals("Only explicit local fixture routes are permitted", 0, fixture.unexpected.get());
        }
    }

    @Test public void unifiedHomePutsTheDateSelectorBeforeSummaryWithoutDuplicateRecordHeadings() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            View root = root(activity), header = root.findViewWithTag("record-feedback-anchor");
            View calendar = required(root, "home-record-calendar");
            View intake = required(root, "home-intake-card"), metrics = required(root, "home-summary-metrics");
            View actions = required(root, "home-record-actions");
            TextView meals = exactText(root, "식사 내역"); assertNotNull(meals);
            assertTrue(order(root, header) < order(root, calendar));
            assertTrue(order(root, calendar) < order(root, intake));
            assertTrue(order(root, intake) < order(root, metrics));
            assertTrue(order(root, metrics) < order(root, actions));
            assertTrue(order(root, actions) < order(root, meals));
            ViewGroup page = (ViewGroup) intake.getParent();
            assertSame("The brand/streak header remains first", header, page.getChildAt(0));
            assertNotNull(required(calendar, "record-selected-date"));
            assertNull(root.findViewWithTag("records-food-total"));
            assertNull(root.findViewWithTag("records-weight-section"));
            assertNull(exactText(root, "전체 기록"));
            assertNull(exactText(root, "오늘의 기록"));
            assertNull(exactText(root, "＋ 기록 추가"));
            assertNull(exactText(root, "+ 기록 추가"));
            assertEquals(LinearLayout.HORIZONTAL, ((LinearLayout) metrics).getOrientation());
            assertEquals(LinearLayout.HORIZONTAL, ((LinearLayout) actions).getOrientation());
            assertEquals(3, ((ViewGroup) actions).getChildCount());
        });
        capture("home-summary-unified.png");
    }

    @Test public void exerciseShowsBurnedCaloriesAsTheLargerPrimaryValueAndMinutesAsMutedDetail() {
        launch();
        scenario.onActivity(activity -> {
            View root = root(activity);
            TextView primary = required(root, "home-exercise-value"), detail = required(root, "home-exercise-detail");
            assertEquals("385 kcal", primary.getText().toString());
            assertEquals("40분 운동", detail.getText().toString());
            assertTrue("Calories, not duration, must carry the strongest numeric emphasis", primary.getTextSize() > detail.getTextSize() * 1.5f);
            assertEquals(DesignUi.INK, primary.getCurrentTextColor()); assertEquals(DesignUi.MUTED, detail.getCurrentTextColor());
            assertEquals("62.2 kg", ((TextView) required(root, "home-weight-value")).getText().toString());
            assertEquals("목표 60.0 kg", ((TextView) required(root, "home-weight-detail")).getText().toString());
            assertEquals("체중 기록 수정", required(root, "home-weight-summary").getContentDescription().toString());
        });
    }

    @Test public void recordReminderOpensItsHomeDateWithoutWritingAnyRecord() {
        scenario=ActivityScenario.launch(reminder("RECORD"));awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{
            assertEquals(0,state(activity).tab);assertEquals(fixture.missions.day.get(),state(activity).selected);
            assertNotNull(required(root(activity),"home-records-page"));
            assertFalse(activity.getIntent().hasExtra("reminderAccount"));
        });
    }

    @Test public void missionReminderOpensCoachAndScrollsToTheMissionCard() {
        scenario=ActivityScenario.launch(reminder("MISSION"));awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{
            assertEquals(2,state(activity).tab);assertFalse(state(activity).chatOpen);
            View anchor=required(root(activity),"reminder-mission-anchor");
            ScrollViewHolder.checkScrolledTo(anchor);
        });
    }

    @Test public void workoutReminderOnAnAlreadyOpenActivityLeavesTheChatAndShowsTheChecklist() {
        scenario=ActivityScenario.launch(reminder("WORKOUT"));awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{
            state(activity).tab=2;state(activity).newChat();
            // Keep ActivityScenario's launch intent filter identity while changing the payload.
            Intent incoming=new Intent(activity.getIntent());incoming.putExtras(reminder("WORKOUT").getExtras());
            activity.onNewIntent(incoming);
        });
        awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{
            assertEquals(2,state(activity).tab);assertFalse(state(activity).chatOpen);
            assertNotNull(required(root(activity),"reminder-workout-anchor"));
            assertFalse(activity.getIntent().hasExtra("reminderSession"));
        });
    }

    @Test public void staleSessionReminderCannotNavigateIntoAnotherAccount() {
        scenario=ActivityScenario.launch(reminder("MISSION").putExtra("reminderSession","expired-synthetic-session"));
        awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{assertEquals(0,state(activity).tab);assertNotNull(required(root(activity),"home-records-page"));});
    }

    @Test public void reminderNavigationDoesNotDiscardAnUnsentChatDraftWithoutConfirmation() {
        scenario=ActivityScenario.launch(reminder("WORKOUT"));awaitState(HomeSummaryLayoutTest::ready);
        scenario.onActivity(activity->{
            state(activity).tab=2;state(activity).newChat();state(activity).draft="합성 검사 초안";
            Intent incoming=new Intent(activity.getIntent());incoming.putExtras(reminder("MISSION").getExtras());
            activity.onNewIntent(incoming);
        });
        // onNewIntent opens a separate window outside an Espresso click. Match that dialog,
        // not the Activity root whose focus is being transferred to the new window.
        onView(withText("알림으로 이동할까요?")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withText("계속 작성")).inRoot(isDialog()).perform(click());
        scenario.onActivity(activity->{assertTrue(state(activity).chatOpen);assertEquals("합성 검사 초안",state(activity).draft);});
    }

    private Intent reminder(String kind){
        com.daniel.health.morrow.remote.HealthGateway.ReminderSession session=memory.gateway.reminderSession();
        assertNotNull(session);
        return new Intent(context,LiveActivity.class).setAction("com.daniel.health.morrow.REMIND")
                .putExtra("reminderAccount",session.accountKey).putExtra("reminderSession",session.sessionMarker)
                .putExtra("reminderKind",kind).putExtra("reminderDate",fixture.missions.day.get().toString());
    }

    private static final class ScrollViewHolder {
        static void checkScrolledTo(View anchor){
            android.view.ViewParent parent=anchor.getParent();
            while(parent!=null && !(parent instanceof android.widget.ScrollView))parent=parent.getParent();
            assertTrue(parent instanceof android.widget.ScrollView);
            assertTrue("Reminder target must not leave coach at the very top",((android.widget.ScrollView)parent).getScrollY()>0);
        }
    }

    @Test public void streakKeepsItsCompactVisualInsideAFullSizeTouchTarget() {
        launch();
        awaitState(state -> ready(state) && state.progress != null);
        scenario.onActivity(activity -> {
            View root = root(activity);
            FrameLayout action = required(root, "record-streak-action");
            LinearLayout visual = required(root, "record-streak-visual");
            assertTrue(action.getWidth() >= DesignUi.dp(activity, 48));
            assertEquals(DesignUi.dp(activity, 48), action.getHeight());
            assertTrue(action.isClickable()); assertTrue(action.isFocusable());
            assertSame(action, visual.getParent());
            assertTrue("The peach chip itself must not become a 48dp pill", visual.getHeight() < DesignUi.dp(activity, 48));
            assertEquals(DesignUi.dp(activity, 10), visual.getPaddingLeft());
            assertEquals(DesignUi.dp(activity, 10), visual.getPaddingRight());
            assertEquals(DesignUi.dp(activity, 7), visual.getPaddingTop());
            assertEquals(DesignUi.dp(activity, 7), visual.getPaddingBottom());
            assertEquals(2, visual.getChildCount());
            assertEquals(DesignUi.dp(activity, 16), visual.getChildAt(0).getWidth());
            assertEquals(DesignUi.dp(activity, 16), visual.getChildAt(0).getHeight());
            TextView count = (TextView) visual.getChildAt(1);
            assertEquals(" 2일", count.getText().toString());
            assertTextSizeSp(count, 12);
            assertEquals(DesignUi.dp(activity, 52), required(root, "record-feedback-anchor").getHeight());
        });
    }

    @Test public void streakTouchTargetOpensAndClosesOnlyItsReadOnlyInformationSheet() {
        launch();
        awaitState(state -> ready(state) && state.progress != null);
        scenario.onActivity(activity -> assertTrue(required(root(activity), "record-streak-action").performClick()));
        onView(withText("연속 기록")).check(matches(isDisplayed()));
        onView(withText("현재 2일 · 최장 7일\n식사·운동·체중 기록을 기준으로 집계합니다.")).check(matches(isDisplayed()));
        onView(withId(android.R.id.button1)).perform(click());
        onView(withText("연속 기록")).check(doesNotExist());
        scenario.onActivity(activity -> assertNotNull(required(root(activity), "home-records-page")));
        assertEquals(0, fixture.writes.get());
    }

    @Test public void homeRecordButtonsAddPressedFeedbackAndButtonSemanticsWithoutResizingTheirContents() {
        launch();
        scenario.onActivity(activity -> {
            View root = root(activity);
            LinearLayout metrics = required(root, "home-summary-metrics"), actions = required(root, "home-record-actions");
            assertEquals(LinearLayout.HORIZONTAL, metrics.getOrientation());
            assertEquals(LinearLayout.HORIZONTAL, actions.getOrientation());
            assertEquals(2, metrics.getChildCount()); assertEquals(3, actions.getChildCount());
            assertTrue(order(root, metrics) < order(root, actions));
            for (String key : new String[]{"exercise", "weight"}) {
                View card = required(root, "home-" + key + "-summary");
                assertButtonSurface(card);
                assertEquals(DesignUi.dp(activity, 16), card.getPaddingTop());
                assertEquals(DesignUi.dp(activity, 16), card.getPaddingLeft());
                assertTextSizeSp(required(root, "home-" + key + "-value"), 21);
                assertTextSizeSp(required(root, "home-" + key + "-detail"), 11);
            }
            String[] types = {"food", "exercise", "weight"}, labels = {"식사 기록", "운동 기록", "체중 기록"};
            for (int index = 0; index < types.length; index++) {
                LinearLayout cell = required(root, "home-record-" + types[index]);
                assertSame(cell, actions.getChildAt(index));
                assertButtonSurface(cell);
                assertEquals(DesignUi.dp(activity, 8), cell.getPaddingLeft());
                assertEquals(DesignUi.dp(activity, 8), cell.getPaddingRight());
                assertEquals(DesignUi.dp(activity, 12), cell.getPaddingTop());
                assertEquals(DesignUi.dp(activity, 12), cell.getPaddingBottom());
                assertEquals(DesignUi.dp(activity, 20), cell.getChildAt(0).getWidth());
                assertEquals(DesignUi.dp(activity, 20), cell.getChildAt(0).getHeight());
                TextView label = (TextView) cell.getChildAt(1);
                assertEquals(labels[index], label.getText().toString()); assertTextSizeSp(label, 12);
                assertEquals(DesignUi.dp(activity, 8), ((LinearLayout.LayoutParams) label.getLayoutParams()).topMargin);
            }
            assertEquals(DesignUi.dp(activity, 178), required(root, "home-intake-gauge").getHeight());
        });
    }

    @Test public void allThreeRecordActionsKeepTheirTypeDateAndExistingWeightEditorNavigation() {
        launch();
        for (String type : new String[]{"FOOD", "EXERCISE", "WEIGHT"}) {
            String tag = "home-record-" + type.toLowerCase(Locale.ROOT);
            scenario.onActivity(activity -> assertTrue(required(root(activity), tag).performClick()));
            awaitEditor();
            onMain(() -> {
                RecordActivity editor = editor(); assertNotNull(editor);
                assertEquals(type, editor.getIntent().getStringExtra("type"));
                assertEquals(fixture.missions.day.get().toString(), editor.getIntent().getStringExtra("date"));
                if ("WEIGHT".equals(type)) {
                    JsonObject weight = JsonParser.parseString(editor.getIntent().getStringExtra("record")).getAsJsonObject();
                    assertEquals(901, weight.get("id").getAsLong());
                    assertEquals(62.2, weight.get("weight").getAsDouble(), .001);
                } else assertNull(editor.getIntent().getStringExtra("record"));
                editor.finish();
            });
            awaitHomeResume();
            awaitState(HomeSummaryLayoutTest::ready);
        }
        assertEquals(0, fixture.writes.get());
    }

    @Test public void knownEmptyDayShowsZeroCaloriesAndMinutesWithoutInventingAWeight() {
        fixture.empty = true; launch();
        scenario.onActivity(activity -> {
            View root = root(activity);
            assertEquals("0 kcal", ((TextView) required(root, "home-exercise-value")).getText().toString());
            assertEquals("0분 운동", ((TextView) required(root, "home-exercise-detail")).getText().toString());
            assertEquals("미기록", ((TextView) required(root, "home-weight-value")).getText().toString());
            for (String meal : new String[]{"BREAKFAST", "LUNCH", "DINNER", "SNACK"}) {
                assertNotNull(exactText(required(root, "meal-group-" + meal), "미기록"));
                assertTrue(required(root, "meal-add-" + meal).isEnabled());
            }
            assertTrue(required(root, "home-record-food").isEnabled());
            assertTrue(required(root, "home-record-exercise").isEnabled());
            assertTrue(required(root, "home-record-weight").isEnabled());
        });
    }

    @Test public void unavailableDailyReadShowsUnknownExerciseInsteadOfAFalseZero() {
        fixture.failDaily = true; launch();
        scenario.onActivity(activity -> {
            View root = root(activity);
            assertEquals("—", ((TextView) required(root, "home-exercise-value")).getText().toString());
            assertEquals("", ((TextView) required(root, "home-exercise-detail")).getText().toString());
            assertNotNull(exactText(root, "기록을 확인하지 못했습니다. 연결되면 자동 갱신합니다."));
            assertNotNull(required(root, "home-record-actions"));
        });
    }

    @Test public void compactMetricsAndHorizontalRecordActionsWrapAt320DpAndLargeFont() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            previousConfiguration = new Configuration(activity.getResources().getConfiguration());
            Configuration enlarged = new Configuration(previousConfiguration); enlarged.fontScale = 1.5f;
            activity.getResources().updateConfiguration(enlarged, activity.getResources().getDisplayMetrics());
            ViewGroup content = activity.findViewById(android.R.id.content);
            View shell = content.getChildAt(0);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -1, Gravity.CENTER_HORIZONTAL);
            shell.setLayoutParams(params);
            LiveState state = state(activity); state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        scenario.onActivity(activity -> {
            View root = root(activity);
            assertEquals(1.5f, activity.getResources().getConfiguration().fontScale, .001f);
            assertTrue(required(root, "home-summary-metrics").getWidth() <= DesignUi.dp(activity, 280));
            assertTextFits(required(root, "home-exercise-summary"));
            assertTextFits(required(root, "home-weight-summary"));
            LinearLayout actions = required(root, "home-record-actions");
            assertEquals(LinearLayout.HORIZONTAL, actions.getOrientation()); assertEquals(3, actions.getChildCount());
            int previousRight = 0;
            for (int index = 0; index < actions.getChildCount(); index++) {
                View cell = actions.getChildAt(index); assertTextFits(cell);
                assertTrue("Actions must remain in one horizontal row", cell.getLeft() >= previousRight);
                assertTrue("Every action must remain an accessible touch target", cell.getHeight() >= DesignUi.dp(activity, 48));
                previousRight = cell.getRight();
            }
        });
        capture("home-summary-unified-320dp-large-font.png");
    }

    @Test public void unevenSummaryValuesKeepEqualCardEdgesAt320DpAndLargeFont() {
        fixture.missingWeight = true; fixture.exerciseCalories = 12345; launch();
        scenario.onActivity(activity -> {
            previousConfiguration = new Configuration(activity.getResources().getConfiguration());
            Configuration enlarged = new Configuration(previousConfiguration); enlarged.fontScale = 1.5f;
            activity.getResources().updateConfiguration(enlarged, activity.getResources().getDisplayMetrics());
            View shell = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
            shell.setLayoutParams(new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -1, Gravity.CENTER_HORIZONTAL));
            LiveState state = state(activity); state.changed.setValue(state.changed.getValue() + 1);
        });
        idle();
        scenario.onActivity(activity -> {
            View root = root(activity);
            TextView exercise = required(root, "home-exercise-value"), weight = required(root, "home-weight-value");
            assertEquals("12,345 kcal", exercise.getText().toString()); assertEquals("미기록", weight.getText().toString());
            assertTrue("Exercise wraps while the missing-weight label remains shorter", exercise.getLineCount() > weight.getLineCount());
            View exerciseCard = required(root, "home-exercise-summary"), weightCard = required(root, "home-weight-summary");
            assertEquals(exerciseCard.getTop(), weightCard.getTop());
            assertEquals(exerciseCard.getBottom(), weightCard.getBottom());
            assertEquals(exerciseCard.getHeight(), weightCard.getHeight());
            assertTextFits(exerciseCard); assertTextFits(weightCard);
            LinearLayout actions = required(root, "home-record-actions");
            View first = actions.getChildAt(0);
            for (int index = 1; index < actions.getChildCount(); index++) {
                View cell = actions.getChildAt(index);
                assertEquals(first.getTop(), cell.getTop()); assertEquals(first.getBottom(), cell.getBottom());
                assertEquals(first.getHeight(), cell.getHeight()); assertTextFits(cell);
            }
        });
    }

    private void launch() { scenario = ActivityScenario.launch(LiveActivity.class); awaitState(HomeSummaryLayoutTest::ready); }
    private static boolean ready(LiveState state) { return !state.loading && state.member != null && state.missionCollection != null && !state.missionBusy; }
    private void awaitState(Predicate<LiveState> predicate) {
        long deadline = SystemClock.uptimeMillis() + 10_000; AtomicBoolean result = new AtomicBoolean();
        do { scenario.onActivity(activity -> result.set(predicate.test(state(activity)))); if (result.get()) { idle(); return; } SystemClock.sleep(20); }
        while (SystemClock.uptimeMillis() < deadline);
        fail("Synthetic home did not reach the expected read-only state");
    }
    private void awaitEditor() {
        long deadline = SystemClock.uptimeMillis() + 5000; AtomicBoolean result = new AtomicBoolean();
        do { onMain(() -> result.set(editor() != null)); if (result.get()) { idle(); return; } SystemClock.sleep(20); }
        while (SystemClock.uptimeMillis() < deadline);
        fail("A home record action did not launch the production editor");
    }
    private void awaitHomeResume() {
        long deadline = SystemClock.uptimeMillis() + 5000; AtomicBoolean resumed = new AtomicBoolean();
        do {
            onMain(() -> { for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
                if (activity instanceof LiveActivity) resumed.set(true); });
            if (resumed.get()) { idle(); return; } SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Cancelling a synthetic editor must return to the existing home");
    }
    private void capture(String name) throws Exception {
        idle(); AtomicReference<Bitmap> image = new AtomicReference<>();
        scenario.onActivity(activity -> {
            View decor = activity.getWindow().getDecorView();
            Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
            decor.draw(new Canvas(bitmap)); image.set(bitmap);
        });
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(image.get().compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.get().recycle(); }
    }
    private static RecordActivity editor() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof RecordActivity) return (RecordActivity) activity;
        return null;
    }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(Activity activity) { return activity.findViewById(android.R.id.content); }
    @SuppressWarnings("unchecked") private static <T extends View> T required(View root, String tag) {
        T view = root.findViewWithTag(tag); assertNotNull("Missing view: " + tag, view); return view;
    }
    private static TextView exactText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            TextView found = exactText(((ViewGroup) view).getChildAt(index), text); if (found != null) return found;
        }
        return null;
    }
    private static int order(View parent, View target) { return order(parent, target, new int[]{0}); }
    private static int order(View current, View target, int[] index) {
        int here = index[0]++; if (current == target) return here;
        if (current instanceof ViewGroup) for (int child = 0; child < ((ViewGroup) current).getChildCount(); child++) {
            int result = order(((ViewGroup) current).getChildAt(child), target, index); if (result >= 0) return result;
        }
        return -1;
    }
    private static void assertTextFits(View view) {
        if (view instanceof TextView) {
            TextView text = (TextView) view; Layout layout = text.getLayout(); assertNotNull(layout);
            assertTrue("Text must not be clipped vertically: " + text.getText(), layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom());
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals("Text must wrap instead of truncating: " + text.getText(), 0, layout.getEllipsisCount(line));
                assertTrue("Text must fit horizontally: " + text.getText(), layout.getLineWidth(line) <= layout.getWidth() + 1);
            }
        }
        if (view instanceof ViewGroup) for (int child = 0; child < ((ViewGroup) view).getChildCount(); child++) assertTextFits(((ViewGroup) view).getChildAt(child));
    }
    private static void assertTextSizeSp(TextView text, float expected) {
        assertEquals(expected, text.getTextSize() / text.getResources().getDisplayMetrics().scaledDensity, .01f);
    }
    private static void assertButtonSurface(View view) {
        assertTrue("Pressed feedback must overlay the unchanged card", view.getForeground() instanceof RippleDrawable);
        assertTrue("The original rounded card background remains", view.getBackground() instanceof GradientDrawable);
        assertEquals(DesignUi.WHITE, ((GradientDrawable) view.getBackground()).getColor().getDefaultColor());
        assertTrue(view.isClickable()); assertTrue(view.isFocusable());
        AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
        try { assertEquals("android.widget.Button", info.getClassName().toString()); }
        finally { info.recycle(); }
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static final class Fixture extends Dispatcher {
        final MissionCollectionFixture missions = new MissionCollectionFixture();
        final AtomicInteger writes = new AtomicInteger(), unexpected = new AtomicInteger();
        volatile boolean empty, failDaily, missingWeight;
        volatile int exerciseCalories = 385;
        @Override public MockResponse dispatch(RecordedRequest request) {
            if (!"GET".equals(request.getMethod())) { writes.incrementAndGet(); return error(); }
            String path = request.getPath().split("\\?")[0];
            if (path.equals("/api/members/17")) {
                JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("profileCompleted", true);
                member.addProperty("dailyCalorieGoal", 2000); member.addProperty("goalWeight", 60); member.addProperty("initialWeight", 65); return json(member);
            }
            if (path.equals("/api/members/17/daily-records")) return failDaily ? error() : json(daily());
            if (path.equals("/api/members/17/weights/latest")) return json(empty || missingWeight ? new JsonObject() : weight());
            if (path.equals("/api/members/17/gamification/progress")) {
                JsonObject progress = new JsonObject(); progress.addProperty("currentStreak", 2); progress.addProperty("longestStreak", 7); return json(progress);
            }
            if (path.equals("/api/members/17/records/calendar")) { JsonObject calendar = new JsonObject(); calendar.add("days", new JsonArray()); return json(calendar); }
            if (path.equals("/api/members/17/community/plans")) { JsonObject plans = new JsonObject();plans.addProperty("date",missions.day.get().toString());plans.add("plans",new JsonArray());return json(plans); }
            if (path.equals("/api/members/17/chat/rooms")) { JsonObject rooms = new JsonObject();rooms.add("rooms",new JsonArray());rooms.addProperty("hasMore",false);rooms.add("nextBeforeId",JsonNull.INSTANCE);return json(rooms); }
            if (path.equals("/api/members/17/statistics") || path.equals("/api/members/17/health-summary")) return json(new JsonObject());
            if (path.equals("/api/members/17/daily-missions/today/collection") || path.equals("/api/members/17/workout-plans")) return missions.dispatch(request);
            unexpected.incrementAndGet(); return error();
        }
        private JsonObject daily() {
            JsonObject daily = new JsonObject(); daily.addProperty("date", missions.day.get().toString());
            JsonArray foods = new JsonArray();
            if (!empty) {
                JsonObject food = new JsonObject(); food.addProperty("id", 701); food.addProperty("foodName", "현미밥과 닭가슴살");
                food.addProperty("mealType", "LUNCH"); food.addProperty("date", missions.day.get().toString()); food.addProperty("calories", 620); foods.add(food);
            }
            daily.add("foods", foods); daily.add("exercises", new JsonArray()); daily.add("weight", empty || missingWeight ? JsonNull.INSTANCE : weight());
            JsonObject nutrition = new JsonObject(); nutrition.addProperty("totalCalories", empty ? 0 : 620);
            nutrition.addProperty("carbohydrate", empty ? 0 : 70); nutrition.addProperty("protein", empty ? 0 : 38); nutrition.addProperty("fat", empty ? 0 : 18); daily.add("nutritionSummary", nutrition);
            JsonObject exercise = new JsonObject(); exercise.addProperty("totalDuration", empty ? 0 : 40); exercise.addProperty("totalCaloriesBurned", empty ? 0 : exerciseCalories); daily.add("exerciseSummary", exercise);
            return daily;
        }
        private JsonObject weight() { JsonObject weight = new JsonObject(); weight.addProperty("id", 901); weight.addProperty("date", missions.day.get().toString()); weight.addProperty("weight", 62.2); return weight; }
        private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
        private static MockResponse error() { return new MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json").setBody("{\"message\":\"합성 조회 오류\"}"); }
    }
}
