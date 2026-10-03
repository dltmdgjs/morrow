package com.daniel.health.morrow;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.CoachAnswerView;
import com.daniel.health.morrow.ui.DesignUi;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import org.hamcrest.Matcher;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** A clearly labeled, local rendering fixture. Never inserted into live records or chat state. */
@RunWith(AndroidJUnit4.class)
public final class AnswerLayoutFixtureTest {
    private static final String TITLE = "레이아웃 테스트 · 실제 AI 답변 아님";
    private static final String SAMPLE = "## 점심 식단\n- 현미밥 100g\n- 두부 150g\n"
            + "## 운동\n- 걷기 20분\n|영양소|기록값|\n|---|---|\n"
            + "|섭취 열량|580 kcal|\n|단백질|32 g|";

    @Test public void headingsItemsAndTablesRenderAsSelectableNativeText() throws Exception {
        AtomicReference<DesignUi.Screen> fixture = new AtomicReference<>();
        // The local preview activity is only a host; no AuthActivity, LiveState or gateway is used.
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                DesignUi.Screen screen = DesignUi.screen(activity);
                fixture.set(screen);
                TextView title = DesignUi.text(activity, TITLE, 20, DesignUi.INK, true);
                ViewCompat.setAccessibilityHeading(title, true);
                screen.content.addView(title);
                DesignUi.add(screen.content, DesignUi.text(activity,
                        "아래 음식·운동·수치는 화면 검증용 샘플입니다.", 13, DesignUi.MUTED, false), 10);
                CoachAnswerView answer = new CoachAnswerView(activity, SAMPLE);
                DesignUi.add(screen.content, answer, 20);
                assertEquals(8, answer.getChildCount());
                for (int i = 0; i < answer.getChildCount(); i++) {
                    assertTrue(answer.getChildAt(i) instanceof TextView);
                    assertTrue(((TextView) answer.getChildAt(i)).isTextSelectable());
                }
                assertTrue(ViewCompat.isAccessibilityHeading(answer.getChildAt(0)));
                assertTrue(ViewCompat.isAccessibilityHeading(answer.getChildAt(3)));
            });
            onView(withText(TITLE)).check(matches(isDisplayed()));
            onView(withText("점심 식단")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("•  현미밥 100g")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("•  두부 150g")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("•  걷기 20분")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("단백질   ·   32 g")).perform(scrollTo()).check(matches(isDisplayed()));
            if ("true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) {
                host.onActivity(activity -> fixture.get().scroll.scrollTo(0, 0));
                captureFixture();
            }
        }
    }

    private static void captureFixture() throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<android.view.View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the explicitly labeled layout fixture"; }
            @Override public void perform(UiController controller, android.view.View view) {
                controller.loopMainThreadForAtLeast(3000);
            }
        });
        onView(withText(TITLE)).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "11-answer-layout-fixture.png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { screenshot.recycle(); }
    }
}
