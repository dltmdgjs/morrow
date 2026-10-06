package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.DailyMacroIntake;
import com.daniel.health.morrow.data.DailyMacroIntake.Summary;
import com.daniel.health.morrow.ui.DailyMacroIntakeView;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.IntakeGaugeView;
import com.daniel.health.morrow.ui.NutrientBarView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Synthetic daily totals only: no real account, LiveActivity, gateway or HTTP request. */
@RunWith(AndroidJUnit4.class)
public final class HomeMacroIntakeLayoutTest {
    private static final String[] KEYS = {"carbohydrate", "protein", "fat"};
    private static final int[] COLORS = {DesignUi.BLUE, 0xFF538F88, 0xFFC88F5B};

    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void normalFontGoalsAreSmallGrayAndImmediatelyBesideActualIntake() throws Exception {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(summary("125", "50", "33.35", member()));
            fixture.host.onActivity(activity -> {
                DailyMacroIntakeView view = fixture.macros;
                assertEquals(DesignUi.dp(activity, 320) - 2 * DesignUi.dp(activity, 24)
                        - 2 * DesignUi.dp(activity, 20), view.getWidth());
                assertTrue("Three rows must remain compact: " + view.getHeight(),
                        view.getHeight() <= DesignUi.dp(activity, 190));
                assertEquals("125 g", amount(view, "carbohydrate").getText().toString());
                assertEquals("50 g", amount(view, "protein").getText().toString());
                assertEquals("33.35 g", amount(view, "fat").getText().toString());
                assertEquals("/ 250 g", target(view, "carbohydrate").getText().toString());
                assertEquals("/ 100 g", target(view, "protein").getText().toString());
                assertEquals("/ 66.7 g", target(view, "fat").getText().toString());
                for (int i = 0; i < KEYS.length; i++) {
                    String key = KEYS[i];
                    TextView actual = amount(view, key), goal = target(view, key);
                    LinearLayout values = view.findViewWithTag(DailyMacroIntakeView.tag(key, "values"));
                    assertEquals(LinearLayout.HORIZONTAL, values.getOrientation());
                    assertEquals(16f, actual.getTextSize() / actual.getResources().getDisplayMetrics().scaledDensity, .01f);
                    assertEquals(11f, goal.getTextSize() / goal.getResources().getDisplayMetrics().scaledDensity, .01f);
                    assertTrue(goal.getTextSize() < actual.getTextSize());
                    assertEquals(DesignUi.INK, actual.getCurrentTextColor());
                    assertEquals(DesignUi.MUTED, goal.getCurrentTextColor());
                    assertEquals(actual.getRight() + DesignUi.dp(activity, 4), goal.getLeft());
                    assertEquals(actual.getTop() + actual.getBaseline(), goal.getTop() + goal.getBaseline());
                    assertEquals(DesignUi.dp(activity, 6), bar(view, key).getHeight());
                    assertBarPixels(bar(view, key), COLORS[i], NutrientBarView.TRACK_COLOR);
                }
                assertEquals("하루 목표량 기준 · 탄단지 50·20·30%",
                        ((TextView) view.findViewWithTag(DailyMacroIntakeView.PLAN_TAG)).getText().toString());
                assertAllTextFits(fixture.card);
                assertNoStockProgressBar(view);
            });
            captureIfRequested("home-macros-320dp-synthetic.png");
        }
    }

    @Test public void largeFontAt320DpReflowsWithoutClippingAndEveryMacroRemainsReadable() throws Exception {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(summary("125", "100", "100", member()));
            fixture.host.onActivity(activity -> {
                assertEquals(DesignUi.dp(activity, 320), fixture.screen.scroll.getWidth());
                assertTrue(fixture.screen.scroll.canScrollVertically(1));
                View previous = null;
                for (String key : KEYS) {
                    LinearLayout heading = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "heading"));
                    LinearLayout row = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "row"));
                    assertEquals(LinearLayout.VERTICAL, heading.getOrientation());
                    assertEquals(1.8f, amount(fixture.macros, key).getResources().getConfiguration().fontScale, .001f);
                    if (previous != null) assertTrue("Macro rows must not overlap", row.getTop() >= previous.getBottom());
                    previous = row;
                }
                assertAllTextFits(fixture.card);
            });
            captureIfRequested("home-macros-320dp-large-font-synthetic.png");
            for (String key : KEYS) {
                onView(withTagValue(is((Object) DailyMacroIntakeView.tag(key, "row")))).perform(scrollTo()).check(matches(isDisplayed()));
                fixture.host.onActivity(activity -> {
                    View row = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "row"));
                    row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight()), true);
                });
                idle();
                fixture.host.onActivity(activity -> assertFullyVisible(fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "row"))));
            }
            onView(withTagValue(is((Object) DailyMacroIntakeView.PLAN_TAG))).perform(scrollTo()).check(matches(isDisplayed()));
            fixture.host.onActivity(activity -> assertFullyVisible(fixture.macros.findViewWithTag(DailyMacroIntakeView.PLAN_TAG)));
            captureIfRequested("home-macros-320dp-large-font-synthetic-bottom.png");
        }
    }

    @Test public void repeatedDailyUpdatesKeepZeroUnknownAndMissingGoalsDistinctWithoutStaleBars() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(summary("125", "100", "100", member()));
            fixture.host.onActivity(activity -> {
                DailyMacroIntakeView view = fixture.macros;
                TextView originalAmount = amount(view, "carbohydrate"), originalTarget = target(view, "carbohydrate");
                NutrientBarView originalBar = bar(view, "carbohydrate");
                assertBarPixels(originalBar, COLORS[0], NutrientBarView.TRACK_COLOR);
                assertBarPixels(bar(view, "protein"), COLORS[1], COLORS[1]);
                assertBarPixels(bar(view, "fat"), COLORS[2], COLORS[2]);
                assertEquals("100 g", amount(view, "fat").getText().toString());
                assertEquals("/ 66.7 g", target(view, "fat").getText().toString());
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, originalBar.getImportantForAccessibility());
                assertNull(originalBar.createAccessibilityNodeInfo().getRangeInfo());

                view.update(summary("500", "200", "133.4", member()));
                assertEquals("500 g", originalAmount.getText().toString());
                for (int i = 0; i < KEYS.length; i++) assertBarPixels(bar(view, KEYS[i]), COLORS[i], COLORS[i]);

                view.update(summary("0", null, "0", member()));
                assertEquals("0 g", originalAmount.getText().toString());
                assertFalse(originalAmount.getContentDescription().toString().contains("미확인"));
                assertEquals("— g", amount(view, "protein").getText().toString());
                assertTrue(amount(view, "protein").getContentDescription().toString().contains("미확인"));
                for (String key : KEYS) assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);

                view.update(summary("125", "50", "33.35", null));
                assertEquals("125 g", originalAmount.getText().toString());
                for (String key : KEYS) {
                    assertEquals("/ 목표 미설정", target(view, key).getText().toString());
                    assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);
                }

                view.update(null);
                for (String key : KEYS) {
                    assertEquals("— g", amount(view, key).getText().toString());
                    assertEquals("/ 목표 미설정", target(view, key).getText().toString());
                    assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);
                }

                view.update(summary("125", "50", "33.35", member()));
                assertSame(originalAmount, amount(view, "carbohydrate"));
                assertSame(originalTarget, target(view, "carbohydrate"));
                assertSame(originalBar, bar(view, "carbohydrate"));
                assertEquals("/ 250 g", originalTarget.getText().toString());
                assertBarPixels(originalBar, COLORS[0], NutrientBarView.TRACK_COLOR);
            });
            idle();
            fixture.host.onActivity(activity -> assertAllTextFits(fixture.card));
        }
    }

    @Test public void longDailyTotalsAndMissingGoalReflowAtLargeFontWithoutEllipsis() {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(summary("123456789.12", "0", null, null));
            fixture.host.onActivity(activity -> {
                assertEquals("123456789.12 g", amount(fixture.macros, "carbohydrate").getText().toString());
                LinearLayout values = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag("carbohydrate", "values"));
                assertEquals(LinearLayout.VERTICAL, values.getOrientation());
                assertEquals("/ 목표 미설정", target(fixture.macros, "carbohydrate").getText().toString());
                assertAllTextFits(fixture.card);
            });
            fixture.update(summary("125", "50", "33.35", member()));
            fixture.host.onActivity(activity -> {
                LinearLayout values = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag("carbohydrate", "values"));
                assertEquals("A reused value line returns to adjacent layout", LinearLayout.HORIZONTAL, values.getOrientation());
                assertAllTextFits(fixture.card);
            });
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        DesignUi.Screen screen;
        LinearLayout card;
        DailyMacroIntakeView macros;

        Fixture(float fontScale) {
            host.onActivity(activity -> {
                screen = DesignUi.screen(activity);
                FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), DesignUi.dp(activity, 480));
                layout.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(layout);
                Context context = fontContext(activity, fontScale);
                card = DesignUi.column(context);
                int padding = DesignUi.dp(context, 20);
                card.setPadding(padding, padding, padding, padding);
                card.setBackground(DesignUi.round(context, DesignUi.WHITE, 20, DesignUi.LINE));
                DesignUi.add(card, DesignUi.text(context, "섭취 칼로리", 14, DesignUi.INK, true), 0);
                card.addView(new IntakeGaugeView(context, 1000, 2000), new LinearLayout.LayoutParams(-1, DesignUi.dp(context, 178)));
                TextView balance = DesignUi.text(context, "목표까지 1000 kcal", 12, DesignUi.MUTED, false);
                balance.setGravity(Gravity.CENTER);
                DesignUi.add(card, balance, 6);
                macros = new DailyMacroIntakeView(context);
                DesignUi.add(card, macros, 14);
                DesignUi.add(screen.content, card, 0);
            });
            idle();
        }

        void update(Summary summary) { host.onActivity(activity -> macros.update(summary)); idle(); }
        @Override public void close() { host.close(); }
    }

    private static Context fontContext(MainActivity activity, float scale) {
        if (scale == 1f) return activity;
        Configuration configuration = new Configuration(activity.getResources().getConfiguration());
        configuration.fontScale = scale;
        ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme());
        context.applyOverrideConfiguration(configuration);
        return context;
    }

    private static JsonObject member() {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true);
        member.addProperty("dailyCalorieGoal", "2000");
        return member;
    }

    private static Summary summary(String carbohydrate, String protein, String fat, JsonObject member) {
        JsonObject totals = new JsonObject();
        if (carbohydrate != null) totals.addProperty("carbohydrate", carbohydrate);
        if (protein != null) totals.addProperty("protein", protein);
        if (fat != null) totals.addProperty("fat", fat);
        return DailyMacroIntake.calculate(totals, member);
    }

    private static TextView amount(DailyMacroIntakeView view, String key) { return view.findViewWithTag(DailyMacroIntakeView.tag(key, "amount")); }
    private static TextView target(DailyMacroIntakeView view, String key) { return view.findViewWithTag(DailyMacroIntakeView.tag(key, "target")); }
    private static NutrientBarView bar(DailyMacroIntakeView view, String key) { return view.findViewWithTag(DailyMacroIntakeView.tag(key, "bar")); }

    private static void assertBarPixels(NutrientBarView bar, int beforeMiddle, int afterMiddle) {
        assertTrue(bar.getWidth() > 0);
        assertTrue(bar.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(bar.getWidth(), bar.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            bar.draw(new Canvas(bitmap));
            assertEquals(beforeMiddle, bitmap.getPixel(Math.round(bar.getWidth() * .45f), bar.getHeight() / 2));
            assertEquals(afterMiddle, bitmap.getPixel(Math.round(bar.getWidth() * .55f), bar.getHeight() / 2));
            assertEquals(afterMiddle, bitmap.getPixel(bar.getWidth() - 2, bar.getHeight() / 2));
        } finally { bitmap.recycle(); }
    }

    private static void assertAllTextFits(View root) {
        for (TextView text : textViews(root)) {
            if (text.getVisibility() != View.VISIBLE || text.getText().length() == 0) continue;
            Layout layout = text.getLayout();
            assertNotNull("Text must be laid out", layout);
            int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
            assertTrue(layout.getLineEnd(layout.getLineCount() - 1) >= text.getText().length());
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals("No truncated text", 0, layout.getEllipsisCount(line));
                assertTrue("Text exceeds width: " + text.getText(), layout.getLineMax(line) <= width + 1);
            }
            assertTrue("Text exceeds height: " + text.getText(),
                    layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
        }
    }

    private static List<TextView> textViews(View root) {
        List<TextView> result = new ArrayList<>();
        if (root instanceof TextView) result.add((TextView) root);
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) result.addAll(textViews(((ViewGroup) root).getChildAt(i)));
        return result;
    }

    private static void assertNoStockProgressBar(View root) {
        assertFalse(root instanceof ProgressBar);
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) assertNoStockProgressBar(((ViewGroup) root).getChildAt(i));
    }

    private static void assertFullyVisible(View view) {
        Rect visible = new Rect();
        assertTrue(view.getGlobalVisibleRect(visible));
        assertEquals("Complete width for " + view.getTag() + ": " + visible, view.getWidth(), visible.width());
        assertEquals("Complete height for " + view.getTag() + ": " + visible, view.getHeight(), visible.height());
    }

    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("homeMacroScreenshots"))) return;
        idle();
        SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("home-macros-synthetic");
        assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
