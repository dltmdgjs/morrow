package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
import static org.junit.Assert.*;

/** Real inline views, fake catalog only. Never launches LiveActivity or uses account/HTTP storage. */
@RunWith(AndroidJUnit4.class)
public final class CatalogSearchResultsLayoutTest {
    private static final String PREFIX = "layout-catalog";
    private static final String NAME = "합성 음식 · 바삭한 통곡물 번과 구운 채소, 치즈를 곁들인 긴 이름의 버거"
            + " · 같은 이름이지만 기준량과 탄수화물, 단백질, 지방 수치로 구분하는 테스트용 음식";
    private static final String EXERCISE_NAME = "합성 운동 · 실내에서 편안한 속도로 걷고 팔과 다리를 함께 움직이는 긴 이름의 운동"
            + " · 같은 이름이지만 운동 강도와 MET 값으로 구분하는 화면 검증용 운동";

    @Before public void requireIsolatedPackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void twentyLongFoodResultsWrapInsideABoundedCardAt320Dp() throws Exception {
        checkLayout(1f, "catalog-search-320dp-synthetic.png");
    }

    @Test public void twentyLongFoodResultsWrapAndRemainSelectableWithLargeFontAt320Dp() throws Exception {
        checkLayout(1.8f, "catalog-search-320dp-large-font-synthetic.png");
    }

