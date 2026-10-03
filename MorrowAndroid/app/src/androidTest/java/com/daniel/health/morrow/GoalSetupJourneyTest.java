package com.daniel.health.morrow;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.EditText;
import android.widget.ScrollView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.hamcrest.Matcher;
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
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/**
 * Opt-in, real-HTTP onboarding checks for the disposable e2e package and isolated 18090 server.
 * Each test signs up a fresh runtime-only account. No production session, fake preview response,
 * injected result, AI request, location permission, or paid external service is used.
 */
@RunWith(AndroidJUnit4.class)
public final class GoalSetupJourneyTest {
    private static final String TEST_SERVER = "http://10.0.2.2:18090/";
    private static final String CALORIE_FIELD = "하루 목표 칼로리 (kcal)";
    private static final String ACTIVITY_LABEL = "보통 · 규칙적인 활동";
    private static final String TEST_NAME = "목표 설정 테스트";
    private HealthGateway api;
    private ActivityScenario<ProfileActivity> launcher;
    private Context targetContext;
    private JsonObject originalMember;
    private boolean captureEnabled;
    private final LocalDate today = LocalDate.now();

    @Before public void signUpDisposableAccountAndOpenProfile() throws Exception {
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("Only the disposable e2e package may run this journey",
                targetContext.getPackageName().startsWith("com.daniel.health.morrow.e2e"));
        assertEquals("Only the isolated local test server may be used", TEST_SERVER, BuildConfig.API_BASE_URL);
        api = HealthGateway.get(targetContext);
        assertEquals(TEST_SERVER, api.getBaseUrl());
        captureEnabled = "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("capture", "false"));
        if (api.hasSession()) GoalSetupJourneyTest.<Void>request(callback -> api.logout(callback));

        String email = "morrow-goals-" + UUID.randomUUID() + "@example.invalid";
        String password = "Aa9!" + UUID.randomUUID();
        // Credentials never enter an Espresso action description, saved fixture, or screenshot.
        GoalSetupJourneyTest.<JsonObject>request(callback -> api.signup(email, password, TEST_NAME, callback));
        originalMember = request(callback -> api.member(callback));
        assertFalse(originalMember.get("profileCompleted").getAsBoolean());
        assertTrue("A fresh account must not have a weight record", noWeight(daily()));

        launcher = ActivityScenario.launch(ProfileActivity.class);
        awaitActivity(ProfileActivity.class);
        awaitView(allOf(field("이름"), isEnabled()));
        onView(field("이름")).check(matches(withText(TEST_NAME)));
        assertNoShownMatch(field(CALORIE_FIELD));
        onView(withText("해당 없음")).check(matches(not(isSelected())));
        onView(withText("해당함")).check(matches(not(isSelected())));
    }

