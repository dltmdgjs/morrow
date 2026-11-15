package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.ChatPresentationView;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.TodayWorkoutView;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.*;

/** Actual coach UI with only synthetic memory and loopback responses. Never touches user records. */
@RunWith(AndroidJUnit4.class)
public final class WorkoutPlanJourneyTest {
    private CoachHomeFixture home;
    private WorkoutFixture workouts;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;

    @Before public void requireDisposableBuildBeforeInstallingSyntheticGateway() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        home = new CoachHomeFixture(); workouts = new WorkoutFixture(home);
        server = new MockWebServer(); server.setDispatcher(workouts);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(memory::install);
    }
    @After public void releaseAndRestoreGatewayWithoutClearingAnyAppPreferences() throws Exception {
        if (workouts != null) workouts.release(); if (home != null) home.releaseAll();
        try { if (scenario != null) scenario.close(); }
        finally { main(() -> { if (memory != null) memory.discard(); }); if (server != null) server.shutdown(); }
    }

    @Test public void emptyCoachWorkoutCardAppearsBelowMissionsAndDoesNotWrite() {
        launchCoach();
        scenario.onActivity(activity -> {
            View mission = root(activity).findViewWithTag("mission-collection");
            View workout = root(activity).findViewWithTag("today-workout");
            assertNotNull(mission); assertNotNull(workout); assertSame(mission.getParent(), workout.getParent());
            ViewGroup parent = (ViewGroup) mission.getParent(); assertTrue(parent.indexOfChild(workout) > parent.indexOfChild(mission));
            assertTrue(allText(workout).contains("오늘의 운동")); assertNotNull(workout.findViewWithTag("workout-recommend"));
        });
        assertEquals(0, workouts.creates.get()); assertEquals(0, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void decliningCreationDoesNotCreateAPlanOrAnExerciseRecord() {
        openRecommendation(); clickCreate();
        onView(withText(containsString("오늘의 운동에 추가돼요. 완료 체크하면 계획 시간으로 기록돼요.")))
                .inRoot(isDialog()).check((view, missing) -> { if (missing != null) throw missing; });
        onView(withText("나중에")).perform(click());
        assertEquals(0, workouts.creates.get()); assertEquals(0, workouts.completes.get());
        scenario.onActivity(activity -> assertTrue(state(activity).workoutPlans.plans.isEmpty())); assertNoOtherWrites();
    }

    @Test public void confirmedCreationSendsOnlyMessageAndDateAndShowsUncheckedItems() {
        openRecommendation(); clickCreate(); onView(withText("계획 만들기")).perform(click());
        await(state -> !state.workoutBusy && state.workoutPlans != null && state.workoutPlans.plans.size() == 1);
        assertEquals(1, workouts.creates.get()); assertEquals(0, workouts.completes.get());
        JsonObject submitted = workouts.lastCreate.get(); assertEquals(2, submitted.size());
        assertEquals(12L, submitted.get("sourceMessageId").getAsLong()); assertEquals(workouts.day.toString(), submitted.get("date").getAsString());
        scenario.onActivity(activity -> {
            View action = root(activity).findViewWithTag("chat-create-workout-plan"); assertNotNull(action); assertFalse(action.isEnabled());
            assertTrue(((TextView) action).getText().toString().contains("추가됨")); state(activity).closeChat();
        });
        await(state -> !state.chatOpen && !state.roomsLoading);
        scenario.onActivity(activity -> {
            assertNotNull(root(activity).findViewWithTag("workout-plan-61"));
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            assertNotNull(root(activity).findViewWithTag("workout-complete-611"));
        }); assertNoOtherWrites();
    }

    @Test public void checkCompletionCreatesOneRecordAndRefreshesDailyCaloriesAndCalendar() {
        workouts.seedPlan(); launchCoach(); int dailyReads = workouts.dailyGets.get(), calendarReads = workouts.calendarGets.get();
        complete(611);
        await(state -> !state.workoutBusy && !state.loading && state.workoutPlans.plans.get(0).items.get(0).completed
                && state.todayRecord != null && state.todayRecord.getAsJsonObject("exerciseSummary").get("totalCaloriesBurned").getAsInt() == 112
                && state.recentCalendar.summary != null && state.recentCalendar.summary.day(workouts.day).hasExercise);
        assertEquals(1, workouts.completes.get()); assertTrue(workouts.dailyGets.get() > dailyReads); assertTrue(workouts.calendarGets.get() > calendarReads);
        assertEquals("/api/members/17/workout-plans/61/items/611/complete", workouts.lastCompletePath.get());
        assertEquals(1, workouts.lastComplete.get().size()); assertEquals(workouts.day.toString(), workouts.lastComplete.get().get("date").getAsString());
        scenario.onActivity(activity -> {
            WorkoutPlans.Item item = state(activity).workoutPlans.plans.get(0).items.get(0);
            assertEquals(Long.valueOf(801), item.exerciseRecordId); assertEquals(Integer.valueOf(112), item.caloriesBurned);
            View checkbox = root(activity).findViewWithTag("workout-complete-611"); assertFalse(checkbox.isEnabled());
            AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain(); checkbox.onInitializeAccessibilityNodeInfo(info);
            assertTrue(info.isCheckable()); assertTrue(info.isChecked()); info.recycle();
            assertTrue(allText(root(activity).findViewWithTag("workout-item-611")).contains("112 kcal"));
            checkbox.performClick();
        });
        assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void inFlightCompletionBlocksDoubleTapAndOtherItemsUntilServerConfirms() {
        workouts.seedPlan(); workouts.hold.set(true); launchCoach();
        openCompletion(611);
        onView(withId(android.R.id.button1)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            view.performClick(); view.performClick();
        });
        await(state -> state.workoutBusy && workouts.started.getCount() == 0);
        scenario.onActivity(activity -> {
            root(activity).findViewWithTag("workout-complete-612").performClick();
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            assertEquals(611, state(activity).workoutBusyItemId);
            assertFalse(root(activity).findViewWithTag("workout-complete-611").isEnabled());
            assertFalse(root(activity).findViewWithTag("workout-complete-612").isEnabled());
        });
        assertEquals(1, workouts.completes.get()); workouts.release();
        await(state -> !state.workoutBusy && state.workoutPlans.plans.get(0).items.get(0).completed);
        assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void completionPromptExplainsAutomaticRecordingAndEveryDismissRouteWritesNothing() throws Exception {
        workouts.seedPlan(); launchCoach();
        JsonObject before = workouts.current.get().deepCopy();
        for (int route = 0; route < 4; route++) {
            openCompletion(611);
            AtomicReference<View> surface = new AtomicReference<>();
            onView(withTagValue(is((Object) "workout-completion-dialog"))).inRoot(isDialog()).check((view, error) -> {
                if (error != null) throw error;
                surface.set(view);
                String words = allText(view);
                assertTrue(words.contains("운동을 완료했나요?"));
                assertTrue(words.contains("가볍게 걷기")); assertTrue(words.contains("25분"));
                assertTrue(words.contains("계획 시간으로 운동 기록에 저장돼요."));
                Rect popup = visible(view), frame = new Rect(); view.getWindowVisibleDisplayFrame(frame);
                assertTrue(frame.contains(popup));
                assertEquals("Completion prompt is centered vertically rather than a bottom sheet", frame.exactCenterY(), popup.exactCenterY(), DesignUi.dp(view.getContext(), 8));
                assertEquals(frame.exactCenterX(), popup.exactCenterX(), DesignUi.dp(view.getContext(), 2));
                Rect cancel = visible(view.findViewWithTag("workout-completion-cancel"));
                Rect confirm = visible(view.findViewWithTag("workout-completion-confirm"));
                assertTrue("The confirmation remains on the physical right", cancel.right <= confirm.left);
                assertEquals(cancel.top, confirm.top); assertEquals(cancel.bottom, confirm.bottom);
            });
            assertEquals("Opening a checkbox prompt must never record an exercise", 0, workouts.completes.get());
            scenario.onActivity(activity -> assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed));
            if (route == 0) {
                captureIfRequested("workout-completion-center-synthetic.png");
                onView(withTagValue(is((Object) "workout-completion-cancel"))).inRoot(isDialog()).perform(click());
            } else if (route == 1) onView(withTagValue(is((Object) "workout-completion-close"))).inRoot(isDialog()).perform(click());
            else if (route == 2) {
                Rect[] bounds = {null}, frame = {null};
                main(() -> { bounds[0] = visible(surface.get()); frame[0] = new Rect(); surface.get().getWindowVisibleDisplayFrame(frame[0]); });
                assertTrue(bounds[0].top > frame[0].top);
                touch(frame[0].exactCenterX(), (frame[0].top + bounds[0].top) / 2f);
            } else InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            settle();
            onView(withTagValue(is((Object) "workout-completion-dialog"))).check(doesNotExist());
            assertEquals(before, workouts.current.get()); assertEquals(0, workouts.completes.get());
            assertEquals(0, workouts.creates.get()); assertNoOtherWrites();
        }
    }

    @Test public void completionKeepsTheSelectedWorkoutAtTheSameViewportPositionWhileSavingAndRefreshing() throws Exception {
        workouts.seedLongPlan(); workouts.hold.set(true); launchCoach();
        Viewport before = placeWorkoutInViewport(611);
        openCompletion(611);
        assertEquals(0, workouts.completes.get());
        confirmCompletion();
        await(state -> state.workoutBusy && workouts.started.getCount() == 0);
        assertViewportStable(before);
        workouts.release();
        await(state -> !state.workoutBusy && !state.loading && state.workoutPlans.plans.get(0).items.get(0).completed
                && state.todayRecord.getAsJsonObject("exerciseSummary").get("totalCaloriesBurned").getAsInt() == 112);
        assertViewportStable(before);
        assertEquals("/api/members/17/workout-plans/61/items/611/complete", workouts.lastCompletePath.get());
        assertEquals(1, workouts.completes.get());
        int planReads = workouts.gets.get();
        scenario.onActivity(activity -> state(activity).loadWorkoutPlans());
        await(state -> !state.workoutBusy && workouts.gets.get() > planReads);
        assertViewportStable(before);
        captureIfRequested("workout-completion-preserved-position-synthetic.png");
        assertNoOtherWrites();
    }

    @Test public void failedCompletionKeepsTheSelectedWorkoutVisibleAndUnchecked() {
        workouts.seedLongPlan(); workouts.completeFailure = 503; launchCoach();
        Viewport before = placeWorkoutInViewport(611); complete(611);
        await(state -> !state.workoutBusy && !state.workoutError.isEmpty());
        assertViewportStable(before);
        scenario.onActivity(activity -> {
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            assertTrue(root(activity).findViewWithTag("workout-complete-611").isEnabled());
        });
        assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void recreatingWithThePromptOpenClosesItWithoutCompletingAnyWorkout() {
        workouts.seedPlan(); launchCoach(); JsonObject before = workouts.current.get().deepCopy();
        openCompletion(611); AtomicReference<View> previousSurface = new AtomicReference<>();
        onView(withTagValue(is((Object) "workout-completion-dialog"))).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error; previousSurface.set(view); assertTrue(view.isAttachedToWindow());
        });
        scenario.recreate();
        await(state -> !state.workoutBusy && !state.loading && state.workoutPlans != null);
        main(() -> assertFalse("The old activity must not retain its dialog window", previousSurface.get().isAttachedToWindow()));
        onView(withTagValue(is((Object) "workout-completion-dialog"))).check(doesNotExist());
        assertEquals(before, workouts.current.get()); assertEquals(0, workouts.completes.get());
        assertEquals(0, workouts.creates.get()); assertNoOtherWrites();
    }

    @Test public void serverFailureLeavesItemUncheckedAndOffersAnExplicitRefresh() {
        workouts.seedPlan(); workouts.completeFailure = 503; launchCoach(); complete(611);
        await(state -> !state.workoutBusy && !state.workoutError.isEmpty());
        scenario.onActivity(activity -> {
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            assertNotNull(root(activity).findViewWithTag("workout-error")); assertNotNull(root(activity).findViewWithTag("workout-refresh"));
        }); assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void missingWeightOffersWeightEntryButNeverChecksOrInventsCalories() {
        workouts.seedPlan(); workouts.completeFailure = 422; launchCoach(); complete(611);
        await(state -> !state.workoutBusy && state.workoutWeightRequired);
        scenario.onActivity(activity -> {
            WorkoutPlans.Item item = state(activity).workoutPlans.plans.get(0).items.get(0);
            assertFalse(item.completed); assertNull(item.caloriesBurned); assertNull(item.exerciseRecordId);
            assertNotNull(root(activity).findViewWithTag("workout-record-weight"));
            assertFalse(allText(root(activity).findViewWithTag("workout-item-611")).contains("0 kcal"));
        });
        int planReads = workouts.gets.get();
        scenario.onActivity(activity -> state(activity).loadWorkoutPlans());
        await(state -> !state.workoutBusy && workouts.gets.get() > planReads);
        scenario.onActivity(activity -> {
            assertTrue("A reconciliation GET cannot prove that missing weight was supplied", state(activity).workoutWeightRequired);
            assertTrue(state(activity).workoutError.contains("체중"));
            assertNotNull(root(activity).findViewWithTag("workout-record-weight"));
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            state(activity).reload();
        });
        await(state -> !state.workoutBusy && !state.loading);
        scenario.onActivity(activity -> {
            assertTrue("An ordinary home reload must preserve the weight-entry recovery action", state(activity).workoutWeightRequired);
            assertNotNull(root(activity).findViewWithTag("workout-record-weight"));
            assertTrue("Workout validation errors must stay separate from home data failures", state(activity).error.isEmpty());
        }); assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void malformedCompletionCannotMarkAnItemCompletedWithoutARecord() {
        workouts.seedPlan(); workouts.malformedCompletion = true; launchCoach(); complete(611);
        await(state -> !state.workoutBusy && !state.workoutError.isEmpty());
        scenario.onActivity(activity -> assertFalse(state(activity).workoutPlans.plans.get(0).items.get(0).completed));
        assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void lostSuccessResponseRecoversByReadWithoutRepostingAnExercise() {
        workouts.seedPlan(); workouts.failAfterApplying = true; launchCoach(); int reads = workouts.gets.get(); complete(611);
        await(state -> !state.workoutBusy && !state.loading && state.workoutPlans.plans.get(0).items.get(0).completed
                && state.todayRecord.getAsJsonObject("exerciseSummary").get("totalCaloriesBurned").getAsInt() == 112);
        assertEquals(1, workouts.completes.get()); assertTrue(workouts.gets.get() > reads);
        scenario.onActivity(activity -> { assertEquals("", state(activity).workoutError); assertFalse(root(activity).findViewWithTag("workout-complete-611").isEnabled()); });
        assertNoOtherWrites();
    }

    @Test public void duplicateSourcePlanGuardAvoidsCreatingASecondChecklist() {
        workouts.seedPlan(); openRecommendation();
        scenario.onActivity(activity -> {
            View action = root(activity).findViewWithTag("chat-create-workout-plan"); assertFalse(action.isEnabled());
            action.performClick(); state(activity).createWorkoutPlan(12L, workouts.day);
        });
        assertEquals(0, workouts.creates.get()); assertEquals(0, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void backgroundedCompletionIsConfirmedOnResumeWithoutRepeatingTheWrite() {
        workouts.seedPlan(); workouts.hold.set(true); launchCoach(); complete(611);
        await(state -> state.workoutBusy && workouts.started.getCount() == 0);
        scenario.moveToState(Lifecycle.State.CREATED); workouts.release();
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (workouts.completedCount() == 0 && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20);
        assertEquals(1, workouts.completedCount()); scenario.moveToState(Lifecycle.State.RESUMED);
        await(state -> !state.workoutBusy && !state.loading && state.workoutPlans.plans.get(0).items.get(0).completed
                && state.todayRecord.getAsJsonObject("exerciseSummary").get("totalCaloriesBurned").getAsInt() == 112);
        assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void restartingActivityRestoresPersistedChecklistWithoutRepeatingCreateOrCompletion() {
        workouts.seedPlan(); launchCoach(); complete(611);
        await(state -> !state.workoutBusy && state.workoutPlans.plans.get(0).items.get(0).completed);
        scenario.close(); scenario = null; launchCoach();
        scenario.onActivity(activity -> {
            assertEquals(61, state(activity).workoutPlans.plans.get(0).id);
            assertTrue(state(activity).workoutPlans.plans.get(0).items.get(0).completed);
            assertFalse(state(activity).workoutPlans.plans.get(0).items.get(1).completed);
        }); assertEquals(0, workouts.creates.get()); assertEquals(1, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void detachedChatActionCannotCreateFromAnotherConversation() {
        openRecommendation(); AtomicReference<View> old = new AtomicReference<>();
        scenario.onActivity(activity -> { old.set(root(activity).findViewWithTag("chat-create-workout-plan")); state(activity).openChat(202L, "다른 대화"); });
        await(state -> !state.chatLoading && Long.valueOf(202).equals(state.roomId));
        scenario.onActivity(activity -> old.get().performClick());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertEquals(0, workouts.creates.get()); assertEquals(0, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void textOnlyRecommendationDoesNotExposeACatalogPlanAction() {
        workouts.textOnly = true; openRecommendation();
        scenario.onActivity(activity -> {
            assertNull(root(activity).findViewWithTag("chat-create-workout-plan"));
            assertTrue(allText(root(activity)).contains("오늘은 가볍게 움직여 보세요."));
        }); assertEquals(0, workouts.creates.get()); assertEquals(0, workouts.completes.get()); assertNoOtherWrites();
    }

    @Test public void checklistAndProposalFitLargeFontsAndUseAccessibleCheckboxes() {
        main(() -> {
            Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
            Configuration config = new Configuration(target.getResources().getConfiguration()); config.fontScale = 1.8f;
            context.applyOverrideConfiguration(config); WorkoutPlans parsed = WorkoutPlans.parse(WorkoutFixture.collection(workouts.day, true));
            AtomicInteger checks = new AtomicInteger(); TodayWorkoutView card = new TodayWorkoutView(context);
            card.update(parsed, false, 0, "", false, new TodayWorkoutView.Listener() {
                public void onComplete(WorkoutPlans.Plan plan, WorkoutPlans.Item item) { assertEquals(61, plan.id); assertEquals(611, item.id); checks.incrementAndGet(); }
                public void onRefresh() { fail("no refresh needed"); } public void onRecordWeight() { fail("no weight needed"); } public void onRecommend() { fail("already planned"); }
            });
            measure(card, context); assertFits(card); View checkbox = card.findViewWithTag("workout-complete-611");
            assertTrue(checkbox.getWidth() >= DesignUi.dp(context, 48)); assertTrue(checkbox.getHeight() >= DesignUi.dp(context, 48));
            checkbox.performClick(); assertEquals(1, checks.get()); capture(card, "workout-checklist-large-font-synthetic.png");
            ChatPresentationView proposal = new ChatPresentationView(context, ChatPresentation.parse(workouts.presentation()), null, null, block -> { });
            measure(proposal, context); assertFits(proposal); assertNotNull(proposal.findViewWithTag("chat-create-workout-plan"));
            assertFalse(allText(proposal).contains("오늘의 운동으로 만들까요?"));
            assertFalse(allText(proposal).contains("계획만 저장됩니다."));
            capture(proposal, "workout-proposal-large-font-synthetic.png");
        }); assertEquals(0, workouts.completes.get()); assertEquals(0, workouts.creates.get());
    }

    private void launchCoach() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        await(state -> !state.loading && !state.workoutBusy && state.workoutPlans != null && state.missionCollection != null && !state.missionBusy);
        onView(withTagValue(is("nav-coach"))).perform(click());
    }
    private void openRecommendation() {
        launchCoach(); scenario.onActivity(activity -> state(activity).openChat(201L, CoachHomeFixture.FIRST_TITLE));
        await(state -> state.chatOpen && !state.chatLoading && state.messages.size() == 2);
    }
    private void clickCreate() { scenario.onActivity(activity -> root(activity).findViewWithTag("chat-create-workout-plan").performClick()); }
    private void openCompletion(long item) { scenario.onActivity(activity -> root(activity).findViewWithTag("workout-complete-" + item).performClick()); }
    private void confirmCompletion() { onView(withTagValue(is((Object) "workout-completion-confirm"))).inRoot(isDialog()).perform(click()); }
    private void complete(long item) { openCompletion(item); assertEquals("Only confirmation may send a completion", 0, workouts.completes.get()); confirmCompletion(); }

    private static final class Viewport {
        final long item; final int top, scrollY;
        Viewport(long item, int top, int scrollY) { this.item = item; this.top = top; this.scrollY = scrollY; }
    }
    private Viewport placeWorkoutInViewport(long item) {
        onView(withTagValue(is((Object) ("workout-complete-" + item)))).perform(scrollTo());
        scenario.onActivity(activity -> {
            View row = root(activity).findViewWithTag("workout-item-" + item); ScrollView viewport = parentScroll(row);
            int[] rowPoint = new int[2], viewportPoint = new int[2]; row.getLocationOnScreen(rowPoint); viewport.getLocationOnScreen(viewportPoint);
            viewport.scrollTo(0, viewport.getScrollY() + rowPoint[1] - viewportPoint[1] - viewport.getHeight() / 3);
        });
        settle(); AtomicReference<Viewport> result = new AtomicReference<>();
        scenario.onActivity(activity -> {
            View row = root(activity).findViewWithTag("workout-item-" + item); ScrollView viewport = parentScroll(row); int[] point = new int[2]; row.getLocationOnScreen(point);
            assertTrue("Fixture must start well below the top of coach home", viewport.getScrollY() > DesignUi.dp(activity, 80));
            assertTrue(visible(row).height() > 0); result.set(new Viewport(item, point[1], viewport.getScrollY()));
        }); return result.get();
    }
    private void assertViewportStable(Viewport before) {
        // Include posted layout restores and the subsequent daily-record/calendar read renders.
        for (int sample = 0; sample < 4; sample++) {
            settle(); scenario.onActivity(activity -> {
                View row = root(activity).findViewWithTag("workout-item-" + before.item); assertNotNull(row);
                ScrollView viewport = parentScroll(row); int[] point = new int[2]; row.getLocationOnScreen(point);
                assertEquals("Selected workout must not jump when the card is rebuilt", before.top, point[1], DesignUi.dp(activity, 8));
                assertTrue("Checking a workout must not reset the coach scroll to the top", viewport.getScrollY() > DesignUi.dp(activity, 80));
                assertTrue(visible(row).height() > 0);
            });
        }
    }
    private static ScrollView parentScroll(View view) {
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) if (parent instanceof ScrollView) return (ScrollView) parent;
        throw new AssertionError("Workout row must belong to the coach viewport");
    }
    private static Rect visible(View view) { Rect bounds = new Rect(); assertNotNull(view); assertTrue(view.getGlobalVisibleRect(bounds)); return bounds; }
    private static void settle() { SystemClock.sleep(100); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void touch(float x, float y) {
        long down = SystemClock.uptimeMillis(); inject(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(60); inject(down, MotionEvent.ACTION_UP, x, y);
    }
    private static void inject(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); } finally { event.recycle(); }
    }
    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("workoutConfirmationScreenshots"))) return;
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext(); assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { bitmap.recycle(); }
    }
    private void await(Predicate<LiveState> predicate) {
        AtomicBoolean done = new AtomicBoolean(); AtomicReference<String> debug = new AtomicReference<>(""); long deadline = SystemClock.uptimeMillis() + 10000;
        while (!done.get() && SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> { LiveState state = state(activity); done.set(predicate.test(state));
                debug.set("loading=" + state.loading + ", workoutBusy=" + state.workoutBusy + ", workoutError=" + state.workoutError
                        + ", plans=" + (state.workoutPlans == null ? "null" : state.workoutPlans.plans.size()) + ", creates=" + workouts.creates + ", completes=" + workouts.completes); });
            if (!done.get()) SystemClock.sleep(20);
        }
        assertTrue("synthetic workout state did not settle: " + debug.get(), done.get()); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void assertNoOtherWrites() { assertEquals(0, workouts.unexpectedWrites.get()); assertEquals(0, home.missions.recordWrites.get()); assertEquals(0, home.missions.completes.get()); }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static String allText(View view) {
        StringBuilder out = new StringBuilder(); if (view instanceof TextView) out.append(((TextView) view).getText());
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) out.append(' ').append(allText(((ViewGroup) view).getChildAt(index)));
        return out.toString();
    }
    private static void measure(View view, Context context) {
        view.measure(View.MeasureSpec.makeMeasureSpec(DesignUi.dp(context, 272), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, view.getMeasuredWidth(), view.getMeasuredHeight());
    }
    private static void assertFits(View view) {
        if (view instanceof TextView) {
            TextView text = (TextView) view; Layout layout = text.getLayout();
            if (layout != null) for (int line = 0; line < layout.getLineCount(); line++) {
                int start = layout.getLineStart(line), visibleEnd = layout.getLineVisibleEnd(line), end = layout.getLineEnd(line);
                String diagnostic = "text overflow: " + text.getText() + "; line=" + line
                        + ", fullWidth=" + layout.getLineWidth(line) + ", visibleWidth=" + layout.getLineMax(line)
                        + ", layoutWidth=" + layout.getWidth()
                        + ", viewContentWidth=" + (text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight())
                        + ", start=" + start + ", visibleEnd=" + visibleEnd + ", end=" + end
                        + ", lineText=[" + text.getText().subSequence(start, end).toString().replace(" ", "[space]").replace("\n", "[newline]")
                        + "], trailing=[" + text.getText().subSequence(visibleEnd, end).toString().replace(" ", "[space]").replace("\n", "[newline]") + "]";
                // getLineWidth includes invisible trailing spaces (e.g. 650px for 638px of
                // visible text in a 640px line). Check actual visible extent against both
                // the layout and the view, without accepting clipped visible characters.
                int available = Math.min(layout.getWidth(), text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight());
                assertTrue(diagnostic, layout.getLineMax(line) <= available + 2);
            }
        }
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) assertFits(((ViewGroup) view).getChildAt(index));
    }
    private static void capture(View view, String name) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try { Canvas canvas = new Canvas(bitmap); canvas.drawColor(DesignUi.BG); view.draw(canvas);
            try (FileOutputStream out = new FileOutputStream(new File(view.getContext().getCacheDir(), name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); }
            catch (java.io.IOException error) { throw new AssertionError(error); }
        } finally { bitmap.recycle(); }
    }

    private static final class WorkoutFixture extends Dispatcher {
        final CoachHomeFixture home; final LocalDate day = LocalDate.now(ZoneId.of("Asia/Seoul"));
        final AtomicReference<JsonObject> current = new AtomicReference<>(collection(day, false));
        final AtomicReference<JsonObject> lastCreate = new AtomicReference<>(), lastComplete = new AtomicReference<>();
        final AtomicReference<String> lastCompletePath = new AtomicReference<>();
        final AtomicInteger gets = new AtomicInteger(), creates = new AtomicInteger(), completes = new AtomicInteger(), unexpectedWrites = new AtomicInteger();
        final AtomicInteger dailyGets = new AtomicInteger(), calendarGets = new AtomicInteger();
        final AtomicBoolean hold = new AtomicBoolean(); final CountDownLatch started = new CountDownLatch(1), released = new CountDownLatch(1);
        volatile int completeFailure; volatile boolean malformedCompletion, textOnly, failAfterApplying;
        WorkoutFixture(CoachHomeFixture home) { this.home = home; }
        void seedPlan() { current.set(collection(day, true)); }
        void seedLongPlan() {
            seedPlan(); JsonObject value = current.get().deepCopy(), plan = value.getAsJsonArray("plans").get(0).getAsJsonObject(); JsonArray items = plan.getAsJsonArray("items");
            for (int index = 2; index < 5; index++) {
                JsonObject item = items.get(1).getAsJsonObject().deepCopy(); item.addProperty("id", 611 + index); item.addProperty("exerciseMasterId", 91 + index);
                item.addProperty("name", "합성 운동 " + (index + 1)); items.add(item);
            }
            plan.addProperty("totalCount", items.size()); plan.addProperty("totalMinutes", 85);
            // Keep each plan inside the production five-item contract while leaving enough
            // content below the selected row to distinguish a jump from unavoidable end clamping.
            JsonObject another = plan.deepCopy(); another.addProperty("id", 62); another.addProperty("sourceMessageId", 13);
            another.addProperty("title", "추가 합성 운동");
            for (JsonElement row : another.getAsJsonArray("items")) {
                JsonObject item = row.getAsJsonObject(); item.addProperty("id", item.get("id").getAsLong() + 10);
            }
            value.getAsJsonArray("plans").add(another); current.set(value);
        }
        void release() { released.countDown(); }
        JsonObject presentation() {
            JsonObject value = new JsonObject(); value.addProperty("version", 1); JsonArray blocks = new JsonArray(); JsonObject block = new JsonObject();
            block.addProperty("type", "WORKOUT_OPTIONS"); block.addProperty("title", "오늘 추천 운동"); block.addProperty("startDate", day.toString()); block.addProperty("endDate", day.toString());
            JsonArray selections = new JsonArray(); for (JsonElement item : collection(day, true).getAsJsonArray("plans").get(0).getAsJsonObject().getAsJsonArray("items")) {
                JsonObject selection = item.getAsJsonObject().deepCopy(); selection.remove("id"); selection.remove("completed"); selection.remove("exerciseRecordId"); selection.remove("caloriesBurned"); selection.remove("completedAt"); selections.add(selection);
            }
            block.add("workouts", selections); blocks.add(block); value.add("blocks", blocks); return value;
        }
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getPath().split("\\?")[0]; String method = request.getMethod();
            if (path.equals("/api/members/17/workout-plans")) {
                if ("GET".equals(method)) { gets.incrementAndGet(); if (!day.toString().equals(request.getRequestUrl().queryParameter("date"))) return error(400, "INVALID_DATE"); return json(current.get().deepCopy()); }
                if ("POST".equals(method)) {
                    creates.incrementAndGet(); JsonObject payload = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); lastCreate.set(payload);
                    if (payload.size() != 2 || payload.get("sourceMessageId").getAsLong() != 12 || !day.toString().equals(payload.get("date").getAsString())) return error(400, "INVALID_CREATE");
                    boolean newPlan = current.get().getAsJsonArray("plans").isEmpty(); if (newPlan) seedPlan(); return json(current.get().deepCopy()).setResponseCode(newPlan ? 201 : 200);
                }
            }
            if (path.matches("/api/members/17/workout-plans/61/items/(611|612)/complete") && "POST".equals(method)) {
                completes.incrementAndGet(); lastCompletePath.set(path); JsonObject payload = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); lastComplete.set(payload);
                if (payload.size() != 1 || !day.toString().equals(payload.get("date").getAsString())) return error(400, "INVALID_COMPLETE");
                if (hold.get()) { started.countDown(); try { if (!released.await(30, TimeUnit.SECONDS)) return error(503, "SYNTHETIC_WAIT"); } catch (InterruptedException error) { Thread.currentThread().interrupt(); return error(503, "SYNTHETIC_WAIT"); } }
                if (completeFailure != 0) return error(completeFailure, completeFailure == 422 ? "EXERCISE_WEIGHT_REQUIRED" : "SYNTHETIC_FAILURE");
                JsonObject updated = current.get().deepCopy(); JsonObject plan = updated.getAsJsonArray("plans").get(0).getAsJsonObject();
                int index = path.contains("/611/") ? 0 : 1; JsonObject item = plan.getAsJsonArray("items").get(index).getAsJsonObject();
                item.addProperty("completed", true); item.addProperty("exerciseRecordId", 801 + index); item.addProperty("caloriesBurned", index == 0 ? 112 : 100);
                item.addProperty("completedAt", day + "T03:30:00Z"); int completed = 0; for (JsonElement row : plan.getAsJsonArray("items")) if (row.getAsJsonObject().get("completed").getAsBoolean()) completed++;
                plan.addProperty("completedCount", completed);
                if (malformedCompletion) { item.add("exerciseRecordId", JsonNull.INSTANCE); return json(updated); }
                current.set(updated); if (failAfterApplying) return error(503, "SYNTHETIC_LOST_RESPONSE"); return json(updated.deepCopy());
            }
            if (path.equals("/api/members/17/chat/rooms/201/messages") && "GET".equals(method)) {
                JsonArray messages = new JsonArray(); JsonObject user = new JsonObject(); user.addProperty("id", 11); user.addProperty("role", "USER"); user.addProperty("content", "운동을 추천해줘."); user.addProperty("responseStatus", "COMPLETED"); messages.add(user);
                JsonObject assistant = new JsonObject(); assistant.addProperty("id", 12); assistant.addProperty("role", "ASSISTANT"); assistant.addProperty("content", "오늘은 가볍게 움직여 보세요.");
                if (!textOnly) assistant.add("presentation", presentation()); messages.add(assistant); JsonObject response = new JsonObject(); response.add("messages", messages); response.addProperty("hasMore", false); response.add("nextBeforeId", JsonNull.INSTANCE); return json(response);
            }
            if (path.equals("/api/members/17/daily-records") && "GET".equals(method)) { dailyGets.incrementAndGet(); return json(daily()); }
            if (path.equals("/api/members/17/records/calendar") && "GET".equals(method)) {
                calendarGets.incrementAndGet(); JsonObject value = new JsonObject(); JsonArray days = new JsonArray(); JsonObject row = new JsonObject();
                row.addProperty("date", day.toString()); row.addProperty("hasFood", false); row.addProperty("hasExercise", completedCount() > 0); row.addProperty("hasWeight", false); days.add(row); value.add("days", days); return json(value);
            }
            if (!"GET".equals(method) && !path.contains("/chat/") && !path.contains("daily-missions")) { unexpectedWrites.incrementAndGet(); return error(400, "UNEXPECTED_WRITE"); }
            return home.dispatch(request);
        }
        private int completedCount() { JsonArray plans = current.get().getAsJsonArray("plans"); return plans.isEmpty() ? 0 : plans.get(0).getAsJsonObject().get("completedCount").getAsInt(); }
        private JsonObject daily() {
            JsonObject value = new JsonObject(); value.addProperty("date", day.toString()); value.add("foods", new JsonArray()); value.add("weight", JsonNull.INSTANCE);
            JsonObject nutrition = new JsonObject(); nutrition.addProperty("totalCalories", 0); nutrition.addProperty("carbohydrate", 0); nutrition.addProperty("protein", 0); nutrition.addProperty("fat", 0); value.add("nutritionSummary", nutrition);
            JsonArray records = new JsonArray(); int minutes = 0, calories = 0; JsonArray plans = current.get().getAsJsonArray("plans");
            if (!plans.isEmpty()) for (JsonElement element : plans.get(0).getAsJsonObject().getAsJsonArray("items")) {
                JsonObject item = element.getAsJsonObject(); if (!item.get("completed").getAsBoolean()) continue;
                JsonObject record = new JsonObject(); record.addProperty("id", item.get("exerciseRecordId").getAsLong()); record.addProperty("exerciseName", item.get("name").getAsString());
                record.addProperty("duration", item.get("durationMinutes").getAsInt()); record.addProperty("caloriesBurned", item.get("caloriesBurned").getAsInt()); records.add(record);
                minutes += item.get("durationMinutes").getAsInt(); calories += item.get("caloriesBurned").getAsInt();
            }
            value.add("exercises", records); JsonObject summary = new JsonObject(); summary.addProperty("totalDuration", minutes); summary.addProperty("totalCaloriesBurned", calories); value.add("exerciseSummary", summary); return value;
        }
        static JsonObject collection(LocalDate date, boolean planned) {
            JsonObject value = new JsonObject(); value.addProperty("date", date.toString()); JsonArray plans = new JsonArray();
            if (planned) { JsonObject plan = new JsonObject(); plan.addProperty("id", 61); plan.addProperty("date", date.toString()); plan.addProperty("sourceMessageId", 12); plan.addProperty("title", "오늘의 운동");
                JsonArray items = new JsonArray(); String[] names = {"가볍게 걷기", "실내 자전거"}; int[] durations = {25, 15};
                for (int index = 0; index < 2; index++) { JsonObject item = new JsonObject(); item.addProperty("id", 611 + index); item.addProperty("exerciseMasterId", 91 + index); item.addProperty("name", names[index]);
                    item.addProperty("durationMinutes", durations[index]); item.addProperty("reason", "몸 상태에 맞게 무리하지 않고 움직여요."); item.addProperty("completed", false);
                    item.add("exerciseRecordId", JsonNull.INSTANCE); item.add("caloriesBurned", JsonNull.INSTANCE); item.add("completedAt", JsonNull.INSTANCE); items.add(item); }
                plan.add("items", items); plan.addProperty("completedCount", 0); plan.addProperty("totalCount", 2); plan.addProperty("totalMinutes", 40); plans.add(plan); }
            value.add("plans", plans); return value;
        }
        private static MockResponse json(JsonObject value) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString()); }
        private static MockResponse error(int status, String code) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                .setBody("{\"code\":\"" + code + "\",\"message\":\"합성 운동 계획 오류\"}"); }
    }
}
