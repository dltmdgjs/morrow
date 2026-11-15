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
import com.daniel.health.morrow.data.FoodNutritionPreview;
import com.daniel.health.morrow.data.FoodNutritionPreview.Preview;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.daniel.health.morrow.ui.NutrientBarView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Synthetic card fixtures only: no session, production editor, gateway or HTTP request. */
@RunWith(AndroidJUnit4.class)
public final class FoodNutritionPreviewLayoutTest {
    private static final String[] KEYS = {"calories", "carbohydrate", "protein", "fat"};

    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void normalFontNutritionCardRemainsCompactAndShowsOnlyThisMeal() throws Exception {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(catalogPreview("150", food("400"), member()));
            fixture.host.onActivity(activity -> {
                FoodNutritionCard card = fixture.card;
                assertEquals(DesignUi.dp(activity, 272), card.getWidth());
                assertTrue("Normal-font card should stay compact: " + card.getHeight(),
                        card.getHeight() <= DesignUi.dp(activity, 350));
                assertEquals("600 kcal", amount(card, "calories").getText().toString());
                assertEquals("75 g", amount(card, "carbohydrate").getText().toString());
                assertEquals("30 g", amount(card, "protein").getText().toString());
                assertEquals("15 g", amount(card, "fat").getText().toString());
                assertEquals("하루 목표 2000 kcal · 목표 대비 30%", comparison(card, "calories").getText().toString());
                assertEquals("하루 목표 66.7 g · 목표 대비 22.5%", comparison(card, "fat").getText().toString());
                assertEquals("하루 목표 대비 · 이번 식사만",
                        ((TextView) card.findViewWithTag(FoodNutritionCard.COMPARISON_TAG)).getText().toString());
                assertEquals(View.GONE, card.findViewWithTag(FoodNutritionCard.SOURCE_TAG).getVisibility());
                assertAllTextFits(card);
                assertNoStockProgressBar(card);
            });
            captureIfRequested("food-nutrition-320dp-synthetic.png");
        }
    }

    @Test public void calculationBasisOnlyAppearsOnRequestAndDoesNotChangeNutrition() {
        String explanation = "탄단지 목표는 하루 앱 목표 칼로리의 50·20·30% 기준";
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(catalogPreview("150", food("400"), member()));
            onView(withText(explanation)).check(doesNotExist());
            fixture.host.onActivity(activity -> {
                TextView basis = fixture.card.findViewWithTag(FoodNutritionCard.PLAN_TAG);
                assertEquals("계산 기준", basis.getText().toString());
                assertTrue(basis.isClickable()); assertTrue(basis.isFocusable());
            });
            onView(withTagValue(is((Object) FoodNutritionCard.PLAN_TAG))).perform(click());
            onView(withText(explanation)).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText("닫기")).inRoot(isDialog()).perform(click());
            fixture.host.onActivity(activity -> {
                assertEquals("600 kcal", amount(fixture.card, "calories").getText().toString());
                assertEquals("하루 목표 2000 kcal · 목표 대비 30%", comparison(fixture.card, "calories").getText().toString());
                assertEquals("하루 목표 66.7 g · 목표 대비 22.5%", comparison(fixture.card, "fat").getText().toString());
            });
        }
    }

    @Test public void largeFontAt320DpReflowsWithoutClippingAndEveryNutrientCanBeRead() throws Exception {
        try (Fixture fixture = new Fixture(1.8f)) {
            fixture.update(catalogPreview("150", food("400"), member()));
            fixture.host.onActivity(activity -> {
                assertEquals(DesignUi.dp(activity, 320), fixture.screen.scroll.getWidth());
                assertTrue(fixture.screen.scroll.canScrollVertically(1));
                assertAllTextFits(fixture.card);
                View previous = null;
                for (String key : KEYS) {
                    LinearLayout row = fixture.card.findViewWithTag(FoodNutritionCard.tag(key, "row"));
                    LinearLayout heading = (LinearLayout) row.getChildAt(0);
                    assertEquals(LinearLayout.VERTICAL, heading.getOrientation());
                    assertEquals(1.8f, amount(fixture.card, key).getResources().getConfiguration().fontScale, .001f);
                    if (previous != null) assertTrue("Nutrient rows must not overlap", row.getTop() >= previous.getBottom());
                    previous = row;
                }
            });
            captureIfRequested("food-nutrition-320dp-large-font-synthetic.png");
            for (String key : KEYS) {
                onView(withTagValue(is((Object) FoodNutritionCard.tag(key, "row")))).perform(scrollTo()).check(matches(isDisplayed()));
                // Espresso accepts 90% visibility. This fixture requires every line and the bar.
                fixture.host.onActivity(activity -> {
                    View row = fixture.card.findViewWithTag(FoodNutritionCard.tag(key, "row"));
                    row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight()), true);
                });
                idle();
                fixture.host.onActivity(activity -> assertFullyVisible(fixture.card.findViewWithTag(FoodNutritionCard.tag(key, "row"))));
            }
            onView(withTagValue(is((Object) FoodNutritionCard.PLAN_TAG))).perform(scrollTo()).check(matches(isDisplayed()));
            fixture.host.onActivity(activity -> assertFullyVisible(fixture.card.findViewWithTag(FoodNutritionCard.PLAN_TAG)));
            captureIfRequested("food-nutrition-320dp-large-font-synthetic-bottom.png");
        }
    }

    @Test public void reusedCardDistinguishesUnknownZeroMissingGoalAndExcessAndPaintsClampedBars() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.update(catalogPreview("100", food("1000"), member()));
            fixture.host.onActivity(activity -> {
                FoodNutritionCard card = fixture.card;
                NutrientBarView originalBar = bar(card, "calories");
                TextView originalAmount = amount(card, "calories");
                assertEquals("1000 kcal", originalAmount.getText().toString());
                assertEquals("하루 목표 2000 kcal · 목표 대비 50%", comparison(card, "calories").getText().toString());
                assertBarPixels(originalBar, DesignUi.BLUE, NutrientBarView.TRACK_COLOR);
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, originalBar.getImportantForAccessibility());
                assertNull(originalBar.createAccessibilityNodeInfo().getRangeInfo());

                card.update(catalogPreview("100", food("4000"), member()));
                assertEquals("하루 목표 2000 kcal · 목표 대비 200%", comparison(card, "calories").getText().toString());
                assertEquals("4000 kcal", originalAmount.getText().toString());
                assertBarPixels(originalBar, DesignUi.BLUE, DesignUi.BLUE);

                card.update(catalogPreview("", food("4000"), member()));
                assertEquals("— kcal", originalAmount.getText().toString());
                assertTrue(originalAmount.getContentDescription().toString().contains("미확인"));
                assertEquals("하루 목표 2000 kcal · 목표 대비 —", comparison(card, "calories").getText().toString());
                assertBarPixels(originalBar, NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);

                card.update(catalogPreview("100", food("0"), member()));
                assertEquals("0 kcal", originalAmount.getText().toString());
                assertFalse(originalAmount.getContentDescription().toString().contains("미확인"));
                assertEquals("하루 목표 2000 kcal · 목표 대비 0%", comparison(card, "calories").getText().toString());
                assertBarPixels(originalBar, NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);

                card.update(catalogPreview("100", food("1000"), null));
                assertEquals("1000 kcal", originalAmount.getText().toString());
                for (String key : KEYS) assertEquals("목표 미설정", comparison(card, key).getText().toString());
                assertBarPixels(originalBar, NutrientBarView.TRACK_COLOR, NutrientBarView.TRACK_COLOR);

                card.update(catalogPreview("100", food("1000"), member()));
                assertSame(originalAmount, amount(card, "calories"));
                assertSame(originalBar, bar(card, "calories"));
                assertBarPixels(originalBar, DesignUi.BLUE, NutrientBarView.TRACK_COLOR);
                assertAllTextFits(card);
            });
        }
    }

    @Test public void manualAndStoredSourcesKeepPartialValuesAndClearStaleSourceCopy() throws Exception {
        try (Fixture fixture = new Fixture(1.8f)) {
            Map<String, String> entered = values("200");
            entered.put("calories", "700"); entered.put("carbohydrate", "0"); entered.put("fat", "15");
            fixture.update(FoodNutritionPreview.calculate(true, null, null, false, entered, member()));
            fixture.host.onActivity(activity -> {
                assertEquals("700 kcal", amount(fixture.card, "calories").getText().toString());
                assertEquals("0 g", amount(fixture.card, "carbohydrate").getText().toString());
                assertEquals("— g", amount(fixture.card, "protein").getText().toString());
                assertEquals("하루 목표 250 g · 목표 대비 0%", comparison(fixture.card, "carbohydrate").getText().toString());
                assertEquals("하루 목표 100 g · 목표 대비 —", comparison(fixture.card, "protein").getText().toString());
                assertEquals("직접 입력한 영양정보", source(fixture.card).getText().toString());
                assertAllTextFits(fixture.card);
            });
            JsonObject record = new JsonObject();
            record.addProperty("amount", "175.25"); record.addProperty("amountUnit", "ml");
            record.addProperty("calories", "350"); record.addProperty("carbohydrate", "35");
            record.addProperty("protein", "17.5"); record.addProperty("fat", "8.75");
            fixture.update(FoodNutritionPreview.calculate(false, null, record, true, values("350.50"), member()));
            fixture.host.onActivity(activity -> {
                assertEquals("700 kcal", amount(fixture.card, "calories").getText().toString());
                assertEquals("70 g", amount(fixture.card, "carbohydrate").getText().toString());
                assertEquals("기존 기록의 영양 기준", source(fixture.card).getText().toString());
                assertAllTextFits(fixture.card);
            });
            fixture.update(catalogPreview("150", food("400"), member()));
            fixture.host.onActivity(activity -> {
                assertEquals(View.GONE, source(fixture.card).getVisibility());
                assertEquals("", source(fixture.card).getText().toString());
            });
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        DesignUi.Screen screen;
        FoodNutritionCard card;
        Fixture(float fontScale) {
            host.onActivity(activity -> {
                screen = DesignUi.screen(activity);
                FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), DesignUi.dp(activity, 600));
                layout.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(layout);
                card = new FoodNutritionCard(fontContext(activity, fontScale));
                DesignUi.add(screen.content, card, 0);
            });
            idle();
        }
        void update(Preview preview) { host.onActivity(activity -> card.update(preview)); idle(); }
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

    private static JsonObject food(String calories) {
        JsonObject food = new JsonObject();
        food.addProperty("id", 1); food.addProperty("name", "합성 식사");
        food.addProperty("baseAmount", "100"); food.addProperty("baseUnit", "g");
        food.addProperty("calories", calories); food.addProperty("carbohydrate", "50");
        food.addProperty("protein", "20"); food.addProperty("fat", "10");
        return food;
    }

    private static JsonObject member() {
        JsonObject member = new JsonObject();
        member.addProperty("profileCompleted", true); member.addProperty("dailyCalorieGoal", "2000");
        return member;
    }

    private static Map<String, String> values(String amount) { Map<String, String> values = new HashMap<>(); values.put("amount", amount); return values; }
    private static Preview catalogPreview(String amount, JsonObject food, JsonObject member) {
        return FoodNutritionPreview.calculate(false, food, null, false, values(amount), member);
    }
    private static TextView amount(FoodNutritionCard card, String key) { return card.findViewWithTag(FoodNutritionCard.tag(key, "amount")); }
    private static TextView comparison(FoodNutritionCard card, String key) { return card.findViewWithTag(FoodNutritionCard.tag(key, "comparison")); }
    private static TextView source(FoodNutritionCard card) { return card.findViewWithTag(FoodNutritionCard.SOURCE_TAG); }
    private static NutrientBarView bar(FoodNutritionCard card, String key) { return card.findViewWithTag(FoodNutritionCard.tag(key, "bar")); }

    private static void assertBarPixels(NutrientBarView bar, int firstQuarter, int lastQuarter) {
        assertTrue(bar.getWidth() > 0); assertTrue(bar.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(bar.getWidth(), bar.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            bar.draw(new Canvas(bitmap));
            assertEquals(firstQuarter, bitmap.getPixel(Math.round(bar.getWidth() * .45f), bar.getHeight() / 2));
            assertEquals(lastQuarter, bitmap.getPixel(Math.round(bar.getWidth() * .55f), bar.getHeight() / 2));
            assertEquals(lastQuarter, bitmap.getPixel(bar.getWidth() - 2, bar.getHeight() / 2));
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
            assertTrue(layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
        }
    }
    private static List<TextView> textViews(View root) {
        List<TextView> views = new ArrayList<>();
        if (root instanceof TextView) views.add((TextView) root);
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) views.addAll(textViews(((ViewGroup) root).getChildAt(i)));
        return views;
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
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("foodNutritionScreenshots"))) return;
        idle(); SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("food-nutrition-synthetic");
        assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { bitmap.recycle(); }
    }
}