    @Test public void oneHundredResultsDoNotGrowTheCardBeyondTwentyResults() throws Exception {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; int[] heights = new int[2];
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show("첫 검색", true); });
            idle(); host.onActivity(activity -> { heights[0] = fixture[0].results.getHeight(); assertBounded(fixture[0]); });
            host.onActivity(activity -> fixture[0].show("100개", true));
            idle(); host.onActivity(activity -> {
                Fixture f = fixture[0]; heights[1] = f.results.getHeight(); assertBounded(f);
                assertEquals("Result count must not change the page's search-card height", heights[0], heights[1]);
                assertEquals(100, resultCount(f));
                assertTrue(f.viewport().canScrollVertically(1));
            });
            captureIfRequested("catalog-search-100-bounded-synthetic.png");
        } finally { close(host, fixture[0]); }
    }

    @Test public void aSingleResultWrapsWithoutAllocatingAnEmptyMaximumHeight() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; int[] fullHeight = {0};
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show("첫 검색", true); });
            idle(); host.onActivity(activity -> fullHeight[0] = fixture[0].viewport().getHeight());
            host.onActivity(activity -> fixture[0].show("1개", true)); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; assertBounded(f);
                assertTrue("A small result list must wrap, not leave an empty 320dp panel", f.viewport().getHeight() < fullHeight[0]);
                assertFalse(f.viewport().canScrollVertically(1));
                assertEquals(1, resultCount(f));
            });
        } finally { close(host, fixture[0]); }
    }

    @Test public void aShortNonScrollingCardDoesNotTrapOrdinaryParentPageDrags() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] card = {null};
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show("1개", true); });
            idle(); host.onActivity(activity -> { assertFalse(fixture[0].viewport().canScrollVertically(1)); card[0] = bounds(fixture[0].viewport()); });
            drag(card[0], true);
            host.onActivity(activity -> {
                assertTrue("A short list must allow the page to scroll normally", fixture[0].screen.scroll.getScrollY() > 0);
                assertTrue("Dragging does not select an item", fixture[0].selected.isEmpty());
            });
        } finally { close(host, fixture[0]); }
    }

    @Test public void innerDragAtMiddleAndBothBoundariesNeverScrollsTheParentPage() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] viewportBounds = {null};
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show("100개", true); });
            idle(); host.onActivity(activity -> {
                Fixture f = fixture[0]; assertTrue("Parent is deliberately scrollable to detect gesture leakage", f.screen.scroll.canScrollVertically(1));
                viewportBounds[0] = bounds(f.viewport()); assertEquals(0, f.screen.scroll.getScrollY());
            });
            drag(viewportBounds[0], true); idle();
            host.onActivity(activity -> {
                assertTrue("A real drag must scroll the result viewport", fixture[0].viewport().getScrollY() > 0);
                assertEquals("Dragging results must not move the page", 0, fixture[0].screen.scroll.getScrollY());
                fixture[0].viewport().fullScroll(View.FOCUS_DOWN);
            });
            idleFor(350); drag(viewportBounds[0], true); idle();
            host.onActivity(activity -> {
                assertFalse(fixture[0].viewport().canScrollVertically(1));
                assertEquals("Dragging beyond the last result must stay within the card", 0, fixture[0].screen.scroll.getScrollY());
                fixture[0].viewport().scrollTo(0, 0);
            });
            idle(); drag(viewportBounds[0], false); idle();
            host.onActivity(activity -> {
                assertEquals(0, fixture[0].viewport().getScrollY());
                assertEquals("Dragging beyond the first result must stay within the card", 0, fixture[0].screen.scroll.getScrollY());
                assertTrue("A swipe must not implicitly select an item", fixture[0].selected.isEmpty());
            });
        } finally { close(host, fixture[0]); }
    }

    @Test public void twentyLongExerciseResultsWrapInsideABoundedCardAt320Dp() throws Exception {
        checkExerciseLayout(1f, "catalog-exercise-search-320dp-synthetic.png");
    }

    @Test public void twentyLongExerciseResultsWrapAndRemainSelectableWithLargeFontAt320Dp() throws Exception {
        checkExerciseLayout(1.8f, "catalog-exercise-search-320dp-large-font-synthetic.png");
    }

    @Test public void oneHundredExerciseResultsDoNotGrowTheCardBeyondTwentyResults() throws Exception {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; int[] heights = new int[2];
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f, false); fixture[0].show("첫 검색", true); });
            idle(); host.onActivity(activity -> { heights[0] = fixture[0].results.getHeight(); assertBounded(fixture[0]); });
            host.onActivity(activity -> fixture[0].show("100개", true));
            idle(); host.onActivity(activity -> {
                Fixture f = fixture[0]; heights[1] = f.results.getHeight(); assertBounded(f);
                assertEquals("Exercise result count must not increase the page's search-card height", heights[0], heights[1]);
                assertEquals(100, resultCount(f));
                assertTrue(f.viewport().canScrollVertically(1));
                assertEquals("Showing more results must not move the parent page", 0, f.screen.scroll.getScrollY());
            });
            captureIfRequested("catalog-exercise-search-100-bounded-synthetic.png");
        } finally { close(host, fixture[0]); }
    }

    @Test public void aSingleExerciseResultWrapsWithoutAllocatingAnEmptyMaximumHeight() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; int[] fullHeight = {0};
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f, false); fixture[0].show("첫 검색", true); });
            idle(); host.onActivity(activity -> fullHeight[0] = fixture[0].viewport().getHeight());
            host.onActivity(activity -> fixture[0].show("1개", true)); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; assertBounded(f);
                assertTrue("A short exercise result list must wrap without unused panel space", f.viewport().getHeight() < fullHeight[0]);
                assertFalse(f.viewport().canScrollVertically(1));
                assertEquals(1, resultCount(f));
            });
        } finally { close(host, fixture[0]); }
    }

    @Test public void exerciseInnerDragAtMiddleAndBothBoundariesNeverScrollsTheParentPage() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] viewportBounds = {null};
        try {
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f, false); fixture[0].show("100개", true); });
            idle(); host.onActivity(activity -> {
                Fixture f = fixture[0]; assertTrue("The parent remains scrollable outside the result card", f.screen.scroll.canScrollVertically(1));
                viewportBounds[0] = bounds(f.viewport()); assertEquals(0, f.screen.scroll.getScrollY());
            });
            drag(viewportBounds[0], true); idle();
            host.onActivity(activity -> {
                assertTrue("A real exercise-result drag must scroll the inner list", fixture[0].viewport().getScrollY() > 0);
                assertEquals("Exercise-card dragging must not move the page", 0, fixture[0].screen.scroll.getScrollY());
                fixture[0].viewport().fullScroll(View.FOCUS_DOWN);
            });
            idleFor(350); drag(viewportBounds[0], true); idle();
            host.onActivity(activity -> {
                assertFalse(fixture[0].viewport().canScrollVertically(1));
                assertEquals("Dragging past the last exercise must stay inside the card", 0, fixture[0].screen.scroll.getScrollY());
                fixture[0].viewport().scrollTo(0, 0);
            });
            idle(); drag(viewportBounds[0], false); idle();
            host.onActivity(activity -> {
                assertEquals(0, fixture[0].viewport().getScrollY());
                assertEquals("Dragging past the first exercise must stay inside the card", 0, fixture[0].screen.scroll.getScrollY());
                assertTrue("Exercise-result dragging must not select an item", fixture[0].selected.isEmpty());
            });
        } finally { close(host, fixture[0]); }
    }

    @Test public void repeatedSameResultsInsideAWrappingParentKeepHeightAndInnerPositionStable() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; int[] retained = new int[2];
        try {
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, 1f); Fixture f = fixture[0];
                f.screen.content.removeView(f.results);
                ScrollView wrapper = new ScrollView(activity); LinearLayout content = DesignUi.column(activity);
                content.addView(f.results); wrapper.addView(content, new ScrollView.LayoutParams(-1, -2));
                f.screen.content.addView(wrapper, 1, new LinearLayout.LayoutParams(-1, -2));
                f.show("첫 검색", true);
            }); idle();
            host.onActivity(activity -> { retained[0] = fixture[0].viewport().getHeight(); fixture[0].viewport().scrollTo(0, 500); }); idle();
            host.onActivity(activity -> { retained[1] = fixture[0].viewport().getScrollY(); assertTrue(retained[1] > 0); });
            for (int repeat = 0; repeat < 5; repeat++) {
                host.onActivity(activity -> fixture[0].results.update(fixture[0].controller.snapshot(), true)); idle();
                host.onActivity(activity -> {
                    assertEquals("A wrap-content parent must not cause repeated result cards to shrink", retained[0], fixture[0].viewport().getHeight());
                    assertEquals("Rebinding the same list retains its browsing position", retained[1], fixture[0].viewport().getScrollY());
                });
            }
        } finally { close(host, fixture[0]); }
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
                assertBounded(f);
                assertTrue("The twenty rows scroll inside the bounded result card", f.viewport().canScrollVertically(1));
                assertEquals("Showing results must not automatically move the page", 0, f.screen.scroll.getScrollY());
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
            Rect[] selectedBounds = {null};
            host.onActivity(activity -> selectedBounds[0] = bounds(fixture[0].results.findViewWithTag(PREFIX + "-result-0")));
            tap(selectedBounds[0]); idle();
            host.onActivity(activity -> { assertEquals(Collections.singletonList(1L), fixture[0].selected); fixture[0].viewport().fullScroll(View.FOCUS_DOWN); });
            idleFor(350);
            host.onActivity(activity -> {
                assertTrue(fixture[0].viewport().getScrollY() > 0);
                assertEquals(0, fixture[0].screen.scroll.getScrollY());
                selectedBounds[0] = bounds(fixture[0].results.findViewWithTag(PREFIX + "-result-19"));
            });
            captureIfRequested(screenshotName.replace(".png", "-last-result.png"));
            tap(selectedBounds[0]); idle();
            host.onActivity(activity -> assertEquals(java.util.Arrays.asList(1L, 20L), fixture[0].selected));
        } finally {
            if (fixture[0] != null) host.onActivity(activity -> fixture[0].controller.close());
            host.close();
        }
    }

    private static void checkExerciseLayout(float fontScale, String screenshotName) throws Exception {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] selectedBounds = {null};
        try {
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, fontScale, false);
                fixture[0].show("첫 검색", true);
            }); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0];
                assertEquals(DesignUi.dp(activity, 320), f.screen.scroll.getWidth()); assertBounded(f);
                assertEquals(20, resultCount(f));
                assertTrue("Twenty exercise rows must scroll inside the bounded card", f.viewport().canScrollVertically(1));
                assertEquals("Rendering exercise results must not move the parent page", 0, f.screen.scroll.getScrollY());
                assertTrue("Rendering exercise results cannot select or record an exercise", f.selected.isEmpty());
                assertEquals(1, f.searched.size());
                for (TextView text : textViews(f.results)) assertTextFits(text);
                for (int i = 0; i < 20; i++) {
                    LinearLayout cell = f.results.findViewWithTag(PREFIX + "-result-" + i); assertNotNull(cell);
                    assertTrue("Exercise rows retain at least a 58dp touch target", cell.getHeight() >= DesignUi.dp(cell.getContext(), 58));
                    assertTrue(cell.isEnabled()); assertTrue(cell.isClickable()); assertTrue(cell.isFocusable());
                    assertEquals(EXERCISE_NAME + "\nMET 4.75 · 선택", cell.getContentDescription());
                    LinearLayout copy = (LinearLayout) cell.getChildAt(0);
                    TextView name = (TextView) copy.getChildAt(0), details = (TextView) copy.getChildAt(1);
                    assertEquals(EXERCISE_NAME, name.getText().toString());
                    assertEquals("MET 4.75", details.getText().toString());
                    assertTrue("Long exercise names wrap instead of truncating", name.getLineCount() > 1);
                    assertTextFits(name); assertTextFits(details);
                    assertTrue("Exercise text and selection arrow must not overlap", copy.getRight() <= cell.getChildAt(1).getLeft());
                    assertEquals(fontScale, name.getResources().getConfiguration().fontScale, .001f);
                }
                selectedBounds[0] = bounds(f.results.findViewWithTag(PREFIX + "-result-0"));
            });
            captureIfRequested(screenshotName); tap(selectedBounds[0]); idle();
            host.onActivity(activity -> {
                assertEquals(Collections.singletonList(1L), fixture[0].selected);
                fixture[0].viewport().fullScroll(View.FOCUS_DOWN);
            }); idleFor(350);
            host.onActivity(activity -> {
                assertTrue(fixture[0].viewport().getScrollY() > 0);
                assertEquals("Browsing the last exercise cannot move the outer page", 0, fixture[0].screen.scroll.getScrollY());
                selectedBounds[0] = bounds(fixture[0].results.findViewWithTag(PREFIX + "-result-19"));
            });
            captureIfRequested(screenshotName.replace(".png", "-last-result.png")); tap(selectedBounds[0]); idle();
            host.onActivity(activity -> assertEquals(java.util.Arrays.asList(1L, 20L), fixture[0].selected));
        } finally { close(host, fixture[0]); }
    }

    private static final class Fixture {
        final DesignUi.Screen screen;
        final CatalogSearchResults results;
        final CatalogSearch controller;
        final List<Long> selected = new ArrayList<>();
        final List<String> searched = new ArrayList<>();

        Fixture(MainActivity activity, float fontScale) { this(activity, fontScale, true); }

        Fixture(MainActivity activity, float fontScale, boolean foodResults) {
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
                        int count = query.equals("100개") ? 100 : query.equals("1개") ? 1 : 20;
                        for (int i = 0; i < count; i++) synthetic.add(foodResults ? food(i, offset) : exercise(i, offset));
                        callback.onSuccess(synthetic); return () -> { };
                    }, () -> true, ignored -> { });
            results = new CatalogSearchResults(context, PREFIX, foodResults,
                    food -> selected.add(food.get("id").getAsLong()), controller::retry);
            DesignUi.add(screen.content, DesignUi.text(context, foodResults ? "합성 음식 검색 · 화면 검증" : "합성 운동 검색 · 화면 검증", 20, DesignUi.INK, true), 0);
            DesignUi.add(screen.content, results, 16);
            View below = new View(activity); below.setMinimumHeight(DesignUi.dp(activity, 800));
            DesignUi.add(screen.content, below, 16);
        }

        void show(String query, boolean enabled) { controller.update(query); results.update(controller.snapshot(), enabled); }
        ScrollView viewport() { return results.findViewWithTag(PREFIX + "-viewport"); }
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

    private static JsonObject exercise(int index, int idOffset) {
        JsonObject exercise = new JsonObject();
        exercise.addProperty("id", idOffset + index + 1);
        exercise.addProperty("name", EXERCISE_NAME);
        exercise.addProperty("met", "4.75");
        return exercise;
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

    private static void assertBounded(Fixture f) {
        ScrollView viewport = f.viewport(); assertNotNull("Search results need their own scroll viewport", viewport);
        assertTrue("The result viewport cannot exceed 320dp", viewport.getHeight() <= DesignUi.dp(viewport.getContext(), 320));
        assertTrue("The result viewport must remain tall enough to operate", viewport.getHeight() > 0);
        assertNotNull(f.results.findViewWithTag(PREFIX + "-items"));
    }

    private static int resultCount(Fixture f) {
        ViewGroup items = f.results.findViewWithTag(PREFIX + "-items"); int count = 0;
        for (int i = 0; i < items.getChildCount(); i++) {
            Object tag = items.getChildAt(i).getTag();
            if (tag instanceof String && ((String) tag).startsWith(PREFIX + "-result-")) count++;
        }
        return count;
    }

    private static Rect bounds(View view) {
        Rect visible = new Rect(); assertNotNull(view);
        assertTrue("The requested touch target must have a visible portion", view.getGlobalVisibleRect(visible));
        assertTrue(visible.width() > 0 && visible.height() > 0); return visible;
    }

    private static void close(ActivityScenario<MainActivity> host, Fixture fixture) {
        if (fixture != null) host.onActivity(activity -> fixture.controller.close());
        host.close();
    }

    private static void tap(Rect target) {
        long start = SystemClock.uptimeMillis();
        inject(start, start, MotionEvent.ACTION_DOWN, target.exactCenterX(), target.exactCenterY());
        SystemClock.sleep(80);
        inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, target.exactCenterX(), target.exactCenterY());
    }

    private static void drag(Rect viewport, boolean up) {
        float x = viewport.exactCenterX(), top = viewport.top + viewport.height() * .18f, bottom = viewport.top + viewport.height() * .82f;
        float startY = up ? bottom : top, endY = up ? top : bottom;
        long start = SystemClock.uptimeMillis();
        inject(start, start, MotionEvent.ACTION_DOWN, x, startY);
        for (int step = 1; step <= 12; step++) {
            SystemClock.sleep(35);
            inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, startY + (endY - startY) * step / 12f);
        }
        SystemClock.sleep(70); inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, endY); idleFor(300);
    }

    private static void inject(long down, long when, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, when, action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); }
        finally { event.recycle(); }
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
    private static void idleFor(long millis) { SystemClock.sleep(millis); idle(); }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("catalogLayoutScreenshots"))) return;
        idle(); SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("bounded-food-layout");
        assertNotNull("Synthetic screenshots need the isolated test package's external files directory", directory);
        try (FileOutputStream out = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        } finally { bitmap.recycle(); }
    }
}
