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
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.remote.CatalogSearch;
import com.daniel.health.morrow.ui.CatalogSearchResults;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real inline views, fake catalog only. Never launches LiveActivity or uses account/HTTP storage. */
@RunWith(AndroidJUnit4.class)
public final class CatalogSearchResultsLayoutTest {
    private static final String PREFIX = "layout-catalog";
    private static final String NAME = "합성 음식 · 바삭한 통곡물 번과 구운 채소, 치즈를 곁들인 긴 이름의 버거"
            + " · 같은 이름이지만 기준량과 탄수화물, 단백질, 지방 수치로 구분하는 테스트용 음식";

    @Before public void requireIsolatedPackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void twentyLongInlineResultsWrapAndScrollAt320Dp() throws Exception {
        checkLayout(1f, "catalog-search-320dp-synthetic.png");
    }

    @Test public void twentyLongInlineResultsWrapAndScrollWithLargeFontAt320Dp() throws Exception {
        checkLayout(1.8f, "catalog-search-320dp-large-font-synthetic.png");
    }

    @Test public void onlyExplicitCurrentEnabledRowCanSelectAndOldRowsCannotSelectAfterUpdate() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null};
        try {
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, 1f);
                Fixture f = fixture[0];
                f.show("첫 검색", true);
                View oldRow = f.results.findViewWithTag(PREFIX + "-result-0");
                assertNotNull(oldRow);
                assertTrue("Rendering cannot implicitly select a food", f.selected.isEmpty());
                f.show("새 검색", true);
                oldRow.performClick();
                assertTrue("A detached old row must not select a stale food", f.selected.isEmpty());
                View current = f.results.findViewWithTag(PREFIX + "-result-0");
                assertNotNull(current); current.performClick();
                assertEquals(Collections.singletonList(101L), f.selected);
                f.results.update(f.controller.snapshot(), false);
                current.performClick();
                View disabled = f.results.findViewWithTag(PREFIX + "-result-0");
                assertFalse(disabled.isEnabled());
                disabled.performClick();
                assertEquals("Disabled results cannot bypass the explicit selection guard",
                        Collections.singletonList(101L), f.selected);
                f.show(" ", true);
                assertNull(f.results.findViewWithTag(PREFIX + "-result-0"));
                disabled.performClick();
                assertEquals(Collections.singletonList(101L), f.selected);
            });
        } finally {
            if (fixture[0] != null) host.onActivity(activity -> fixture[0].controller.close());
            host.close();
        }
    }

    private static void checkLayout(float fontScale, String screenshotName) throws Exception {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null};
        try {
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, fontScale);
                fixture[0].show("첫 검색", true);
            });
            idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0];
                assertEquals(DesignUi.dp(activity, 320), f.screen.scroll.getWidth());
                assertTrue("Twenty inline rows must scroll in the real parent", f.screen.scroll.canScrollVertically(1));
                assertTrue("Displaying results must not select anything", f.selected.isEmpty());
                assertEquals(1, f.searched.size());
                for (TextView text : textViews(f.results)) assertTextFits(text);
                for (int i = 0; i < 20; i++) {
                    LinearLayout cell = f.results.findViewWithTag(PREFIX + "-result-" + i);
                    assertNotNull(cell);
                    assertTrue("Every row retains a 58dp minimum touch target",
                            cell.getHeight() >= DesignUi.dp(cell.getContext(), 58));
                    assertTrue(cell.isEnabled()); assertTrue(cell.isClickable()); assertTrue(cell.isFocusable());
                    assertEquals(FoodCatalogSelection.label(food(i, 0)) + " · 선택", cell.getContentDescription());
                    LinearLayout copy = (LinearLayout) cell.getChildAt(0);
                    TextView name = (TextView) copy.getChildAt(0), details = (TextView) copy.getChildAt(1);
                    assertEquals(NAME, name.getText().toString());
                    assertTrue(details.getText().toString().contains("기준 " + (100 + i) + " g · 230.5 kcal"));
                    assertTrue(details.getText().toString().contains("\n탄수화물 24.25 g · 단백질 " + (10 + i) + " g · 지방 8.75 g"));
                    assertTrue("The food name must wrap fully", name.getLineCount() > 1);
                    assertTrue("Nutrition must wrap instead of truncating", details.getLineCount() > 1);
                    assertTextFits(name); assertTextFits(details);
                    assertTrue("Text and the arrow must never overlap", copy.getRight() <= cell.getChildAt(1).getLeft());
                    assertEquals(fontScale, name.getResources().getConfiguration().fontScale, .001f);
                }
            });
            captureIfRequested(screenshotName);
            for (int i = 0; i < 20; i++) {
                final int index = i;
                onView(withTagValue(is((Object) (PREFIX + "-result-" + i))))
                        .perform(scrollTo()).check(matches(isDisplayed()));
                host.onActivity(activity -> assertFullyVisible(fixture[0].results.findViewWithTag(PREFIX + "-result-" + index)));
            }
            host.onActivity(activity -> {
                assertTrue(fixture[0].screen.scroll.getScrollY() > 0);
                assertTrue(fixture[0].selected.isEmpty());
            });
            captureIfRequested(screenshotName.replace(".png", "-last-result.png"));
            onView(withTagValue(is((Object) (PREFIX + "-result-19")))).perform(click());
            host.onActivity(activity -> assertEquals(Collections.singletonList(20L), fixture[0].selected));
        } finally {
            if (fixture[0] != null) host.onActivity(activity -> fixture[0].controller.close());
            host.close();
        }
    }

    private static final class Fixture {
        final DesignUi.Screen screen;
        final CatalogSearchResults results;
        final CatalogSearch controller;
        final List<Long> selected = new ArrayList<>();
        final List<String> searched = new ArrayList<>();

        Fixture(MainActivity activity, float fontScale) {
            screen = DesignUi.screen(activity);
            screen.scroll.setLayoutParams(new FrameLayout.LayoutParams(DesignUi.dp(activity, 320),
                    ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL));
            screen.content.setPadding(DesignUi.dp(activity, 16), DesignUi.dp(activity, 16),
                    DesignUi.dp(activity, 16), DesignUi.dp(activity, 32));
            Context context = fontContext(activity, fontScale);
            controller = new CatalogSearch((action, delay) -> { action.run(); return () -> { }; },
                    (query, callback) -> {
                        searched.add(query); JsonArray synthetic = new JsonArray();
                        int offset = query.equals("새 검색") ? 100 : 0;
                        for (int i = 0; i < 20; i++) synthetic.add(food(i, offset));
                        callback.onSuccess(synthetic); return () -> { };
                    }, () -> true, ignored -> { });
            results = new CatalogSearchResults(context, PREFIX, true,
                    food -> selected.add(food.get("id").getAsLong()), controller::retry);
            DesignUi.add(screen.content, DesignUi.text(context, "합성 음식 검색 · 화면 검증", 20, DesignUi.INK, true), 0);
            DesignUi.add(screen.content, results, 16);
        }

        void show(String query, boolean enabled) { controller.update(query); results.update(controller.snapshot(), enabled); }
    }

    private static Context fontContext(MainActivity activity, float fontScale) {
        if (fontScale == 1f) return activity;
        Configuration configuration = new Configuration(activity.getResources().getConfiguration());
        configuration.fontScale = fontScale;
        ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme());
        context.applyOverrideConfiguration(configuration);
        return context;
    }

    private static JsonObject food(int index, int idOffset) {
        JsonObject food = new JsonObject();
        food.addProperty("id", idOffset + index + 1); food.addProperty("name", NAME);
        food.addProperty("baseAmount", 100 + index); food.addProperty("baseUnit", "g");
        food.addProperty("servingWeight", 150 + index); food.addProperty("nutritionComplete", true);
        food.addProperty("calories", "230.50"); food.addProperty("carbohydrate", "24.25");
        food.addProperty("protein", 10 + index); food.addProperty("fat", "8.75");
        return food;
    }

    private static void assertTextFits(TextView text) {
        if (text.getText().length() == 0) return;
        Layout layout = text.getLayout(); assertNotNull("Text must be laid out", layout);
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        assertTrue("The final line must contain the end of the text",
                layout.getLineEnd(layout.getLineCount() - 1) >= text.getText().length());
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals("No ellipsis is allowed", 0, layout.getEllipsisCount(line));
            assertTrue("Text must fit its allocated width", layout.getLineMax(line) <= width + 1);
        }
        assertTrue("All text lines must fit the allocated height", layout.getHeight()
                <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }

    private static void assertFullyVisible(View view) {
        Rect visible = new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
        assertEquals("The complete row width must be visible", view.getWidth(), visible.width());
        assertEquals("The complete row height must be visible", view.getHeight(), visible.height());
    }

    private static List<TextView> textViews(View root) {
        List<TextView> found = new ArrayList<>();
        if (root instanceof TextView) found.add((TextView) root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) found.addAll(textViews(group.getChildAt(i)));
        }
        return found;
    }

    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("catalogLayoutScreenshots"))) return;
        idle(); SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getFilesDir();
        try (FileOutputStream out = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { bitmap.recycle(); }
    }
}