    @After public void closeDisposableSession() throws Exception {
        try {
            if (api != null && TEST_SERVER.equals(api.getBaseUrl()) && api.hasSession())
                GoalSetupJourneyTest.<Void>request(callback -> api.logout(callback));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED))) activity.finish();
            });
            if (launcher != null) launcher.close();
        }
    }

    @Test public void previewCanBeRevisedAndRotatedWithoutSavingUntilFinalConfirmation() throws Exception {
        fillProfile("85", "80", false);
        JsonObject initialRequest = previewRequest(85, 80, false);
        JsonObject firstProposal = request(callback -> api.previewGoals(initialRequest, callback));
        assertTrue(firstProposal.get("eligible").getAsBoolean());
        assertEquals("LOSE", firstProposal.get("mode").getAsString());
        assertEquals("ESTIMATED", firstProposal.get("periodStatus").getAsString());
        clickText("목표 확인");
        assertAutomaticReview(firstProposal);
        assertNothingSaved();

        clickText("정보 수정");
        awaitView(allOf(field("현재 체중 (kg)"), isEnabled()));
        assertInput("이름", TEST_NAME);
        assertInput("나이 (세)", "31");
        assertInput("키 (cm)", "180");
        assertInput("현재 체중 (kg)", "85");
        assertInput("목표 체중 (kg)", "80");
        onView(withText("남성")).check(matches(isSelected()));
        onView(withText("해당 없음")).check(matches(isSelected()));
        onView(withContentDescription("평소 활동 수준, " + ACTIVITY_LABEL)).perform(scrollTo())
                .check(matches(isDisplayed()));
        assertNoShownMatch(field(CALORIE_FIELD));
        assertNoShownMatch(withText("이 목표로 시작하기"));
        assertNoShownMatch(withContentDescription(calorieDescription(firstProposal)));

        fill("현재 체중 (kg)", "81");
        fill("목표 체중 (kg)", "76");
        JsonObject revisedRequest = previewRequest(81, 76, false);
        JsonObject revisedProposal = request(callback -> api.previewGoals(revisedRequest, callback));
        assertTrue(revisedProposal.get("eligible").getAsBoolean());
        assertNotEquals("Changed measurements must produce a new actual server proposal",
                firstProposal.get("dailyCalorieGoal").getAsInt(), revisedProposal.get("dailyCalorieGoal").getAsInt());
        clickText("목표 확인");
        assertAutomaticReview(revisedProposal);
        assertNoShownMatch(withContentDescription(calorieDescription(firstProposal)));
        assertNothingSaved();

        launcher.recreate();
        awaitActivity(ProfileActivity.class);
        assertAutomaticReview(revisedProposal);
        assertNoShownMatch(field(CALORIE_FIELD));
        assertNothingSaved();
        capture("13-goal-review.png");

        clickText("이 목표로 시작하기");
        awaitActivity(LiveActivity.class);
        JsonObject saved = request(callback -> api.member(callback));
        assertTrue(saved.get("profileCompleted").getAsBoolean());
        assertEquals(TEST_NAME, saved.get("name").getAsString());
        assertEquals("MALE", saved.get("gender").getAsString());
        assertEquals(31, saved.get("age").getAsInt());
        assertEquals(180, saved.get("height").getAsDouble(), .001);
        assertEquals(76, saved.get("goalWeight").getAsDouble(), .001);
        assertEquals("MODERATE", saved.get("activityLevel").getAsString());
        assertEquals(revisedProposal.get("dailyCalorieGoal").getAsInt(), saved.get("dailyCalorieGoal").getAsInt());
        assertEquals(81, saved.get("currentWeight").getAsDouble(), .001);
        assertOnlyInitialWeightSaved(81);
    }

    @Test public void excludedProfileRequiresExplicitManualEntryAndPositiveCalories() throws Exception {
        fillProfile("85", "80", true);
        JsonObject excludedRequest = previewRequest(85, 80, true);
        JsonObject excluded = request(callback -> api.previewGoals(excludedRequest, callback));
        assertFalse(excluded.get("eligible").getAsBoolean());
        assertEquals("PROFESSIONAL_GUIDANCE_REQUIRED", excluded.get("reasonCode").getAsString());
        assertEquals("NOT_ELIGIBLE", excluded.get("periodStatus").getAsString());
        for (String key : new String[]{"dailyCalorieGoal", "dailyCarbohydrateGoalGrams", "dailyProteinGoalGrams",
                "dailyFatGoalGrams", "maintenanceCalories", "estimatedWeeksMin", "estimatedWeeksMax"})
            assertNullNumber(excluded, key);
        clickText("목표 확인");
        awaitView(withText("목표 계산 안내"));
        onView(withText(excluded.get("message").getAsString())).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withText("정보 수정")).perform(scrollTo()).check(matches(isDisplayed()));
        assertNoShownMatch(field(CALORIE_FIELD));
        assertNoShownMatch(withText("이 목표로 시작하기"));
        assertNoShownMatch(withContentDescription(startsWith("하루 목표 ")));
        assertNoShownMatch(withText(anyOf(containsString("0 kcal"), containsString("0주"))));
        assertNothingSaved();
        capture("14-goal-excluded.png");

        clickText("전문가와 정한 목표 입력");
        awaitView(allOf(field(CALORIE_FIELD), isEnabled()));
        assertInput(CALORIE_FIELD, "");
        assertInput("현재 체중 (kg)", "85");
        assertInput("목표 체중 (kg)", "80");
        assertNoShownMatch(withText("이 목표로 시작하기"));
        assertNothingSaved();

        clickText("입력한 목표로 시작하기");
        assertInputError(CALORIE_FIELD);
        assertNothingSaved();
        fill(CALORIE_FIELD, "0");
        clickText("입력한 목표로 시작하기");
        assertInputError(CALORIE_FIELD);
        assertNothingSaved();

        // This is an explicit user-entered manual goal through the UI, never a substituted preview.
        fill(CALORIE_FIELD, "2100");
        assertInput(CALORIE_FIELD, "2100");
        clickText("입력한 목표로 시작하기");
        awaitActivity(LiveActivity.class);
        JsonObject saved = request(callback -> api.member(callback));
        assertTrue(saved.get("profileCompleted").getAsBoolean());
        assertEquals(2100, saved.get("dailyCalorieGoal").getAsInt());
        assertEquals(80, saved.get("goalWeight").getAsDouble(), .001);
        assertOnlyInitialWeightSaved(85);
    }

    @Test public void maintenanceHasNutritionGoalsButNoInventedTimeToGoal() throws Exception {
        fillProfile("80", "80", false);
        JsonObject maintenanceRequest = previewRequest(80, 80, false);
        JsonObject proposal = request(callback -> api.previewGoals(maintenanceRequest, callback));
        assertTrue(proposal.get("eligible").getAsBoolean());
        assertEquals("MAINTAIN", proposal.get("mode").getAsString());
        assertEquals("MAINTAIN", proposal.get("periodStatus").getAsString());
        assertNullNumber(proposal, "estimatedWeeksMin");
        assertNullNumber(proposal, "estimatedWeeksMax");
        clickText("목표 확인");
        assertAutomaticReview(proposal);
        onView(withText("체중 유지")).perform(scrollTo()).check(matches(isDisplayed()));
        assertNoShownMatch(withText(containsString("0주")));
        assertNoShownMatch(withText(containsString("약 ")));
        assertNothingSaved();
        capture("15-goal-maintenance.png");

        clickText("이 목표로 시작하기");
        awaitActivity(LiveActivity.class);
        JsonObject saved = request(callback -> api.member(callback));
        assertTrue(saved.get("profileCompleted").getAsBoolean());
        assertEquals(proposal.get("dailyCalorieGoal").getAsInt(), saved.get("dailyCalorieGoal").getAsInt());
        assertEquals(80, saved.get("goalWeight").getAsDouble(), .001);
        assertOnlyInitialWeightSaved(80);
    }

    private void fillProfile(String currentWeight, String goalWeight, boolean needsGuidance) {
        clickText("남성");
        fill("나이 (세)", "31");
        fill("키 (cm)", "180");
        fill("현재 체중 (kg)", currentWeight);
        fill("목표 체중 (kg)", goalWeight);
        onView(withContentDescription("평소 활동 수준, 활동 수준을 선택해주세요")).perform(scrollTo(), click());
        onView(withContentDescription(ACTIVITY_LABEL)).inRoot(isDialog()).perform(click());
        clickText(needsGuidance ? "해당함" : "해당 없음");
    }

    private static JsonObject previewRequest(double currentWeight, double goalWeight, boolean needsGuidance) {
        JsonObject request = new JsonObject();
        request.addProperty("gender", "MALE");
        request.addProperty("age", 31);
        request.addProperty("height", 180);
        request.addProperty("currentWeight", currentWeight);
        request.addProperty("goalWeight", goalWeight);
        request.addProperty("activityLevel", "MODERATE");
        request.addProperty("professionalGuidanceRequired", needsGuidance);
        return request;
    }

    private static void assertAutomaticReview(JsonObject proposal) {
        awaitView(withText("하루 목표"));
        onView(withContentDescription(calorieDescription(proposal))).perform(scrollTo()).check(matches(isDisplayed()));
        assertNutrient(proposal, "탄수화물", "dailyCarbohydrateGoalGrams");
        assertNutrient(proposal, "단백질", "dailyProteinGoalGrams");
        assertNutrient(proposal, "지방", "dailyFatGoalGrams");
        String period;
        if ("MAINTAIN".equals(proposal.get("mode").getAsString())) period = "체중 유지";
        else if ("ESTIMATED".equals(proposal.get("periodStatus").getAsString())) {
            int min = proposal.get("estimatedWeeksMin").getAsInt();
            int max = proposal.get("estimatedWeeksMax").getAsInt();
            assertTrue("A planned duration must be a positive ordered range", min > 0 && max >= min);
            period = min == max ? "약 " + min + "주" : "약 " + min + "~" + max + "주";
        } else period = "기록 후 다시 확인";
        onView(withText(period)).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withText("이 목표로 시작하기")).perform(scrollTo()).check(matches(allOf(isDisplayed(), isEnabled())));
    }

    private static String calorieDescription(JsonObject proposal) {
        return String.format(Locale.KOREA, "하루 목표 %,d kcal", proposal.get("dailyCalorieGoal").getAsInt());
    }

    private static void assertNutrient(JsonObject proposal, String label, String key) {
        double grams = proposal.get(key).getAsDouble();
        assertTrue("Eligible nutrient goals must be positive", grams > 0);
        String amount = String.format(Locale.KOREA, grams == Math.rint(grams) ? "%,.0f" : "%,.1f", grams);
        onView(withContentDescription(label + " 하루 목표 " + amount + " g")).perform(scrollTo())
                .check(matches(isDisplayed()));
    }

    private void assertNothingSaved() throws Exception {
        JsonObject member = request(callback -> api.member(callback));
        assertEquals("Preview, revision, rotation and validation must not mutate the member", originalMember, member);
        assertFalse(member.get("profileCompleted").getAsBoolean());
        assertTrue("Only the final confirmation may create the initial weight", noWeight(daily()));
    }

    private void assertOnlyInitialWeightSaved(double weight) throws Exception {
        JsonObject day = daily();
        assertFalse(noWeight(day));
        assertEquals(weight, day.getAsJsonObject("weight").get("weight").getAsDouble(), .001);
        assertEquals(0, day.getAsJsonArray("foods").size());
        assertEquals(0, day.getAsJsonArray("exercises").size());
    }

    private static void assertNullNumber(JsonObject value, String key) {
        assertTrue("Excluded or inapplicable numbers must be absent/null, never zero: " + key,
                !value.has(key) || value.get(key).isJsonNull());
    }

    private static void assertInput(String label, String expected) {
        onView(field(label)).perform(scrollTo()).check(matches(withText(expected)));
    }

    private static void assertInputError(String label) {
        onView(field(label)).perform(scrollTo()).check((view, missing) -> {
            if (missing != null) throw missing;
            ViewParent parent = view.getParent();
            while (parent != null && !(parent instanceof TextInputLayout)) parent = parent.getParent();
            assertTrue("Invalid input must have an accessible field error", parent instanceof TextInputLayout);
            CharSequence error = ((TextInputLayout) parent).getError();
            assertTrue("A required positive calorie goal must not accept empty or zero", error != null && error.length() > 0);
        });
    }

    /** Includes off-screen scroll content; hidden ancestors are excluded, not merely off-screen views. */
    private static void assertNoShownMatch(Matcher<View> matcher) {
        onView(isRoot()).check((root, missing) -> {
            if (missing != null) throw missing;
            ArrayDeque<View> views = new ArrayDeque<>();
            views.add(root);
            while (!views.isEmpty()) {
                View view = views.removeFirst();
                assertFalse("Unexpected visible control or result: " + matcher, view.isShown() && matcher.matches(view));
                if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                    views.add(((ViewGroup) view).getChildAt(i));
            }
        });
    }

    private static Matcher<View> field(String label) { return allOf(isAssignableFrom(EditText.class), withHint(label)); }
    private static void fill(String label, String value) {
        // A rebuilt form has no focused input. Tap it as a user would before replacing its text.
        onView(field(label)).perform(scrollTo(), click(), replaceText(value), dismissKeyboard());
    }
    private static ViewAction dismissKeyboard() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(EditText.class); }
            @Override public String getDescription() { return "dismiss the keyboard and observe its actual visibility"; }
            @Override public void perform(UiController controller, View view) {
                Activity activity = currentActivity();
                assertNotNull("An active form is required to dismiss its keyboard", activity);
                // Do not await InputMethodManager's result receiver: an already hidden IME may
                // never deliver it. Request dismissal and use the window's visible state instead.
                WindowCompat.getInsetsController(activity.getWindow(), view).hide(WindowInsetsCompat.Type.ime());
                long deadline = SystemClock.uptimeMillis() + 5000;
                do {
                    controller.loopMainThreadForAtLeast(100);
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
                    if (insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime())) return;
                } while (SystemClock.uptimeMillis() < deadline);
                throw new AssertionError("The form keyboard did not become hidden before timeout");
            }
        };
    }
    private static void clickText(String label) {
        onView(allOf(isClickable(), anyOf(withText(label), withContentDescription(label)))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "reveal the requested control and await a stable visible tap target"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 5000;
                long stableSince = -1;
                Rect previous = null;
                String lastGeometry = "not measured";
                do {
                    controller.loopMainThreadForAtLeast(100);
                    if (!isDisplayingAtLeast(90).matches(view)) {
                        scrollTo().perform(controller, view);
                        stableSince = -1;
                        previous = null;
                        continue;
                    }
                    int[] position = new int[2];
                    view.getLocationOnScreen(position);
                    Rect target = new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
                    Rect viewport = new Rect();
                    view.getWindowVisibleDisplayFrame(viewport);
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
                    boolean keyboardHidden = insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime());
                    lastGeometry = "target=" + target + ", window=" + viewport
                            + ", enabled=" + view.isEnabled() + ", layoutRequested=" + view.isLayoutRequested()
                            + ", keyboardHidden=" + keyboardHidden + ", rootHeight=" + view.getRootView().getHeight()
                            + ", imeInsets=" + (insets == null ? "null" : insets.getInsets(WindowInsetsCompat.Type.ime()));
                    // A visible button can be tapped while a stationary keyboard is open.
                    // Stability is determined from the physical target, not that IME flag.
                    if (view.isEnabled() && viewport.contains(target)) {
                        if (target.equals(previous)) {
                            if (stableSince >= 0 && SystemClock.uptimeMillis() - stableSince >= 400) return;
                        } else stableSince = SystemClock.uptimeMillis();
                        previous = target;
                    } else {
                        stableSince = -1;
                        previous = null;
                    }
                } while (SystemClock.uptimeMillis() < deadline);
                throw new AssertionError("The requested control did not become a stable visible tap target / " + lastGeometry);
            }
        }, click());
    }
    private JsonObject daily() throws Exception { return request(callback -> api.daily(today, callback)); }
    private static boolean noWeight(JsonObject day) { return !day.has("weight") || day.get("weight").isJsonNull(); }

    private interface Request<T> { void start(HealthGateway.Callback<T> callback); }
    private static <T> T request(Request<T> work) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ApiError> failure = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> work.start(new HealthGateway.Callback<T>() {
            @Override public void onSuccess(T value) { result.set(value); done.countDown(); }
            @Override public void onError(ApiError error) { failure.set(error); done.countDown(); }
        }));
        assertTrue("Server request timed out", done.await(25, TimeUnit.SECONDS));
        if (failure.get() != null)
            throw new AssertionError("Server check failed: HTTP " + failure.get().status + " / " + failure.get().code);
        return result.get();
    }

    private static Activity currentActivity() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) return activity;
        return null;
    }
    private static void awaitActivity(Class<? extends Activity> type) {
        long deadline = SystemClock.uptimeMillis() + 25000;
        AtomicReference<Activity> current = new AtomicReference<>();
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> current.set(currentActivity()));
            if (type.isInstance(current.get())) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            SystemClock.sleep(100);
        }
        AtomicReference<String> diagnostic = new AtomicReference<>("currentActivity=none");
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Activity activity = currentActivity();
            if (activity == null) return;
            String result = "currentActivity=" + activity.getClass().getSimpleName();
            if (activity instanceof ProfileActivity) {
                ProfileActivity.ProfileState state = new ViewModelProvider((ProfileActivity) activity)
                        .get(ProfileActivity.ProfileState.class);
                // Only state flags and validation messages from this disposable journey.
                // Never include draft profile values, session identifiers or credentials.
                result += ", loaded=" + state.loaded + ", loading=" + state.loading
                        + ", saving=" + state.saving + ", saved=" + state.saved
                        + ", previewing=" + state.previewing + ", manualGoals=" + state.manualGoals
                        + ", review=" + state.review + ", authRequired=" + state.authRequired
                        + ", profileCompleted=" + state.profileCompleted
                        + ", error=" + state.error + ", fieldErrors=" + state.fieldErrors;
            }
            diagnostic.set(result);
        });
        fail("Expected screen did not appear: " + type.getSimpleName() + " / " + diagnostic.get());
    }
    private static void awaitView(Matcher<View> matcher) {
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "wait for the requested goal setup UI state"; }
            @Override public void perform(UiController controller, View root) {
                long deadline = SystemClock.uptimeMillis() + 25000;
                do {
                    ArrayDeque<View> views = new ArrayDeque<>();
                    Activity activity = currentActivity();
                    views.add(activity == null ? root : activity.getWindow().getDecorView());
                    while (!views.isEmpty()) {
                        View view = views.removeFirst();
                        if (matcher.matches(view)) return;
                        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                            views.add(((ViewGroup) view).getChildAt(i));
                    }
                    controller.loopMainThreadForAtLeast(100);
                } while (SystemClock.uptimeMillis() < deadline);
                throw new AssertionError("Expected goal setup UI state did not appear before timeout");
            }
        });
    }

    /** Optional visual evidence only; normal runs neither capture nor create output files. */
    private void capture(String filename) throws Exception {
        if (!captureEnabled) return;
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Activity activity = currentActivity();
            assertTrue("Goal evidence must show the setup screen", activity instanceof ProfileActivity);
            ArrayDeque<View> views = new ArrayDeque<>();
            views.add(activity.getWindow().getDecorView());
            while (!views.isEmpty()) {
                View view = views.removeFirst();
                if (view instanceof EditText) {
                    EditText input = (EditText) view;
                    int variation = input.getInputType() & InputType.TYPE_MASK_VARIATION;
                    boolean passwordField = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                            || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                            || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                            || ((input.getInputType() & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
                            && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
                            || input.getTransformationMethod() instanceof PasswordTransformationMethod;
                    assertFalse("Never capture populated password input, even when masked", passwordField && input.length() > 0);
                }
                if (view instanceof ScrollView) ((ScrollView) view).scrollTo(0, 0);
                if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                    views.add(((ViewGroup) view).getChildAt(i));
            }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the optional goal review screenshot"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(3000); }
        });
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("The requested screenshot must be available", bitmap);
        File directory = targetContext.getExternalFilesDir("verification");
        assertNotNull("The test app's verification directory must be available", directory);
        assertTrue("Could not prepare screenshot directory", directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue("Could not encode screenshot", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
