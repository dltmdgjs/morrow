package com.daniel.health.morrow;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.ui.CoachAnswerView;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.ExerciseGuidesView;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** Local rendering only. Navigation is captured; no media provider, account or browser is used. */
@RunWith(AndroidJUnit4.class)
public final class ExerciseGuideLayoutTest {
    private static final String TITLE = "운동 영상 카드 · 화면 검증용 예시";
    private static final String VIDEO = "https://media.kspo.or.kr/fixture/squat.mp4";
    // Missing image metadata intentionally exercises the play-ready thumbnail fallback without
    // contacting an external thumbnail host during a deterministic screen test.
    private static final String FIXTURE = "{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"스쿼트\",\"title\":\"스쿼트 기본 자세\",\"description\":\"무릎과 발끝 방향을 맞추고 천천히 움직이세요.\",\"videoUrl\":\"" + VIDEO + "\",\"duration\":\"00:42\",\"bodyPart\":\"하체\",\"equipment\":\"맨몸\",\"sets\":\"3세트\",\"repetitions\":\"10회\"}]}";

    @Test public void thumbnailOpensOnlyInAppPlayerAndSourceStillOpensBrowser() throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            List<Intent> opened = new ArrayList<>();
            AtomicReference<DesignUi.Screen> fixtureScreen = new AtomicReference<>();
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) { opened.add(intent); }
                };
                DesignUi.Screen screen = DesignUi.screen(activity);
                fixtureScreen.set(screen);
                DesignUi.add(screen.content, DesignUi.text(activity, TITLE, 20, DesignUi.INK, true), 0);
                DesignUi.add(screen.content, DesignUi.text(activity, "실제 AI 답변이나 사용자 운동 기록이 아닙니다.", 12, DesignUi.MUTED, false), 8);
                CoachAnswerView answer = new CoachAnswerView(context, "## 오늘의 운동\n- 스쿼트 자세를 확인해 보세요.",
                        ExerciseGuides.parse(json(FIXTURE)), null);
                DesignUi.add(screen.content, answer, 16);
                assertNotNull(answer.findViewWithTag("exercise-guide-card-0"));
                assertTrue(ViewCompat.isAccessibilityHeading(answer.findViewWithTag("exercise-guide-title-0")));
                View preview = answer.findViewWithTag("exercise-guide-video-0");
                assertNotNull(preview); assertTrue(preview.isClickable());
                assertTrue(preview.isFocusable());
                assertEquals("android.widget.Button", preview.createAccessibilityNodeInfo().getClassName().toString());
                assertTrue(preview.getMinimumHeight() >= DesignUi.dp(context, 48));
                assertTrue(preview.getContentDescription().toString().contains("스쿼트 기본 자세"));
                assertFalse(preview.getContentDescription().toString().contains("외부"));
                assertNotNull(answer.findViewWithTag("exercise-guide-thumbnail-0"));
                preview.performClick();
                answer.findViewWithTag("exercise-guide-source-0").performClick();
            });
            assertEquals(2, opened.size());
            assertEquals(ExerciseVideoActivity.class.getName(), opened.get(0).getComponent().getClassName());
            assertNotEquals(Intent.ACTION_VIEW, opened.get(0).getAction());
            assertFalse(opened.get(0).hasCategory(Intent.CATEGORY_BROWSABLE));
            assertEquals(VIDEO, opened.get(0).getStringExtra(ExerciseVideoActivity.EXTRA_VIDEO_URL));
            assertEquals("스쿼트 기본 자세", opened.get(0).getStringExtra(ExerciseVideoActivity.EXTRA_TITLE));
            assertNull(opened.get(0).getData());
            assertEquals(Intent.ACTION_VIEW, opened.get(1).getAction());
            assertTrue(opened.get(1).hasCategory(Intent.CATEGORY_BROWSABLE));
            assertEquals(ExerciseGuides.SOURCE_URL, opened.get(1).getDataString());
            onView(withText(TITLE)).check(matches(isDisplayed()));
            onView(withText("스쿼트 기본 자세")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("운동 부위 · 하체")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("기구 · 맨몸")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("세트 · 3세트\n반복 · 10회")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("00:42")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("자세 영상 보기")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("출처 · 국민체력100 ↗")).perform(scrollTo()).check(matches(isDisplayed()));
            if ("true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) {
                host.onActivity(activity -> fixtureScreen.get().scroll.scrollTo(0, 0));
                captureFixture();
            }
        }
    }

    @Test public void emptyAndNotConfiguredStayHiddenAndUnavailableHasOneExplicitRetry() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            for (String status : new String[]{"NO_MATCH", "NOT_CONFIGURED"}) {
                ExerciseGuidesView hidden = new ExerciseGuidesView(context, ExerciseGuides.parse(json("{\"status\":\"" + status + "\"}")), null);
                assertEquals(View.GONE, hidden.getVisibility()); assertEquals(0, hidden.getChildCount());
                CoachAnswerView answer = new CoachAnswerView(context, "일반 대화입니다.", ExerciseGuides.parse(json("{\"status\":\"" + status + "\"}")), null);
                assertEquals(1, answer.getChildCount()); assertTrue(answer.getChildAt(0) instanceof TextView);
            }
            AtomicInteger retries = new AtomicInteger();
            ExerciseGuidesView failed = new ExerciseGuidesView(context, ExerciseGuides.unavailable(), retries::incrementAndGet);
            assertNotNull(failed.findViewWithTag("exercise-guides-unavailable"));
            assertNull(failed.findViewWithTag("exercise-guide-video-0"));
            failed.findViewWithTag("exercise-guides-retry").performClick(); assertEquals(1, retries.get());
        });
    }

    @Test public void missingThumbnailAndMetadataStillAllowOneExplicitPlayerLaunch() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            List<Intent> attempts = new ArrayList<>();
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) {
                        attempts.add(intent);
                    }
                };
                ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"플랭크\",\"videoUrl\":\"" + VIDEO + "\"}]}"));
                ExerciseGuidesView view = new ExerciseGuidesView(context, value, null);
                assertEquals("플랭크", ((TextView) view.findViewWithTag("exercise-guide-title-0")).getText().toString());
                assertNotNull(view.findViewWithTag("exercise-guide-thumbnail-0"));
                view.findViewWithTag("exercise-guide-video-0").performClick();
            });
            assertEquals(1, attempts.size());
            assertEquals(ExerciseVideoActivity.class.getName(), attempts.get(0).getComponent().getClassName());
            assertEquals(VIDEO, attempts.get(0).getStringExtra(ExerciseVideoActivity.EXTRA_VIDEO_URL));
            assertFalse(attempts.get(0).hasCategory(Intent.CATEGORY_BROWSABLE));
            assertNull(attempts.get(0).getData());
        }
    }

    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private static void captureFixture() throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = target.getExternalFilesDir("verification"); assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(image);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "12-exercise-guide-fixture.png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }
}
