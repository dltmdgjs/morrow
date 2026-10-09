package com.daniel.health.morrow;

import android.content.ActivityNotFoundException;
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

/** Labeled local rendering only. External intents are captured; no provider, account or browser is used. */
@RunWith(AndroidJUnit4.class)
public final class ExerciseGuideLayoutTest {
    private static final String TITLE = "운동 영상 카드 · 화면 검증용 예시";
    private static final String VIDEO = "https://media.kspo.or.kr/fixture/squat.mp4";
    private static final String FIXTURE = "{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"스쿼트\",\"title\":\"스쿼트 기본 자세\",\"description\":\"무릎과 발끝 방향을 맞추고 천천히 움직이세요.\",\"videoUrl\":\"" + VIDEO + "\",\"imageUrl\":\"https://media.kspo.or.kr/fixture/scene.jpg\",\"duration\":\"00:42\",\"bodyPart\":\"하체\",\"equipment\":\"맨몸\",\"sets\":\"3세트\",\"repetitions\":\"10회\"}]}";

    @Test public void fullCardDisplaysOptionalMetadataSourceAndCapturesOnlyReturnedUrls() throws Exception {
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
                answer.findViewWithTag("exercise-guide-video-0").performClick();
                answer.findViewWithTag("exercise-guide-source-0").performClick();
            });
            assertEquals(2, opened.size()); assertEquals(Intent.ACTION_VIEW, opened.get(0).getAction());
            assertTrue(opened.get(0).hasCategory(Intent.CATEGORY_BROWSABLE));
            assertEquals(VIDEO, opened.get(0).getDataString());
            assertEquals(ExerciseGuides.SOURCE_URL, opened.get(1).getDataString());
            onView(withText(TITLE)).check(matches(isDisplayed()));
            onView(withText("스쿼트 기본 자세")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("운동 부위 · 하체")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("기구 · 맨몸")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("세트 · 3세트\n반복 · 10회\n재생시간 · 00:42")).perform(scrollTo()).check(matches(isDisplayed()));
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

    @Test public void noBrowserHandlerFallsBackToSystemVideoIntentAndMissingMetadataStaysAbsent() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            List<Intent> attempts = new ArrayList<>();
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) {
                        attempts.add(intent);
                        if (intent.hasCategory(Intent.CATEGORY_BROWSABLE)) throw new ActivityNotFoundException("Fixture has no browser");
                    }
                };
                ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"플랭크\",\"videoUrl\":\"" + VIDEO + "\"}]}"));
                ExerciseGuidesView view = new ExerciseGuidesView(context, value, null);
                assertEquals("플랭크", ((TextView) view.findViewWithTag("exercise-guide-title-0")).getText().toString());
                view.findViewWithTag("exercise-guide-video-0").performClick();
            });
            assertEquals(2, attempts.size()); assertEquals("video/*", attempts.get(1).getType());
            assertEquals(VIDEO, attempts.get(1).getDataString());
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
