package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.hasErrorText;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isSelected;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * UI contract tests for the explicit, local-only design-preview route.
 * They deliberately use no production app, server, account, personal record or network fixture.
 * Only this target application's own preview preference is cleared between test scenarios.
 */
@RunWith(AndroidJUnit4.class)
public final class DesignPreviewTest {
    private static final String PREVIEW_PREFERENCES = "morrow_design_preview";
    private ActivityScenario<MainActivity> scenario;
    private Context targetContext;

    @Before public void launchFreshPreview() {
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        targetContext.getSharedPreferences(PREVIEW_PREFERENCES, Context.MODE_PRIVATE)
                .edit().clear().commit();
        scenario = ActivityScenario.launch(MainActivity.class);
    }

    @After public void closePreview() {
        if (scenario != null) scenario.close();
        if (targetContext != null) {
            targetContext.getSharedPreferences(PREVIEW_PREFERENCES, Context.MODE_PRIVATE)
                    .edit().clear().commit();
        }
    }

    @Test public void introCanBeSkippedWithoutAnAccount() {
        onView(withText("예시 데이터")).check(matches(isDisplayed()));
        onView(withId(R.id.bottomNav)).check(matches(not(isDisplayed())));

        skipIntro();

        onView(withContentDescription("오늘, 선택됨"))
                .check(matches(isDisplayed())).check(matches(isSelected()));
        onView(withText("오늘의 좋은 선택,\n하나면 충분해요."))
                .check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            PreviewState state = stateOf(activity);
            assertEquals(1340, state.journal.getCalories(state.today));
            assertEquals(35, state.journal.getActivityMinutes(state.today));
        });
    }

    @Test public void directionCanBeChosenAndBackReturnsToIntro() {
        onView(withText("나의 방향 정하기")).perform(scrollTo(), click());
        onView(withContentDescription("꾸준히 움직이기")).perform(scrollTo(), click());
        onView(withContentDescription("꾸준히 움직이기, 선택됨"))
                .check(matches(isDisplayed()));

        pressBack();
        onView(withText("나의 방향 정하기")).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withText("나의 방향 정하기")).perform(click());
        onView(withContentDescription("꾸준히 움직이기, 선택됨"))
                .check(matches(isDisplayed()));
        onView(withText("이 방향으로 둘러보기")).perform(scrollTo(), click());

        onView(withText("꾸준히 움직이기")).check(matches(isDisplayed()));
        onView(withContentDescription("오늘, 선택됨")).check(matches(isSelected()));
    }

    @Test public void navigationConnectsTodayFlowAndCoach() {
        skipIntro();
        onView(withContentDescription("기록 탭")).perform(click());
        onView(withContentDescription("기록, 선택됨")).check(matches(isSelected()));
        onView(withText("나의 기록")).check(matches(isDisplayed()));
        onView(withText("예시 기록 6/7일 · 빈 날짜는 연결하지 않아요."))
                .perform(scrollTo()).check(matches(isDisplayed()));

        onView(withText("30일")).perform(scrollTo(), click());
        onView(withText("예시 기록 6/30일 · 빈 날짜는 연결하지 않아요."))
                .perform(scrollTo()).check(matches(isDisplayed()));

        onView(withContentDescription("코치 탭")).perform(click());
        onView(withContentDescription("코치, 선택됨")).check(matches(isSelected()));
        onView(withText("나를 이해하는 코치")).check(matches(isDisplayed()));
        pressBack();
        onView(withContentDescription("오늘, 선택됨")).check(matches(isSelected()));
    }

    @Test public void recordChooserOffersThreeLocalRecordTypes() {
        skipIntro();
        openRecordChooser();

        onView(withText("무엇을 남길까요?")).check(matches(isDisplayed()));
        onView(withContentDescription("식사, 먹은 것과 양을 간단히"))
                .perform(scrollTo()).check(matches(isDisplayed()));
        onView(withContentDescription("활동, 걸은 시간부터 운동까지"))
                .perform(scrollTo()).check(matches(isDisplayed()));
        onView(withContentDescription("체중, 나의 속도로 쌓아가는 변화"))
                .perform(scrollTo()).check(matches(isDisplayed()));

        onView(withContentDescription("활동, 걸은 시간부터 운동까지"))
                .perform(scrollTo(), click());
        onView(withText("활동 남기기")).check(matches(isDisplayed()));
        onView(withHint("활동 이름")).check(matches(isDisplayed()));
        onView(withHint("예: 20")).check(matches(isDisplayed()));
        onView(withText("취소")).perform(click());
    }

    @Test public void invalidInputStaysOpenThenValidSampleUpdatesTodayAndFlow() {
        skipIntro();
        openMealForm();

        onView(withText("예시 기록 추가")).perform(click());
        onView(withHint("음식 이름")).check(matches(hasErrorText("이름을 입력해주세요.")));
        onView(withHint("음식 이름")).perform(replaceText("테스트 간식"), closeSoftKeyboard());
        onView(withHint("예: 450")).perform(replaceText("0"), closeSoftKeyboard());
        onView(withText("예시 기록 추가")).perform(click());
        onView(withHint("예: 450"))
                .check(matches(hasErrorText("0보다 큰 숫자를 입력해 주세요.")));
        scenario.onActivity(activity -> {
            PreviewState state = stateOf(activity);
            assertEquals(1340, state.journal.getCalories(state.today));
            assertEquals(4, state.journal.entries(state.today).size());
        });

        onView(withHint("예: 450")).perform(replaceText("200"), closeSoftKeyboard());
        onView(withText("예시 기록 추가")).perform(click());

        onView(withText("식사 남기기")).check(doesNotExist());
        onView(withText("1,540")).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withText("기록 보기")).perform(scrollTo(), click());
        onView(withContentDescription("테스트 간식, 200 kcal, 기록 상세"))
                .perform(scrollTo()).check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            PreviewState state = stateOf(activity);
            assertEquals(1540, state.journal.getCalories(state.today));
            assertEquals(5, state.journal.entries(state.today).size());
        });
    }

    @Test public void coachReplyIsClearlyLocalAndReflectsSampleRecords() {
        skipIntro();
        onView(withContentDescription("코치 탭")).perform(click());
        onView(withText("예시 리뷰 읽기")).perform(scrollTo(), click());

        onView(withText("오늘의 기록 노트")).check(matches(isDisplayed()));
        onView(withText("로컬 예시 답변 · AI가 생성한 내용이 아닙니다"))
                .check(matches(isDisplayed()));
        onView(withText("오늘 예시 식사 기록의 합계는 1340 kcal예요. 기록하지 않은 식사는 알 수 없으므로, 이것을 하루 전체 섭취량이나 건강 점수로 판단하지 않아요."))
                .perform(scrollTo()).check(matches(isDisplayed()));
    }

    @Test public void configurationRecreationRetainsLocalDataAndSelectedPeriod() {
        skipIntro();
        addMeal("회전 유지 간식", "200");
        onView(withText("기록 보기")).perform(scrollTo(), click());
        onView(withText("30일")).perform(scrollTo(), click());

        // Exercises the destroy/recreate + retained ViewModel path used by rotation.
        // It does not assume an emulator orientation or require global device settings.
        scenario.recreate();

        onView(withContentDescription("기록, 선택됨")).check(matches(isSelected()));
        onView(withText("예시 기록 6/30일 · 빈 날짜는 연결하지 않아요."))
                .perform(scrollTo()).check(matches(isDisplayed()));
        onView(withContentDescription("회전 유지 간식, 200 kcal, 기록 상세"))
                .perform(scrollTo()).check(matches(isDisplayed()));
        scenario.onActivity(activity -> {
            PreviewState state = stateOf(activity);
            assertEquals(1, state.tab);
            assertEquals(30, state.period);
            assertEquals(state.today, state.selectedDay);
            assertEquals(1540, state.journal.getCalories(state.today));
        });
    }

    @Test public void packageIsIndependentAndPreviewRemainsLocalDespiteLiveNetworkPermission() throws Exception {
        assertTrue(targetContext.getPackageName().startsWith("com.daniel.health.morrow"));
        assertFalse("The preview must not reuse the old application's package",
                "com.seunghun.myapplication".equals(targetContext.getPackageName()));

        PackageManager packageManager = targetContext.getPackageManager();
        PackageInfo installed = packageManager.getPackageInfo(
                targetContext.getPackageName(), PackageManager.GET_PERMISSIONS);
        List<String> permissions = installed.requestedPermissions == null
                ? Collections.emptyList() : Arrays.asList(installed.requestedPermissions);
        assertTrue("The real account routes require network access",
                permissions.contains(Manifest.permission.INTERNET));
        assertEquals(PackageManager.PERMISSION_GRANTED,
                packageManager.checkPermission(Manifest.permission.INTERNET,
                        targetContext.getPackageName()));
        assertTrue("No network is needed to launch the introduction",
                scenario.getState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED));
        scenario.onActivity(activity -> {
            PreviewState preview = stateOf(activity);
            assertEquals("Preview keeps its independent sample journal", 1340,
                    preview.journal.getCalories(preview.today));
        });
    }

    private void skipIntro() {
        onView(withText("먼저 둘러보기")).perform(scrollTo(), click());
    }

    private void openRecordChooser() {
        onView(withText("＋  오늘 기록하기")).perform(scrollTo(), click());
    }

    private void openMealForm() {
        openRecordChooser();
        onView(withContentDescription("식사, 먹은 것과 양을 간단히"))
                .perform(scrollTo(), click());
    }

    private void addMeal(String label, String amount) {
        openMealForm();
        onView(withHint("음식 이름")).perform(replaceText(label), closeSoftKeyboard());
        onView(withHint("예: 450")).perform(replaceText(amount), closeSoftKeyboard());
        onView(withText("예시 기록 추가")).perform(click());
    }

    private static PreviewState stateOf(MainActivity activity) {
        return new ViewModelProvider(activity).get(PreviewState.class);
    }
}
