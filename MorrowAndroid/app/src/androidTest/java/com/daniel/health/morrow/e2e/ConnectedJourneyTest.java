package com.daniel.health.morrow.e2e;

import android.app.Activity;
import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.AuthActivity;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.ProfileActivity;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/**
 * Opt-in UI journey against the isolated H2 server on 18090 only.
 * Every mutation belongs to a newly created disposable account. Credentials are runtime-only;
 * no production app, saved personal session, fixture password, or external AI request is used.
 */
@RunWith(AndroidJUnit4.class)
public final class ConnectedJourneyTest {
    private HealthGateway api;
    private ActivityScenario<AuthActivity> launcher;
    private Context targetContext;
    private boolean captureEnabled;
    private boolean consentIsolated;
    private LiveState liveState;
    private int calorieGoal;
    private final LocalDate today = LocalDate.now();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN);

    @Before public void isolateAndLaunch() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        targetContext = context;
        captureEnabled = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"));
        assertEquals("Only the disposable e2e package may run this journey", "com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("Only the isolated local test server may be used", "http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        consentIsolated = true;
        clearNearbyConsent();
        api = HealthGateway.get(context);
        assertEquals(BuildConfig.API_BASE_URL, api.getBaseUrl());
        if (api.hasSession()) ConnectedJourneyTest.<Void>request(callback -> api.logout(callback));
        launcher = ActivityScenario.launch(AuthActivity.class);
        awaitActivity(AuthActivity.class);
        capture("01-login-empty.png");
    }

    @After public void closeDisposableSession() throws Exception {
        try {
            if (api != null && api.getBaseUrl().equals("http://10.0.2.2:18090/") && api.hasSession()) {
                ConnectedJourneyTest.<Void>request(callback -> api.logout(callback));
            }
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))) activity.finish();
            });
            if (launcher != null) launcher.close();
        } finally {
            clearNearbyConsent();
        }
    }

    private void clearNearbyConsent() {
        if (consentIsolated) assertTrue("Disposable nearby consent must be cleared",
                targetContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }

    @Test public void realAccountProfileRecordsAndSessionSurviveTheCompleteJourney() throws Exception {
        String suffix = UUID.randomUUID().toString();
        String email = "morrow-ui-" + suffix + "@example.invalid";
        String password = "Aa9!" + UUID.randomUUID();
        String food = "연결 확인 식사 " + suffix.substring(0, 6);
        String renamedFood = food + " 수정";

        clickText("처음이에요 · 계정 만들기");
        fill("이름", "연결 테스트"); fill("이메일", email);
        onView(field("비밀번호")).perform(scrollTo(), secret(password), closeSoftKeyboard());
        recreateCurrent(AuthActivity.class);
        onView(field("비밀번호")).check((view, missing) -> {
            if (missing != null) throw missing;
            assertFalse("Passwords must not enter saved view state", view.isSaveEnabled());
            assertTrue("Password is masked after recreation", ((EditText) view).getTransformationMethod() instanceof PasswordTransformationMethod);
        });
        clickText("계정 만들기");
        awaitActivity(ProfileActivity.class);
        awaitView(allOf(field("이름"), isEnabled()));
        onView(field("이름")).check(matches(withText("연결 테스트")));
        capture("02-profile-empty.png");
        clickText("남성");
        fill("나이 (세)", "31"); fill("키 (cm)", "172"); fill("현재 체중 (kg)", "71.2");
        fill("목표 체중 (kg)", "69.5");
        onView(withContentDescription("평소 활동 수준, 활동 수준을 선택해주세요")).perform(scrollTo(), click());
        onView(withContentDescription("보통 · 규칙적인 활동")).inRoot(isDialog()).perform(click());
        clickText("해당 없음");
        recreateCurrent(ProfileActivity.class);
        onView(field("나이 (세)")).perform(scrollTo()).check(matches(withText("31")));
        clickText("목표 확인");
        awaitView(withText("하루 목표"));
        JsonObject beforeCommit = request(callback -> api.member(callback));
        assertFalse("Preview must not complete the profile", beforeCommit.get("profileCompleted").getAsBoolean());
        assertTrue("Preview must not insert the initial weight", noWeight(daily()));
        recreateCurrent(ProfileActivity.class);
        awaitView(withText("하루 목표"));
        clickText("이 목표로 시작하기");
        awaitActivity(LiveActivity.class);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> liveState = new ViewModelProvider((LiveActivity) currentActivity()).get(LiveState.class));
        awaitLive(state -> !state.loading && state.todayRecord != null);
        JsonObject savedMember = request(callback -> api.member(callback));
        calorieGoal = savedMember.get("dailyCalorieGoal").getAsInt();
        assertTrue("The server must save an actual calculated goal", calorieGoal > 0);
        JsonObject initial = daily();
        assertEquals(0, initial.getAsJsonArray("foods").size());
        assertEquals(0, initial.getAsJsonArray("exercises").size());
        assertEquals(71.2, initial.getAsJsonObject("weight").get("weight").getAsDouble(), .001);
        capture("03-today.png");

        tab("기록");
        capture("04-flow.png");
        onView(withContentDescription(today.minusDays(1).format(DAY))).perform(scrollTo(), click());
        awaitView(withText("이 날짜에는 기록이 없습니다."));
        onView(withText("이 날짜에는 기록이 없습니다.")).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withContentDescription(today.format(DAY))).perform(scrollTo(), click());
        tab("오늘");
        awaitLive(state -> !state.loading);
        clickText("＋ 기록 추가"); clickText("식사");
        awaitActivity(RecordActivity.class);
        clickText(today + " · 날짜 변경");
        onView(withContentDescription("다음 달")).inRoot(isDialog()).check(matches(not(isEnabled())));
        onView(withContentDescription("이전 달")).inRoot(isDialog()).perform(click());
        onView(withContentDescription("다음 달")).inRoot(isDialog()).perform(click());
        capture("07-calendar.png");
        onView(withContentDescription("선택한 날짜 적용")).inRoot(isDialog()).perform(click());
        clickText("직접 입력"); capture("05-record.png"); fill("음식 이름", food); fill("섭취량 (g)", "150");
        fill("섭취 칼로리 (kcal)", "300"); fill("탄수화물 (g)", "40");
        fill("단백질 (g)", "20"); fill("지방 (g)", "10");
        recreateCurrent(RecordActivity.class);
        onView(field("음식 이름")).perform(scrollTo()).check(matches(withText(food)));
        // Reproduces returning from a write while the previous screen still considers a GET active.
        // Only this flag is changed: the real editor still performs the actual server mutation.
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> liveState.loading = true);
        clickText("기록 저장"); awaitActivity(LiveActivity.class);
        assertGauge(300);
        capture("08-today-intake.png");
        assertEquals(food, daily().getAsJsonArray("foods").get(0).getAsJsonObject().get("foodName").getAsString());

        tab("기록");
        awaitView(withContentDescription(startsWith(food + ",")));
        onView(withContentDescription(startsWith(food + ","))).perform(scrollTo(), click());
        awaitActivity(RecordActivity.class);
        fill("음식 이름", renamedFood); fill("섭취 칼로리 (kcal)", "420");
        clickText("기록 저장"); awaitActivity(LiveActivity.class);
        JsonObject updated = daily().getAsJsonArray("foods").get(0).getAsJsonObject();
        assertEquals(renamedFood, updated.get("foodName").getAsString());
        assertEquals(420, updated.get("calories").getAsInt());
        tab("오늘"); assertGauge(420); tab("기록");
        awaitView(withContentDescription(startsWith(renamedFood + ",")));
        onView(withContentDescription(startsWith(renamedFood + ","))).perform(scrollTo(), click());
        awaitActivity(RecordActivity.class); deleteRecord(); awaitActivity(LiveActivity.class);
        assertEquals(0, daily().getAsJsonArray("foods").size());

        // Removing today's initial weight makes an accidental profile-triggered upsert observable.
        tab("오늘"); assertGauge(0); clickText("체중 기록"); awaitActivity(RecordActivity.class);
        deleteRecord(); awaitActivity(LiveActivity.class);
        awaitLive(state -> !state.loading);
        assertTrue(noWeight(daily()));
        onView(withContentDescription("내 계정과 건강 목표")).perform(scrollTo(), click());
        clickText("건강 정보와 목표"); awaitActivity(ProfileActivity.class);
        awaitView(allOf(field("이름"), isEnabled()));
        fill("이름", "연결 테스트 수정");
        onView(field("오늘 체중 (kg) · 선택")).perform(scrollTo()).check(matches(not(isEnabled())));
        clickText("수정 내용 저장"); awaitActivity(LiveActivity.class);
        awaitLive(state -> !state.loading);
        assertTrue("Editing a name must not recreate today's deleted weight", noWeight(daily()));

        JsonObject priorWeight=new JsonObject();priorWeight.addProperty("date",LocalDate.now().minusDays(1).toString());priorWeight.addProperty("weight",71.2);
        ConnectedJourneyTest.<JsonObject>request(callback->api.createRecord(HealthGateway.RecordType.WEIGHT,priorWeight,callback));
        clickText("체중 기록"); awaitActivity(RecordActivity.class);
        awaitView(allOf(withTagValue(is((Object)"weight-scale-ruler")),isEnabled()));
        onView(withTagValue(is((Object)"weight-scale-value"))).check(matches(withText("71.2")));
        onView(withTagValue(is((Object)"weight-scale-ruler"))).perform(scrollTo(),new androidx.test.espresso.ViewAction(){
            public org.hamcrest.Matcher<android.view.View> getConstraints(){return isEnabled();}
            public String getDescription(){return "adjust the scale to 71.4 kilograms through its accessible action";}
            public void perform(androidx.test.espresso.UiController controller,android.view.View view){
                Bundle value=new Bundle();value.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,71.4f);
                assertTrue(view.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),value));
                controller.loopMainThreadUntilIdle();
            }
        });
        capture("07-weight-scale.png");
        clickText("기록 저장"); awaitActivity(LiveActivity.class);
        awaitLive(state -> !state.loading);
        assertEquals(71.4, daily().getAsJsonObject("weight").get("weight").getAsDouble(), .001);

        clickText("운동 기록"); awaitActivity(RecordActivity.class);
        fill("운동 검색", "걷기"); clickText("검색");
        awaitView(withText("검색 결과 · 선택해주세요"));
        onView(withTagValue(is("choice-index-0"))).inRoot(isDialog()).perform(click());
        fill("활동 시간 (분)", "20");
        clickText("소모 칼로리 미리 계산");
        awaitView(withText(containsString("계산에 사용한 체중")));
        clickText("기록 저장"); awaitActivity(LiveActivity.class);
        awaitLive(state -> !state.loading);
        JsonArray exercises = daily().getAsJsonArray("exercises");
        assertEquals(1, exercises.size());
        assertEquals(20, exercises.get(0).getAsJsonObject().get("duration").getAsInt());

        tab("코치"); awaitView(withText("아직 채팅이 없습니다."));
        capture("06-coach.png");
        verifyNearbyConsentWithoutLocation();
        verifyStoredFailedChatCanBeDeleted();
        tab("기록"); awaitView(withText("체중 변화"));
        tab("오늘");
        onView(withContentDescription("내 계정과 건강 목표")).perform(scrollTo(), click());
        clickText("로그아웃");
        onView(withText("로그아웃할까요?")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click()); awaitActivity(AuthActivity.class);
        assertFalse(api.hasSession());
        fill("이메일", email);
        onView(field("비밀번호")).perform(scrollTo(), secret(password), closeSoftKeyboard());
        clickText("로그인"); awaitActivity(LiveActivity.class);
        JsonObject persisted = daily();
        assertEquals(1, persisted.getAsJsonArray("exercises").size());
        assertEquals(0, persisted.getAsJsonArray("foods").size());
        assertEquals(71.4, persisted.getAsJsonObject("weight").get("weight").getAsDouble(), .001);
        // Re-entering the launcher validates the saved token and routes directly to the real home.
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> currentActivity().finish());
        ActivityScenario<AuthActivity> restored = ActivityScenario.launch(AuthActivity.class);
        awaitActivity(LiveActivity.class); restored.close();
        assertTrue(api.hasSession());
    }

    private static Matcher<View> field(String label) { return allOf(isAssignableFrom(EditText.class), withHint(label)); }
    private static void fill(String label, String value) { onView(field(label)).perform(scrollTo(), replaceText(value), closeSoftKeyboard()); }
    private static void clickText(String label) {
        onView(allOf(isClickable(), anyOf(withText(label), withContentDescription(label)))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "reveal the requested control if needed"; }
            @Override public void perform(UiController controller, View view) {
                if (!isDisplayingAtLeast(90).matches(view)) scrollTo().perform(controller, view);
            }
        }, click());
    }
    private static void tab(String label) {
        onView(anyOf(withContentDescription(label + " 탭"), withContentDescription(label + ", 선택됨"))).perform(click());
    }
    private static void deleteRecord() { clickText("기록 삭제"); onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click()); }
    private JsonObject daily() throws Exception { return request(callback -> api.daily(today, callback)); }
    private static boolean noWeight(JsonObject day) { return !day.has("weight") || day.get("weight").isJsonNull(); }

    private void assertGauge(int calories) {
        String description = String.format(Locale.KOREA, "섭취 %,d kcal, 목표 %,d kcal, 목표 대비 %.0f%%", calories, calorieGoal, calories / (double) calorieGoal * 100d);
        awaitView(withContentDescription(description));
        onView(withContentDescription(description)).perform(scrollTo()).check(matches(isDisplayed()));
    }

    private void verifyNearbyConsentWithoutLocation() throws Exception {
        assertEquals(PackageManager.PERMISSION_DENIED, targetContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, targetContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        clickText("주변 식당"); awaitActivityNamed("NearbyRestaurantsActivity");
        awaitView(withText("현재 위치를 사용할까요?"));
        onView(withText("현재 위치를 사용할까요?")).check(matches(isDisplayed()));
        onView(withText("동의하고 현재 위치 확인")).perform(scrollTo()).check(matches(isDisplayed()));
        capture("10-nearby-consent.png");
        // Do not click consent, grant a permission, inspect actual coordinates, or open a map provider.
        onView(withContentDescription("주변 식당 닫기")).perform(scrollTo(), click()); awaitActivity(LiveActivity.class);
        assertEquals(PackageManager.PERMISSION_DENIED, targetContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, targetContext.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    private void verifyStoredFailedChatCanBeDeleted() throws Exception {
        final String question = "이번 주 운동량은 어때?";
        clickText("새 채팅");
        awaitView(withContentDescription("코치 메시지"));
        onView(withContentDescription("코치 메시지")).perform(replaceText(question), closeSoftKeyboard());
        onView(withContentDescription("메시지 보내기")).perform(click());
        awaitLive(state -> state.roomId != null && !state.chatSending && !state.chatError.isEmpty());
        AtomicReference<Long> roomId = new AtomicReference<>();
        AtomicReference<String> failure = new AtomicReference<>();
        AtomicBoolean draftRemains = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            LiveState state = new ViewModelProvider((LiveActivity) currentActivity()).get(LiveState.class);
            roomId.set(state.roomId); failure.set(state.chatError); draftRemains.set(!state.draft.isEmpty());
        });
        onView(withText(failure.get())).perform(scrollTo()).check(matches(isDisplayed()));
        JsonObject history = request(callback -> api.roomHistory(roomId.get(), null, 30, callback));
        JsonArray messages = history.getAsJsonArray("messages");
        assertEquals("The AI-disabled test server stores only the failed user question", 1, messages.size());
        JsonObject message = messages.get(0).getAsJsonObject();
        assertEquals(question, message.get("content").getAsString());
        assertEquals("USER", message.get("role").getAsString());
        assertEquals("FAILED", message.get("responseStatus").getAsString());
        JsonObject rooms = request(callback -> api.rooms(null, 30, callback));
        assertEquals(1, rooms.getAsJsonArray("rooms").size());

        onView(withContentDescription("채팅 목록")).perform(click());
        if (draftRemains.get()) onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click());
        awaitView(withContentDescription("채팅 열기 " + question));
        onView(withContentDescription("채팅 열기 " + question)).perform(scrollTo()).check(matches(isDisplayed()));
        capture("09-coach-rooms.png");
        onView(withContentDescription("채팅 삭제 " + question)).perform(scrollTo(), click());
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click());
        awaitLive(state -> !state.roomsLoading && state.rooms.isEmpty());
        awaitView(withText("아직 채팅이 없습니다."));
        JsonObject afterDelete = request(callback -> api.rooms(null, 30, callback));
        assertEquals("Deleting the visible room also removes it from the server list", 0, afterDelete.getAsJsonArray("rooms").size());
    }

    private static void awaitLive(Predicate<LiveState> condition) {
        long deadline = SystemClock.uptimeMillis() + 25000;
        AtomicBoolean matches = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                Activity activity = currentActivity();
                matches.set(activity instanceof LiveActivity && condition.test(new ViewModelProvider((LiveActivity) activity).get(LiveState.class)));
            });
            if (matches.get()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            SystemClock.sleep(100);
        }
        fail("The expected live-screen state did not arrive");
    }

    /** Opt-in visual evidence only. Ordinary test runs do not scroll, capture, or create files here. */
    private void capture(String filename) throws Exception {
        if (!captureEnabled) return;
        long deadline = SystemClock.uptimeMillis() + 25000;
        AtomicReference<Boolean> ready = new AtomicReference<>(false);
        while (!ready.get() && SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                Activity activity = currentActivity();
                if (activity == null) return;
                if (activity instanceof LiveActivity) {
                    LiveState state = new ViewModelProvider((LiveActivity) activity).get(LiveState.class);
                    ready.set(!state.loading && state.member != null && state.todayRecord != null
                            && (state.tab != 1 || state.statistics != null)
                            && (state.tab != 2 || !state.chatLoading && !state.chatSending && !state.roomsLoading));
                } else ready.set(true);
            });
            if (!ready.get()) SystemClock.sleep(100);
        }
        assertTrue("Screenshot requires a fully loaded screen", ready.get());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            View decor = currentActivity().getWindow().getDecorView();
            ArrayDeque<View> views = new ArrayDeque<>(); views.add(decor);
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
                    assertFalse("Never capture a populated password field, even when masked", passwordField && input.length() > 0);
                }
                if (view instanceof ScrollView) ((ScrollView) view).scrollTo(0, 0);
                if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) views.add(((ViewGroup) view).getChildAt(i));
            }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // Capture-only settling time also lets transient confirmation toasts disappear.
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the optional screenshot frame"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(3000); }
        });
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("The requested screenshot must be available", bitmap);
        File directory = targetContext.getExternalFilesDir("verification");
        assertNotNull("The test app's external verification directory must be available", directory);
        assertTrue("Could not prepare screenshot directory", directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue("Could not encode screenshot", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }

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
        if (failure.get() != null) throw new AssertionError("Server check failed: HTTP " + failure.get().status + " / " + failure.get().code);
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
        fail("Expected screen did not appear: " + type.getSimpleName());
    }
    private static void awaitActivityNamed(String simpleName) {
        long deadline = SystemClock.uptimeMillis() + 25000;
        AtomicBoolean matches = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < deadline) {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                Activity activity = currentActivity(); matches.set(activity != null && simpleName.equals(activity.getClass().getSimpleName()));
            });
            if (matches.get()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            SystemClock.sleep(100);
        }
        fail("Expected screen did not appear: " + simpleName);
    }
    private static void recreateCurrent(Class<? extends Activity> type) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> currentActivity().recreate());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); awaitActivity(type);
    }
    private static void awaitView(Matcher<View> matcher) {
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "wait for the requested UI state"; }
            @Override public void perform(UiController controller, View root) {
                long deadline = SystemClock.uptimeMillis() + 25000;
                do {
                    ArrayDeque<View> views = new ArrayDeque<>(); views.add(root);
                    if (android.os.Build.VERSION.SDK_INT >= 29) views.addAll(android.view.inspector.WindowInspector.getGlobalWindowViews());
                    while (!views.isEmpty()) {
                        View view = views.removeFirst();
                        if (matcher.matches(view)) return;
                        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) views.add(((ViewGroup) view).getChildAt(i));
                    }
                    controller.loopMainThreadForAtLeast(100);
                } while (SystemClock.uptimeMillis() < deadline);
                throw new AssertionError("Expected UI state did not appear before timeout");
            }
        });
    }
    private static ViewAction secret(String value) {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(EditText.class); }
            @Override public String getDescription() { return "enter the in-memory disposable password"; }
            @Override public void perform(UiController controller, View view) { ((EditText) view).setText(value); controller.loopMainThreadUntilIdle(); }
        };
    }
}
