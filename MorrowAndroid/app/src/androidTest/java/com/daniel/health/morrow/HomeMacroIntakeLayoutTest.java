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

    @Test public void normalFontKeepsThreeCompactHorizontalCellsAndSmallGrayGoals() throws Exception {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(summary("125", "50", "33.35", member()));
            fixture.host.onActivity(activity -> {
                DailyMacroIntakeView view = fixture.macros;
                assertEquals(DesignUi.dp(activity, 320) - 2 * DesignUi.dp(activity, 20)
                        - 2 * DesignUi.dp(activity, 16), view.getWidth());
                assertTrue("Three horizontal cells must remain compact: " + view.getHeight(),
                        view.getHeight() <= DesignUi.dp(activity, 85));
                assertHorizontalCells(view);
                assertEquals("125", amount(view, "carbohydrate").getText().toString());
                assertEquals("50", amount(view, "protein").getText().toString());
                assertEquals("33.35", amount(view, "fat").getText().toString());
                assertEquals("/ 250 g", target(view, "carbohydrate").getText().toString());
                assertEquals("/ 100 g", target(view, "protein").getText().toString());
                assertEquals("/ 66.7 g", target(view, "fat").getText().toString());
                for (int i = 0; i < KEYS.length; i++) {
                    String key = KEYS[i];
                    TextView actual = amount(view, key), goal = target(view, key);
                    LinearLayout values = view.findViewWithTag(DailyMacroIntakeView.tag(key, "values"));
                    TextView label = view.findViewWithTag(DailyMacroIntakeView.tag(key, "label"));
                    assertEquals("Typical known-goal values stay adjacent", LinearLayout.HORIZONTAL, values.getOrientation());
                    assertEquals(11f, label.getTextSize() / label.getResources().getDisplayMetrics().scaledDensity, .01f);
                    assertEquals(14f, actual.getTextSize() / actual.getResources().getDisplayMetrics().scaledDensity, .01f);
                    assertEquals(10f, goal.getTextSize() / goal.getResources().getDisplayMetrics().scaledDensity, .01f);
                    assertTrue(goal.getTextSize() < actual.getTextSize());
                    assertEquals(DesignUi.MUTED, label.getCurrentTextColor());
                    assertEquals(DesignUi.INK, actual.getCurrentTextColor());
                    assertEquals(DesignUi.MUTED, goal.getCurrentTextColor());
                    assertTrue("The shared displayed unit remains explicit to accessibility",
                            actual.getContentDescription().toString().contains(actual.getText() + " g"));
                    assertTrue("Goal must immediately follow its actual amount", goal.getLeft() >= actual.getRight());
                    assertTrue("No wide gap between actual and goal", goal.getLeft() - actual.getRight() <= DesignUi.dp(activity, 4));
                    assertEquals(actual.getTop() + actual.getBaseline(), goal.getTop() + goal.getBaseline());
                    assertEquals(DesignUi.dp(activity, 6), bar(view, key).getHeight());
                    assertBarPixels(bar(view, key), COLORS[i], NutrientBarView.TRACK_COLOR);
                }
                assertEquals("Only the three nutrient cells remain", 3, view.getChildCount());
                assertAllTextFits(fixture.card);
                assertNoStockProgressBar(view);
            });
            captureIfRequested("home-macros-320dp-synthetic.png");
        }
    }

    @Test public void largeFontAt320DpReflowsInsideEachOfThreeHorizontalCellsWithoutClipping() throws Exception {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(summary("125", "100", "100", member()));
            fixture.host.onActivity(activity -> {
                assertEquals(DesignUi.dp(activity, 320), fixture.screen.scroll.getWidth());
                assertHorizontalCells(fixture.macros);
                for (String key : KEYS) {
                    assertEquals(1.8f, amount(fixture.macros, key).getResources().getConfiguration().fontScale, .001f);
                    assertTrue("Large-font text reflows inside its cell", amount(fixture.macros, key).getWidth()
                            <= ((View) fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "row"))).getWidth());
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
            onView(withTagValue(is((Object) DailyMacroIntakeView.TAG))).perform(scrollTo()).check(matches(isDisplayed()));
            fixture.host.onActivity(activity -> {
                assertHorizontalCells(fixture.macros);
                assertFullyVisible(fixture.macros);
            });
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
                assertEquals("100", amount(view, "fat").getText().toString());
                assertEquals("/ 66.7 g", target(view, "fat").getText().toString());
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, originalBar.getImportantForAccessibility());
                assertNull(originalBar.createAccessibilityNodeInfo().getRangeInfo());

                view.update(summary("500", "200", "133.4", member()));
                assertEquals("500", originalAmount.getText().toString());
                for (int i = 0; i < KEYS.length; i++) assertBarPixels(bar(view, KEYS[i]), COLORS[i], COLORS[i]);

                view.update(summary("0", null, "0", member()));
                assertEquals("0", originalAmount.getText().toString());
                assertFalse(originalAmount.getContentDescription().toString().contains("미확인"));
                assertEquals("—", amount(view, "protein").getText().toString());
                assertTrue(amount(view, "protein").getContentDescription().toString().contains("미확인"));
                for (String key : KEYS) assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);

                view.update(summary("125", "50", "33.35", null));
                assertEquals("125 g", originalAmount.getText().toString());
                for (String key : KEYS) {
                    assertEquals("목표 미설정", target(view, key).getText().toString());
                    assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);
                }

                view.update(null);
                for (String key : KEYS) {
                    assertEquals("— g", amount(view, key).getText().toString());
                    assertEquals("목표 미설정", target(view, key).getText().toString());
                    assertBarPixels(bar(view, key), NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);
                }

                view.update(summary("125", "50", "33.35", member()));
                assertSame(originalAmount, amount(view, "carbohydrate"));
                assertSame(originalTarget, target(view, "carbohydrate"));
                assertSame(originalBar, bar(view, "carbohydrate"));
                assertEquals("/ 250 g", originalTarget.getText().toString());
                assertBarPixels(originalBar, COLORS[0], NutrientBarView.TRACK_COLOR);
                assertHorizontalCells(view);
            });
            idle();
            fixture.host.onActivity(activity -> assertAllTextFits(fixture.card));
        }
    }

    @Test public void longDailyTotalsAndMissingGoalWrapInsideCellsWithoutStackingNutrients() {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(summary("123456789.12", "0", null, null));
            fixture.host.onActivity(activity -> {
                assertEquals("123456789.12 g", amount(fixture.macros, "carbohydrate").getText().toString());
                LinearLayout values = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag("carbohydrate", "values"));
                assertEquals(LinearLayout.VERTICAL, values.getOrientation());
                assertEquals("목표 미설정", target(fixture.macros, "carbohydrate").getText().toString());
                assertHorizontalCells(fixture.macros);
                assertAllTextFits(fixture.card);
            });
            fixture.update(summary("125", "50", "33.35", member()));
            fixture.host.onActivity(activity -> {
                assertHorizontalCells(fixture.macros);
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
                screen.content.setPadding(DesignUi.dp(activity, 20), DesignUi.dp(activity, 16),
                        DesignUi.dp(activity, 20), DesignUi.dp(activity, 28));
                FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), DesignUi.dp(activity, 480));
                layout.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(layout);
                Context context = fontContext(activity, fontScale);
                card = DesignUi.column(context);
                int padding = DesignUi.dp(context, 16);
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

    private static void assertHorizontalCells(DailyMacroIntakeView view) {
        assertEquals("Nutrients must never become stacked rows", LinearLayout.HORIZONTAL, view.getOrientation());
        assertEquals(3, view.getChildCount());
        LinearLayout previous = null;
        View previousBar = null;
        for (String key : KEYS) {
            LinearLayout cell = view.findViewWithTag(DailyMacroIntakeView.tag(key, "row"));
            assertNotNull(cell);
            assertEquals(LinearLayout.VERTICAL, cell.getOrientation());
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) cell.getLayoutParams();
            assertEquals("Equal-weight nutrient cells", 1f, params.weight, 0f);
            assertEquals(0, params.width);
            assertTrue(cell.getWidth() > 0);
            assertTrue("Cell stays within horizontal component", cell.getLeft() >= 0 && cell.getRight() <= view.getWidth());
            if (previous != null) {
                assertEquals("Nutrient cells stay on the same line", previous.getTop(), cell.getTop());
                assertTrue("Horizontal cells must not overlap", previous.getRight() <= cell.getLeft());
                assertTrue("Cell widths differ only by rounding", Math.abs(previous.getWidth() - cell.getWidth()) <= 1);
            }
            View values = view.findViewWithTag(DailyMacroIntakeView.tag(key, "values"));
            View bar = bar(view, key);
            assertTrue("Bar is below its nutrient values", bar.getTop() >= values.getBottom());
            assertTrue("Bar remains inside its own cell", bar.getLeft() >= 0 && bar.getRight() <= cell.getWidth());
            if (previousBar != null) assertEquals("All compact bars share a baseline",
                    previous.getTop() + previousBar.getBottom(), cell.getTop() + bar.getBottom());
            previous = cell;
            previousBar = bar;
        }
    }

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
