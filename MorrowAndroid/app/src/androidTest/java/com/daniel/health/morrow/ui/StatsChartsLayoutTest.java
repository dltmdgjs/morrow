package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.data.StatisticsChartData;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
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

/** Synthetic chart facts only: no production Activity, account, gateway, HTTP, or database. */
@RunWith(AndroidJUnit4.class)
public final class StatsChartsLayoutTest {
    private static final LocalDate START = LocalDate.of(2024, 1, 28);
    private static final int INTAKE = DesignUi.BLUE;
    private static final int BURNED = 0xFF528F87;

    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void smoothWeightConnectsMeasuredPointsAcrossMissingDatesWithoutInventingMarkers() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.host.onActivity(activity -> {
                SmoothWeightChartView chart = new SmoothWeightChartView(fixture.context);
                double[] values = {Double.NaN, 70, Double.NaN, Double.NaN, Double.NaN, 70, Double.NaN};
                chart.setData(START, values);
                values[2] = 120; // Inputs belong to the caller and must not mutate the displayed facts.
                Bitmap bitmap = render(chart, fixture.context);
                try {
                    Rect bounds = coloredBounds(bitmap, INTAKE);
                    assertFalse("Two measured points must remain visible", bounds.isEmpty());
                    int middle = bounds.centerX();
                    int middleThickness = coloredHeight(bitmap, middle, INTAKE);
                    assertTrue("A missing date inside two real records must have a connecting line", middleThickness > 0);
                    int markerThickness = 0;
                    for (int x = bounds.left; x < bounds.left + DesignUi.dp(fixture.context, 9); x++)
                        markerThickness = Math.max(markerThickness, coloredHeight(bitmap, x, INTAKE));
                    assertTrue("Only real samples get the larger point marker", markerThickness > middleThickness + 1);
                    for (int x = bounds.left + DesignUi.dp(fixture.context, 8);
                            x < bounds.right - DesignUi.dp(fixture.context, 8); x++)
                        assertTrue("The connection must be continuous across every intervening date", coloredHeight(bitmap, x, INTAKE) > 0);
                    assertTrue("Leading missing days are not extrapolated", bounds.left > DesignUi.dp(fixture.context, 24));
                    assertTrue("Trailing missing days are not extrapolated", bounds.right < bitmap.getWidth() - DesignUi.dp(fixture.context, 8));
                    String description = chart.getContentDescription().toString();
                    assertTrue(description, description.contains("실제 기록 2개"));
                    assertTrue(description, description.contains("부드럽게 연결"));
                    assertFalse(description, description.contains("120"));
                    assertAccessible(chart, "kg");
                } finally { bitmap.recycle(); }
            });
        }
    }

    @Test public void weightEmptySingleAndCurvedSeriesRemainFiniteAndDated() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.host.onActivity(activity -> {
                SmoothWeightChartView chart = new SmoothWeightChartView(fixture.context);
                chart.setData(START, new double[]{Double.NaN, 0, Double.POSITIVE_INFINITY, -1, Double.NaN, Double.NaN, Double.NaN});
                Bitmap empty = render(chart, fixture.context);
                try { assertTrue("Unknown/invalid weights cannot become measurements", coloredBounds(empty, INTAKE).isEmpty()); }
                finally { empty.recycle(); }
                assertTrue(chart.getContentDescription().toString().contains("기록"));

                chart.setData(START, new double[]{Double.NaN, Double.NaN, 70.25, Double.NaN, Double.NaN, Double.NaN, Double.NaN});
                Bitmap single = render(chart, fixture.context);
                try {
                    Rect dot = coloredBounds(single, INTAKE);
                    assertFalse(dot.isEmpty());
                    assertTrue("A single observation must be a point, not a fabricated trend", dot.width() < DesignUi.dp(fixture.context, 14));
                    assertTrue(dot.height() < DesignUi.dp(fixture.context, 14));
                } finally { single.recycle(); }
                String description = chart.getContentDescription().toString();
                assertTrue(description, description.contains("실제 기록 1개"));
                assertTrue(description, description.contains("70.25"));

                chart.setData(START, new double[]{70, Double.NaN, 69, Double.NaN, 71, Double.NaN, 70});
                Bitmap curve = render(chart, fixture.context);
                try {
                    Rect bounds = coloredBounds(curve, INTAKE);
                    assertTrue("A changing weight series must retain vertical range", bounds.height() > DesignUi.dp(fixture.context, 50));
                    for (int x = bounds.left + DesignUi.dp(fixture.context, 5);
                            x < bounds.right - DesignUi.dp(fixture.context, 5); x++)
                        assertTrue("The smooth curve must not disappear at any missing date", coloredHeight(curve, x, INTAKE) > 0);
                } finally { curve.recycle(); }
                assertTrue(chart.getContentDescription().toString().contains("실제 기록 4개"));
            });
        }
    }

    @Test public void caloriePairsUseTheSameAxisAndStableDateSlotsWithDifferentColors() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.host.onActivity(activity -> {
                CalorieComparisonChartView chart = new CalorieComparisonChartView(fixture.context);
                double[] intake = {1000, 500, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
                double[] burned = {500, 1000, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
                chart.setData(START, intake, burned);
                intake[0] = 0; burned[1] = 0;
                Bitmap bitmap = render(chart, fixture.context);
                try {
                    List<Rect> meals = colorColumns(bitmap, INTAKE);
                    List<Rect> exercise = colorColumns(bitmap, BURNED);
                    assertEquals("One intake bar for each known date", 2, meals.size());
                    assertEquals("One exercise bar for each known date", 2, exercise.size());
                    Rect fullIntake = meals.get(0), halfIntake = meals.get(1);
                    Rect halfBurned = exercise.get(0), fullBurned = exercise.get(1);
                    assertEquals("Equal kcal values must have the same top", fullIntake.top, fullBurned.top, 1);
                    assertEquals("Both series share one baseline", fullIntake.bottom, halfBurned.bottom, 1);
                    assertEquals(fullIntake.bottom, fullBurned.bottom, 1);
                    assertEquals(fullIntake.bottom, halfIntake.bottom, 1);
                    assertEquals("Half the calories must be half the visual height", fullIntake.height() / 2.0, halfIntake.height(), 2);
                    assertEquals(halfIntake.height(), halfBurned.height(), 1);
                    assertTrue("Same-date intake is paired before exercise", fullIntake.right <= halfBurned.left);
                    assertTrue("The next date follows the previous date's pair", halfBurned.right < halfIntake.left);
                    assertEquals("The paired horizontal offset is date-independent",
                            halfBurned.centerX() - fullIntake.centerX(), fullBurned.centerX() - halfIntake.centerX(), 1);
                    assertEquals("Both series use identical date spacing", halfIntake.centerX() - fullIntake.centerX(),
                            fullBurned.centerX() - halfBurned.centerX(), 1);
                    assertFalse("Intake and exercise cannot share a color", INTAKE == BURNED);
                    assertAccessible(chart, "kcal");
                    final List<Integer> selected = new ArrayList<>();
                    chart.setOnDaySelected(selected::add);
                    long now = SystemClock.uptimeMillis();
                    MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                            halfIntake.centerX(), halfIntake.centerY(), 0);
                    MotionEvent up = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP,
                            halfIntake.centerX(), halfIntake.centerY(), 0);
                    try { assertTrue(chart.dispatchTouchEvent(down)); assertTrue(chart.dispatchTouchEvent(up)); }
                    finally { down.recycle(); up.recycle(); }
                    assertEquals("A tapped bar selects its actual date slot", 1, chart.selectedDay());
                    assertEquals(Arrays.asList(1), selected);
                } finally { bitmap.recycle(); }
            });
        }
    }

    @Test public void calorieUnknownZeroAndEmptyDataStayDistinctAndSelectionReportsMeasuredValues() {
        try (Fixture fixture = new Fixture(1f)) {
            fixture.host.onActivity(activity -> {
                CalorieComparisonChartView chart = new CalorieComparisonChartView(fixture.context);
                double[] intake = missing(7), burned = missing(7);
                intake[1] = 0; burned[1] = 0; intake[4] = 900;
                chart.setData(START, intake, burned);
                Bitmap bitmap = render(chart, fixture.context);
                try {
                    List<Rect> meals = colorColumns(bitmap, INTAKE);
                    List<Rect> exercise = colorColumns(bitmap, BURNED);
                    assertEquals("Known zero gets a baseline mark; unknown gets no bar", 2, meals.size());
                    assertEquals(1, exercise.size());
                    assertTrue(meals.get(0).height() <= DesignUi.dp(fixture.context, 4));
                    assertTrue(exercise.get(0).height() <= DesignUi.dp(fixture.context, 4));
                    assertTrue(meals.get(1).height() > DesignUi.dp(fixture.context, 30));
                } finally { bitmap.recycle(); }
                String description = chart.getContentDescription().toString();
                assertTrue(description, description.contains("미확인"));
                assertTrue(description, description.contains("0 kcal"));
                final List<Integer> selected = new ArrayList<>();
                chart.setOnDaySelected(selected::add);
                chart.selectDay(1);
                assertEquals(Arrays.asList(1), selected);
                chart.selectDay(4);
                assertEquals(Arrays.asList(1, 4), selected);
                assertTrue(chart.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT,
                        new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)));
                assertEquals(3, chart.selectedDay());
                assertTrue(chart.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
                assertEquals(2, chart.selectedDay());
                assertTrue(chart.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertEquals(3, chart.selectedDay());

                double[] partialZeros = missing(7); partialZeros[1] = 0;
                chart.setData(START, partialZeros, partialZeros);
                Bitmap partial = render(chart, fixture.context);
                chart.setData(START, missing(7), missing(7));
                Bitmap empty = render(chart, fixture.context);
                try {
                    assertTrue(coloredBounds(empty, INTAKE).isEmpty());
                    assertTrue(coloredBounds(empty, BURNED).isEmpty());
                    assertTrue("Partial zero data must keep the center unknown, not claim a complete zero series",
                            sameCenterPixels(partial, empty));
                    chart.setData(START, new double[7], new double[7]);
                    Bitmap complete = render(chart, fixture.context);
                    try { assertFalse("Complete known zeros must have a distinct zero label", sameCenterPixels(complete, empty)); }
                    finally { complete.recycle(); }
                } finally { partial.recycle(); empty.recycle(); }
                chart.setData(START, missing(7), missing(7));
                assertFalse("An unknown series cannot claim known zero kcal", chart.getContentDescription().toString().contains("0 kcal"));

                double[] oneCalorie = new double[7]; oneCalorie[0] = 1;
                chart.setData(START, oneCalorie, new double[7]);
                Bitmap low = render(chart, fixture.context);
                try {
                    Rect bar = colorColumns(low, INTAKE).get(0);
                    oneCalorie[0] = 2; chart.setData(START, oneCalorie, new double[7]);
                    Bitmap full = render(chart, fixture.context);
                    try {
                        assertEquals("A one-kcal maximum uses the same integer two-kcal axis as a two-kcal maximum",
                                colorColumns(full, INTAKE).get(0).height() / 2.0, bar.height(), 2);
                    } finally { full.recycle(); }
                } finally { low.recycle(); }
                oneCalorie[0] = 3;
                chart.setData(START, oneCalorie, new double[7]);
                try {
                    java.lang.reflect.Field ticks = CalorieComparisonChartView.class.getDeclaredField("axisLabels");
                    ticks.setAccessible(true);
                    assertEquals("Fractional midpoint ticks must not be rounded to another calorie value",
                            "1.5", ((String[]) ticks.get(chart))[1]);
                } catch (ReflectiveOperationException failure) { throw new AssertionError("Cannot inspect the prepared axis labels", failure); }
            });
        }
    }

    @Test public void sevenAndThirtyDaysUseProductionCardsWithReadableDatesAndAccessibleDetails() throws Exception {
        checkProductionLayout(1f);
    }

    @Test public void largeFontAt320DpKeepsTheProductionChartsAndDetailsReadable() throws Exception {
        checkProductionLayout(1.8f);
    }

    private void checkProductionLayout(float fontScale) throws Exception {
        for (int days : new int[]{7, 30}) {
            try (Fixture fixture = new Fixture(fontScale)) {
                StatisticsChartData data = sample(days);
                fixture.host.onActivity(activity -> {
                    fixture.charts = new StatisticsChartsView(fixture.context);
                    fixture.charts.update(data);
                    DesignUi.add(fixture.screen.content, fixture.charts, 0);
                });
                idle();
                fixture.host.onActivity(activity -> {
                    assertEquals(DesignUi.dp(activity, 320), fixture.screen.scroll.getWidth());
                    assertAllTextFits(fixture.charts);
                    SmoothWeightChartView weight = tagged(fixture.charts, SmoothWeightChartView.TAG);
                    CalorieComparisonChartView calorie = tagged(fixture.charts, CalorieComparisonChartView.TAG);
                    assertTrue(weight.getWidth() > 0);
                    assertTrue(calorie.getWidth() > 0);
                    assertEquals(fontScale, weight.getResources().getConfiguration().fontScale, .001f);
                    assertAccessible(weight, "kg");
                    assertAccessible(calorie, "kcal");
                    assertEquals(days, countDates(calorie.getContentDescription().toString(), START, days));
                    Bitmap pairs = snapshot(calorie);
                    try {
                        List<Rect> meals = colorColumns(pairs, INTAKE), exercise = colorColumns(pairs, BURNED);
                        assertEquals("Every requested date keeps its intake slot", days, meals.size());
                        assertEquals("Every requested date keeps its exercise slot", days, exercise.size());
                        for (int index = 0; index < days; index++) {
                            assertTrue("Same-date bars remain distinct even over 30 days", meals.get(index).right <= exercise.get(index).left);
                            assertEquals("All bars share a baseline", meals.get(0).bottom, meals.get(index).bottom, 1);
                            assertEquals(meals.get(0).bottom, exercise.get(index).bottom, 1);
                        }
                    } finally { pairs.recycle(); }
                    assertNotNull(tagged(fixture.charts, "stats-weight-card"));
                    assertNotNull(tagged(fixture.charts, "stats-calorie-card"));
                    assertNotNull(tagged(fixture.charts, "stats-calorie-legend"));
                    assertTrue(allText(fixture.charts).contains("운동"));
                    calorie.selectDay(2);
                    TextView detail = tagged(fixture.charts, "stats-calorie-day-detail");
                    assertTrue(detail.getText().toString(), detail.getText().toString().contains("1,400"));
                    assertTrue(detail.getText().toString(), detail.getText().toString().contains("240"));
                });
                idle();
                fixture.host.onActivity(activity -> assertAllTextFits(fixture.charts));
                scrollToChart(SmoothWeightChartView.TAG);
                captureIfRequested("statistics-weight-" + days + "days-320dp" + (fontScale > 1f ? "-large-font" : "") + "-synthetic.png");
                scrollToChart(CalorieComparisonChartView.TAG);
                captureIfRequested("statistics-calories-" + days + "days-320dp" + (fontScale > 1f ? "-large-font" : "") + "-synthetic.png");
                scrollToChart("stats-calorie-day-detail");
                fixture.host.onActivity(activity -> {
                    TextView detail = tagged(fixture.charts, "stats-calorie-day-detail");
                    Rect visible = new Rect();
                    assertTrue("Selected date values must be reachable by scrolling", detail.getGlobalVisibleRect(visible));
                    assertEquals("The full detail row remains visible", detail.getWidth(), visible.width());
                    assertEquals(detail.getHeight(), visible.height());
                });
                captureIfRequested("statistics-detail-" + days + "days-320dp" + (fontScale > 1f ? "-large-font" : "") + "-synthetic.png");
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Context context;
        DesignUi.Screen screen;
        StatisticsChartsView charts;
        Fixture(float scale) {
            host.onActivity(activity -> {
                context = fontContext(activity, scale);
                screen = DesignUi.screen(activity);
                int inset = DesignUi.dp(activity, 20);
                screen.content.setPadding(inset, DesignUi.dp(activity, 16), inset, DesignUi.dp(activity, 28));
                FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), DesignUi.dp(activity, 600));
                layout.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(layout);
            });
            idle();
        }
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

    private static StatisticsChartData sample(int days) {
        JsonObject response = new JsonObject();
        response.addProperty("startDate", START.toString());
        response.addProperty("endDate", START.plusDays(days - 1L).toString());
        JsonArray weights = new JsonArray(), intake = new JsonArray(), burned = new JsonArray();
        for (int index = 0; index < days; index++) {
            LocalDate date = START.plusDays(index);
            if (index == 0 || index == 2 || index == days - 1)
                weights.add(point(date, "weight", index == 0 ? 70.25 : index == 2 ? 69.7 : 69.1));
            intake.add(point(date, "value", 1200 + index * 100));
            burned.add(point(date, "value", 200 + index * 20));
        }
        response.add("weights", weights); response.add("dailyCaloriesIntake", intake); response.add("dailyCaloriesBurned", burned);
        return StatisticsChartData.parse(START, START.plusDays(days - 1L), response);
    }

    private static JsonObject point(LocalDate date, String key, double value) {
        JsonObject point = new JsonObject(); point.addProperty("date", date.toString()); point.addProperty(key, value); return point;
    }

    private static double[] missing(int count) { double[] values = new double[count]; Arrays.fill(values, Double.NaN); return values; }

    private static Bitmap render(View chart, Context context) {
        int width = DesignUi.dp(context, 280);
        chart.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        chart.layout(0, 0, width, chart.getMeasuredHeight());
        return snapshot(chart);
    }

    private static Bitmap snapshot(View chart) {
        Bitmap bitmap = Bitmap.createBitmap(chart.getWidth(), chart.getHeight(), Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE); chart.draw(new Canvas(bitmap)); return bitmap;
    }

    private static Rect coloredBounds(Bitmap bitmap, int color) {
        Rect bounds = new Rect(); boolean found = false;
        for (int x = 0; x < bitmap.getWidth(); x++) for (int y = 0; y < bitmap.getHeight(); y++) {
            if (!sameColor(bitmap.getPixel(x, y), color)) continue;
            if (!found) { bounds.set(x, y, x + 1, y + 1); found = true; }
            else bounds.union(x, y, x + 1, y + 1);
        }
        return bounds;
    }

    private static int coloredHeight(Bitmap bitmap, int x, int color) {
        int min = bitmap.getHeight(), max = -1;
        for (int y = 0; y < bitmap.getHeight(); y++) if (sameColor(bitmap.getPixel(x, y), color)) { min = Math.min(min, y); max = y; }
        return max < 0 ? 0 : max - min + 1;
    }

    private static List<Rect> colorColumns(Bitmap bitmap, int color) {
        List<Rect> columns = new ArrayList<>(); Rect current = null;
        for (int x = 0; x < bitmap.getWidth(); x++) {
            int min = bitmap.getHeight(), max = -1;
            for (int y = 0; y < bitmap.getHeight(); y++) if (sameColor(bitmap.getPixel(x, y), color)) { min = Math.min(min, y); max = y; }
            if (max < 0) { current = null; continue; }
            if (current == null) { current = new Rect(x, min, x + 1, max + 1); columns.add(current); }
            else current.union(x, min, x + 1, max + 1);
        }
        return columns;
    }

    private static boolean sameColor(int actual, int expected) {
        return Color.alpha(actual) > 200 && Math.abs(Color.red(actual) - Color.red(expected)) <= 12
                && Math.abs(Color.green(actual) - Color.green(expected)) <= 12
                && Math.abs(Color.blue(actual) - Color.blue(expected)) <= 12;
    }

    private static boolean sameCenterPixels(Bitmap first, Bitmap second) {
        assertEquals(first.getWidth(), second.getWidth()); assertEquals(first.getHeight(), second.getHeight());
        for (int x = first.getWidth() / 3; x < first.getWidth() * 2 / 3; x++)
            for (int y = first.getHeight() / 3; y < first.getHeight() * 2 / 3; y++)
                if (first.getPixel(x, y) != second.getPixel(x, y)) return false;
        return true;
    }

    private static void assertAccessible(View chart, String unit) {
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_YES, chart.getImportantForAccessibility());
        assertNotNull(chart.getContentDescription());
        assertTrue(chart.getContentDescription().toString().contains(unit));
        // Detached Canvas fixtures have no window accessibility tree. Production cards below
        // are attached, so their platform accessibility nodes are checked as well.
        if (!chart.isAttachedToWindow()) return;
        AccessibilityNodeInfo info = chart.createAccessibilityNodeInfo();
        try { assertNotNull(info.getContentDescription()); assertTrue(info.getContentDescription().toString().contains(unit)); }
        finally { info.recycle(); }
    }

    private static int countDates(String description, LocalDate start, int days) {
        int count = 0;
        for (int index = 0; index < days; index++) {
            LocalDate date = start.plusDays(index);
            if (description.contains(date.toString()) || description.contains(date.getMonthValue() + "월 " + date.getDayOfMonth() + "일")
                    || description.contains(date.getMonthValue() + "." + date.getDayOfMonth())
                    || description.contains(" " + date.getMonthValue() + "/" + date.getDayOfMonth() + " ")) count++;
        }
        return count;
    }

    @SuppressWarnings("unchecked") private static <T extends View> T tagged(View root, String tag) {
        View view = root.findViewWithTag(tag); assertNotNull("Missing production view: " + tag, view); return (T) view;
    }

    private static String allText(View root) {
        StringBuilder text = new StringBuilder();
        if (root instanceof TextView) text.append(((TextView) root).getText());
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++)
            text.append(' ').append(allText(((ViewGroup) root).getChildAt(index)));
        return text.toString();
    }

    private static void assertAllTextFits(View root) {
        if (root instanceof TextView && root.getVisibility() == View.VISIBLE) {
            TextView text = (TextView) root;
            if (text.getText().length() > 0) {
                Layout layout = text.getLayout(); assertNotNull("Text must be laid out: " + text.getText(), layout);
                int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                assertTrue(layout.getLineEnd(layout.getLineCount() - 1) >= text.getText().length());
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals("Text must not be truncated", 0, layout.getEllipsisCount(line));
                    assertTrue("Text exceeds width: " + text.getText(), layout.getLineMax(line) <= width + 1);
                }
                assertTrue("Text exceeds height: " + text.getText(), layout.getHeight()
                        <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
            }
        }
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++)
            assertAllTextFits(((ViewGroup) root).getChildAt(index));
    }

    private static void scrollToChart(String tag) {
        onView(withTagValue(is((Object) tag))).perform(scrollTo()).check(matches(isDisplayed())); idle();
    }

    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("statisticsChartsScreenshots"))) return;
        idle(); SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("statistics-charts-synthetic");
        assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name)))
            { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { bitmap.recycle(); }
    }
}
