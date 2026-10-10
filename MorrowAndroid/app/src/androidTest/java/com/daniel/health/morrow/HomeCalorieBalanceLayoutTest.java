package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.DailyCalorieBalance;
import com.daniel.health.morrow.data.DailyCalorieBalance.Summary;
import com.daniel.health.morrow.data.DailyMacroIntake;
import com.daniel.health.morrow.ui.CalorieBalanceView;
import com.daniel.health.morrow.ui.DailyMacroIntakeView;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.IntakeGaugeView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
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

/** Synthetic daily totals only: no real account, LiveActivity, gateway, HTTP, or database. */
@RunWith(AndroidJUnit4.class)
public final class HomeCalorieBalanceLayoutTest {
    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void exerciseAddsToRemainingWhileZeroAndOverageStayDistinctAcrossUpdates() throws Exception {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(summary("1500", "300", member()));
            captureIfRequested("home-calorie-balance-320dp-synthetic.png");
            fixture.host.onActivity(activity -> {
                TextView amount = amount(fixture.balance), exercise = exercise(fixture.balance);
                assertEquals("남은 섭취 800 kcal", amount.getText().toString());
                assertEquals("운동 소모 300 kcal 반영", exercise.getText().toString());
                assertEquals(View.VISIBLE, exercise.getVisibility());
                assertEquals(DesignUi.INK, amount.getCurrentTextColor());
                assertEquals(DesignUi.MUTED, exercise.getCurrentTextColor());
                assertTrue(exercise.getTextSize() < amount.getTextSize());
                assertAllTextFits(fixture.card);
                assertUnchangedIntakeAndMacroPresentation(fixture);

                fixture.balance.update(summary("1500", "0", member()));
                assertSame(amount, amount(fixture.balance));
                assertSame(exercise, exercise(fixture.balance));
                assertEquals("남은 섭취 500 kcal", amount.getText().toString());
                assertHiddenExercise(fixture.balance);

                fixture.balance.update(summary("2000", "0", member()));
                assertEquals("남은 섭취 0 kcal", amount.getText().toString());
                assertHiddenExercise(fixture.balance);

                JsonObject decimalGoal = member();
                decimalGoal.addProperty("dailyCalorieGoal", "2000.01");
                fixture.balance.update(summary("2000", "0", decimalGoal));
                assertEquals("남은 섭취 0.01 kcal", amount.getText().toString());
                decimalGoal.addProperty("dailyCalorieGoal", "1999.99");
                fixture.balance.update(summary("2000", "0", decimalGoal));
                assertEquals("0.01 kcal 초과", amount.getText().toString());

                fixture.balance.update(summary("2500", "300", member()));
                assertEquals("200 kcal 초과", amount.getText().toString());
                assertEquals("운동 소모 300 kcal 반영", exercise.getText().toString());
                assertEquals(View.VISIBLE, exercise.getVisibility());
                assertUnchangedIntakeAndMacroPresentation(fixture);
            });
            idle();
            fixture.host.onActivity(activity -> assertAllTextFits(fixture.card));
        }
    }

    @Test public void missingInputsNeverBecomeZeroAndUpdatesClearPreviouslyAppliedExercise() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(summary("1500", "300", member()));
            fixture.host.onActivity(activity -> {
                fixture.balance.update(summary("1500", null, member()));
                assertEquals("칼로리 기록 미확인", amount(fixture.balance).getText().toString());
                assertEquals("운동 소모량 미확인", exercise(fixture.balance).getText().toString());
                assertEquals(View.VISIBLE, exercise(fixture.balance).getVisibility());
                assertFalse(exercise(fixture.balance).getText().toString().contains("반영"));

                fixture.balance.update(summary(null, "300", member()));
                assertEquals("칼로리 기록 미확인", amount(fixture.balance).getText().toString());
                assertEquals("운동 소모 300 kcal", exercise(fixture.balance).getText().toString());
                assertFalse(exercise(fixture.balance).getText().toString().contains("반영"));

                fixture.balance.update(summary("1500", "300", null));
                assertEquals("목표 미설정", amount(fixture.balance).getText().toString());
                assertEquals("운동 소모 300 kcal", exercise(fixture.balance).getText().toString());

                fixture.balance.update(summary(null, "0", member()));
                assertEquals("칼로리 기록 미확인", amount(fixture.balance).getText().toString());
                assertHiddenExercise(fixture.balance);

                fixture.balance.update(null);
                assertEquals("칼로리 기록 미확인", amount(fixture.balance).getText().toString());
                assertHiddenExercise(fixture.balance);

                fixture.balance.update(summary("0", "0", member()));
                assertEquals("남은 섭취 2,000 kcal", amount(fixture.balance).getText().toString());
                assertHiddenExercise(fixture.balance);
            });
            idle();
            fixture.host.onActivity(activity -> assertAllTextFits(fixture.card));
        }
    }

    @Test public void largeFontAt320DpWrapsBalanceWithoutClippingOrStackingMacroCells() throws Exception {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(summary("1500", "300", member()));
            fixture.host.onActivity(activity -> {
                assertEquals(DesignUi.dp(activity, 320), fixture.screen.scroll.getWidth());
                assertEquals(DesignUi.dp(activity, 320) - 2 * DesignUi.dp(activity, 20)
                        - 2 * DesignUi.dp(activity, 16), fixture.balance.getWidth());
                assertEquals(1.8f, amount(fixture.balance).getResources().getConfiguration().fontScale, .001f);
                assertAllTextFits(fixture.card);
                assertUnchangedIntakeAndMacroPresentation(fixture);
            });
            scrollToBalance(fixture);
            captureIfRequested("home-calorie-balance-320dp-large-font-synthetic.png");

            fixture.update(summary("2147483647", "300", member()));
            fixture.host.onActivity(activity -> {
                assertEquals("2,147,481,347 kcal 초과", amount(fixture.balance).getText().toString());
                assertAllTextFits(fixture.card);
                assertUnchangedIntakeAndMacroPresentation(fixture);
            });
            scrollToBalance(fixture);

            fixture.update(summary("1500", null, null));
            fixture.host.onActivity(activity -> {
                assertEquals("목표 미설정", amount(fixture.balance).getText().toString());
                assertEquals("운동 소모량 미확인", exercise(fixture.balance).getText().toString());
                assertAllTextFits(fixture.card);
                assertUnchangedIntakeAndMacroPresentation(fixture);
            });
            scrollToBalance(fixture);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        DesignUi.Screen screen;
        LinearLayout card;
        IntakeGaugeView gauge;
        CalorieBalanceView balance;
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
                gauge = new IntakeGaugeView(context, 1500, 2000);
                card.addView(gauge, new LinearLayout.LayoutParams(-1, DesignUi.dp(context, 178)));
                balance = new CalorieBalanceView(context);
                DesignUi.add(card, balance, 6);
                macros = new DailyMacroIntakeView(context);
                JsonObject nutrition = new JsonObject();
                nutrition.addProperty("carbohydrate", "125");
                nutrition.addProperty("protein", "50");
                nutrition.addProperty("fat", "33.35");
                macros.update(DailyMacroIntake.calculate(nutrition, member()));
                DesignUi.add(card, macros, 16);
                DesignUi.add(screen.content, card, 0);
            });
            idle();
        }

        void update(Summary summary) { host.onActivity(activity -> balance.update(summary)); idle(); }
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

    private static Summary summary(String intake, String burned, JsonObject member) {
        JsonObject nutrition = new JsonObject(), exercise = new JsonObject();
        if (intake != null) nutrition.addProperty("totalCalories", intake);
        if (burned != null) exercise.addProperty("totalCaloriesBurned", burned);
        return DailyCalorieBalance.calculate(nutrition, exercise, member);
    }

    private static TextView amount(CalorieBalanceView view) { return view.findViewWithTag(CalorieBalanceView.TAG_AMOUNT); }
    private static TextView exercise(CalorieBalanceView view) { return view.findViewWithTag(CalorieBalanceView.TAG_EXERCISE); }

    private static void assertHiddenExercise(CalorieBalanceView view) {
        assertEquals(View.GONE, exercise(view).getVisibility());
        assertEquals("", exercise(view).getText().toString());
    }

    private static void assertUnchangedIntakeAndMacroPresentation(Fixture fixture) {
        assertEquals("섭취 1,500 kcal, 목표 2,000 kcal, 목표 대비 75%", fixture.gauge.getContentDescription().toString());
        assertEquals(LinearLayout.HORIZONTAL, fixture.macros.getOrientation());
        assertEquals(3, fixture.macros.getChildCount());
        View previous = null;
        for (String key : new String[]{"carbohydrate", "protein", "fat"}) {
            View cell = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag(key, "row"));
            assertNotNull(cell);
            if (previous != null) {
                assertEquals(previous.getTop(), cell.getTop());
                assertTrue(previous.getRight() <= cell.getLeft());
            }
            previous = cell;
        }
        TextView target = fixture.macros.findViewWithTag(DailyMacroIntakeView.tag("carbohydrate", "target"));
        assertEquals("/ 250 g", target.getText().toString());
    }

    private static void assertAllTextFits(View root) {
        if (root instanceof TextView && root.getVisibility() == View.VISIBLE) {
            TextView text = (TextView) root;
            if (text.getText().length() > 0) {
                Layout layout = text.getLayout();
                assertNotNull("Text must be laid out: " + text.getText(), layout);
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
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) assertAllTextFits(group.getChildAt(i));
        }
    }

    private static void scrollToBalance(Fixture fixture) {
        onView(withTagValue(is((Object) CalorieBalanceView.TAG))).perform(scrollTo()).check(matches(isDisplayed()));
        idle();
        fixture.host.onActivity(activity -> {
            Rect visible = new Rect();
            assertTrue(fixture.balance.getGlobalVisibleRect(visible));
            assertEquals(fixture.balance.getWidth(), visible.width());
            assertEquals(fixture.balance.getHeight(), visible.height());
        });
    }

    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("homeCalorieBalanceScreenshots"))) return;
        idle();
        SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("home-calorie-balance-synthetic");
        assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
