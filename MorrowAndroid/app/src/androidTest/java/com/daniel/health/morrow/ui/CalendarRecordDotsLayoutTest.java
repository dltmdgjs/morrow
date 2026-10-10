package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Synthetic calendar facts only: no production Activity, account, gateway, HTTP, or database. */
@RunWith(AndroidJUnit4.class)
public final class CalendarRecordDotsLayoutTest {
    private static final LocalDate SELECTED = LocalDate.of(2024, 1, 8);
    private static final YearMonth JANUARY = YearMonth.from(SELECTED);
    private static final String TITLE = "record-calendar-month-title";
    private static final String PREVIOUS = "record-calendar-month-previous";
    private static final String NEXT = "record-calendar-month-next";
    private static final String CONFIRM = "record-calendar-confirm";

    @Before public void requireDisposableLocalTarget() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void allCombinationsUseStableSlotsAndOneAccessibleDateControl() {
        try (Fixture fixture = new Fixture(SELECTED, 1f)) {
            assertRequest(fixture.loader.calls.get(0), JANUARY);
            fixture.host.onActivity(activity -> {
                assertEquals(CalendarRecordState.Status.LOADING, fixture.state.status);
                assertTrue(day(fixture, 1).getContentDescription().toString().contains("기록 확인 중"));
                assertFalse(day(fixture, 1).getContentDescription().toString().contains("기록 없음"));
                assertDotSlots(dots(fixture, 8), false, false, false, false);
            });
            fixture.reply(0, combinations());
            fixture.host.onActivity(activity -> {
                assertEquals(CalendarRecordState.Status.READY, fixture.state.status);
                assertEquals(View.GONE, ((View) tagged(fixture, "record-calendar-status").getParent()).getVisibility());
                boolean[][] expected = {{false, false, false}, {true, false, false}, {false, true, false},
                        {false, false, true}, {true, true, false}, {true, false, true},
                        {false, true, true}, {true, true, true}};
                for (int number = 1; number <= expected.length; number++) {
                    RecordCalendarDayView cell = day(fixture, number);
                    boolean[] flags = expected[number - 1];
                    assertDotSlots(dots(fixture, number), flags[0], flags[1], flags[2], number == 8);
                    assertPresenceDescription(cell, flags[0], flags[1], flags[2]);
                    AccessibilityNodeInfo info = cell.createAccessibilityNodeInfo();
                    try {
                        assertEquals("android.widget.Button", info.getClassName().toString());
                        assertEquals(number == 8, info.isSelected());
                        assertTrue(info.isEnabled());
                        assertTrue(info.isClickable());
                    } finally { info.recycle(); }
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, dots(fixture, number).getImportantForAccessibility());
                    assertFalse(dots(fixture, number).isClickable());
                    assertFalse(dots(fixture, number).isFocusable());
                    TextView numberText = tagged(fixture, "record-calendar-date-text-" + JANUARY.atDay(number));
                    assertEquals(String.valueOf(number), numberText.getText().toString());
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, numberText.getImportantForAccessibility());
                }
                LinearLayout legend = tagged(fixture, "record-calendar-legend");
                assertEquals(3, legend.getChildCount());
                for (int index = 0; index < 3; index++) {
                    LinearLayout item = (LinearLayout) legend.getChildAt(index);
                    assertEquals(new String[]{"식사", "운동", "체중"}[index], ((TextView) item.getChildAt(1)).getText().toString());
                    assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, item.getChildAt(0).getImportantForAccessibility());
                }
            });
            fixture.click("record-calendar-day-" + JANUARY.atDay(2));
            fixture.host.onActivity(activity -> {
                assertEquals("Selection must reuse the loaded month", 1, fixture.loader.calls.size());
                assertTrue(fixture.applied.isEmpty());
                assertTrue(day(fixture, 2).isSelected());
                assertFalse(day(fixture, 8).isSelected());
                assertDotSlots(dots(fixture, 2), true, false, false, true);
                assertDotSlots(dots(fixture, 8), true, true, true, false);
            });
        }
    }

    @Test public void navigationUsesInclusiveMonthBoundariesAndIgnoresStaleReplies() {
        try (Fixture fixture = new Fixture(SELECTED, 1f)) {
            fixture.click(PREVIOUS);
            assertTrue(fixture.loader.calls.get(0).cancelled);
            assertRequest(fixture.loader.calls.get(1), YearMonth.of(2023, 12));
            fixture.reply(0, combinations());
            fixture.host.onActivity(activity -> {
                assertEquals("2023년 12월", ((TextView) tagged(fixture, TITLE)).getText().toString());
                assertEquals(CalendarRecordState.Status.LOADING, fixture.state.status);
                assertNull(fixture.state.summary);
            });
            fixture.reply(1, response(row(LocalDate.of(2023, 12, 31), false, false, true)));
            fixture.host.onActivity(activity -> {
                assertDotSlots(tagged(fixture, "record-calendar-dots-2023-12-31"), false, false, true, false);
                assertEquals("1월 8일 선택", ((TextView) tagged(fixture, CONFIRM)).getText().toString());
                assertTrue(fixture.applied.isEmpty());
            });
            fixture.click(NEXT);
            assertRequest(fixture.loader.calls.get(2), JANUARY);
            fixture.click(NEXT);
            assertTrue(fixture.loader.calls.get(2).cancelled);
            assertRequest(fixture.loader.calls.get(3), YearMonth.of(2024, 2));
            fixture.reply(3, response(row(LocalDate.of(2024, 2, 29), true, true, true)));
            fixture.reply(2, combinations());
            fixture.host.onActivity(activity -> {
                assertEquals("2024년 2월", ((TextView) tagged(fixture, TITLE)).getText().toString());
                assertEquals(YearMonth.of(2024, 2), fixture.state.month);
                assertDotSlots(tagged(fixture, "record-calendar-dots-2024-02-29"), true, true, true, false);
                assertTrue(fixture.applied.isEmpty());
            });
        }
    }

    @Test public void failedLoadsStayUnknownAndRetryKeepsTheDraftSelection() {
        try (Fixture fixture = new Fixture(SELECTED, 1f)) {
            fixture.click("record-calendar-day-" + JANUARY.atDay(3));
            fixture.host.onActivity(activity -> {
                assertEquals(1, fixture.loader.calls.size());
                fixture.loader.calls.get(0).callback.onError("합성 연결 실패");
            });
            idle();
            fixture.host.onActivity(activity -> {
                assertEquals(CalendarRecordState.Status.ERROR, fixture.state.status);
                assertPresenceUnknown(day(fixture, 3));
                assertDotSlots(dots(fixture, 3), false, false, false, true);
                assertEquals("1월 3일 선택", ((TextView) tagged(fixture, CONFIRM)).getText().toString());
                assertNotNull(tagged(fixture, "record-calendar-retry"));
            });
            fixture.click("record-calendar-retry");
            assertRequest(fixture.loader.calls.get(1), JANUARY);
            fixture.reply(0, combinations());
            fixture.host.onActivity(activity -> assertEquals(CalendarRecordState.Status.LOADING, fixture.state.status));
            fixture.reply(1, response());
            fixture.host.onActivity(activity -> {
                assertEquals(CalendarRecordState.Status.READY, fixture.state.status);
                assertTrue(day(fixture, 3).isSelected());
                assertTrue(day(fixture, 3).getContentDescription().toString().contains("기록 없음"));
                assertTrue(fixture.applied.isEmpty());
            });
            fixture.click(CONFIRM);
            assertEquals(Collections.singletonList(JANUARY.atDay(3)), fixture.applied);
            assertFalse(fixture.dialog.isShowing());
        }
    }

    @Test public void dismissCancelsPendingAndReopeningLoadsFreshFactsBeforeApplyingOnce() {
        try (Fixture fixture = new Fixture(SELECTED, 1f)) {
            fixture.host.onActivity(activity -> fixture.dialog.dismiss());
            idle(); // Android posts the dismiss callback; observe its cancellation after the UI queue settles.
            assertTrue(fixture.loader.calls.get(0).cancelled);
            fixture.reply(0, combinations());
            fixture.host.onActivity(activity -> {
                assertEquals(CalendarRecordState.Status.IDLE, fixture.state.status);
                assertFalse(fixture.state.isOpen());
                assertNull(fixture.state.summary);
                assertTrue(fixture.applied.isEmpty());
                fixture.dialog = CalendarSheet.show(activity, SELECTED, fixture.state, fixture.applied::add);
            });
            idle();
            assertEquals(2, fixture.loader.calls.size());
            assertRequest(fixture.loader.calls.get(1), JANUARY);
            fixture.reply(1, response(row(SELECTED, false, true, false)));
            fixture.host.onActivity(activity -> assertDotSlots(dots(fixture, 8), false, true, false, true));
            fixture.click(CONFIRM);
            assertEquals(Collections.singletonList(SELECTED), fixture.applied);
            assertEquals(CalendarRecordState.Status.IDLE, fixture.state.status);
            fixture.reply(1, combinations());
            assertEquals(Collections.singletonList(SELECTED), fixture.applied);
            assertNull(fixture.state.summary);
        }
    }

    @Test public void currentMonthClampsFutureSelectionAndSuppressesFutureRecordDots() {
        LocalDate today = LocalDate.now();
        YearMonth current = YearMonth.from(today);
        try (Fixture fixture = new Fixture(today.plusDays(1), 1f)) {
            assertRequest(fixture.loader.calls.get(0), current);
            JsonArray allDays = new JsonArray();
            for (int number = 1; number <= current.lengthOfMonth(); number++) allDays.add(row(current.atDay(number), true, true, true));
            JsonObject all = new JsonObject(); all.add("days", allDays);
            fixture.reply(0, all);
            fixture.host.onActivity(activity -> {
                assertFalse(tagged(fixture, NEXT).isEnabled());
                assertTrue(((View) tagged(fixture, "record-calendar-day-" + today)).isSelected());
                for (int number = 1; number <= current.lengthOfMonth(); number++) {
                    LocalDate date = current.atDay(number);
                    RecordCalendarDayView cell = tagged(fixture, "record-calendar-day-" + date);
                    boolean future = date.isAfter(today);
                    assertEquals(!future, cell.isEnabled());
                    if (future) {
                        assertTrue(cell.getContentDescription().toString().contains("미래 날짜"));
                        assertFalse(cell.getContentDescription().toString().contains("식사 기록"));
                        assertDotSlots(tagged(fixture, "record-calendar-dots-" + date), false, false, false, false);
                        cell.performClick();
                    }
                }
                tagged(fixture, NEXT).performClick();
                assertEquals(1, fixture.loader.calls.size());
                assertEquals(current, fixture.state.month);
                assertTrue(fixture.applied.isEmpty());
            });
            fixture.click(CONFIRM);
            assertEquals(Collections.singletonList(today), fixture.applied);
        }
    }

    @Test public void narrowSheetAndLargeFontKeepReadableDatesAndDistinctRecordDots() throws Exception {
        for (float fontScale : new float[]{1f, 1.8f}) {
            try (Fixture fixture = new Fixture(SELECTED, fontScale)) {
                fixture.reply(0, combinations());
                fixture.host.onActivity(activity -> {
                    assertEquals(DesignUi.dp(activity, 320), fixture.dialog.getWindow().getDecorView().getWidth());
                    assertTextFits(fixture.dialog.getWindow().getDecorView());
                    for (int number = 1; number <= JANUARY.lengthOfMonth(); number++) {
                        RecordCalendarDayView cell = day(fixture, number);
                        TextView numberText = tagged(fixture, "record-calendar-date-text-" + JANUARY.atDay(number));
                        RecordDotsView marks = dots(fixture, number);
                        assertTrue(cell.getWidth() >= DesignUi.dp(activity, 48));
                        assertTrue(cell.getHeight() >= DesignUi.dp(activity, 56));
                        assertEquals(DesignUi.dp(activity, 28), marks.getWidth());
                        assertEquals(DesignUi.dp(activity, 10), marks.getHeight());
                        assertTrue("Dots must remain below the numeral", marks.getTop() >= numberText.getBottom());
                        assertTrue(marks.getBottom() <= cell.getHeight() - cell.getPaddingBottom());
                    }
                    assertDotSlots(dots(fixture, 8), true, true, true, true);
                });
                captureIfRequested(fontScale == 1f ? "calendar-record-dots-320dp-synthetic.png"
                        : "calendar-record-dots-320dp-large-font-synthetic.png");
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        final FakeLoader loader = new FakeLoader();
        final CalendarRecordState state = new CalendarRecordState(loader);
        final List<LocalDate> applied = new ArrayList<>();
        BottomSheetDialog dialog;

        Fixture(LocalDate selected, float fontScale) {
            host.onActivity(activity -> {
                Context context = fontContext(activity, fontScale);
                dialog = CalendarSheet.show(context, selected, state, applied::add);
                dialog.getWindow().setLayout(DesignUi.dp(context, 320), ViewGroup.LayoutParams.WRAP_CONTENT);
            });
            idle();
        }
        void click(String tag) { host.onActivity(activity -> tagged(this, tag).performClick()); idle(); }
        void reply(int index, JsonObject response) { host.onActivity(activity -> loader.calls.get(index).callback.onSuccess(response)); idle(); }
        @Override public void close() { host.onActivity(activity -> { if (dialog != null) dialog.dismiss(); }); host.close(); }
    }

    private static final class FakeLoader implements CalendarRecordState.Loader {
        final List<Pending> calls = new ArrayList<>();
        @Override public CalendarRecordState.Request load(LocalDate start, LocalDate end, CalendarRecordState.Callback callback) {
            Pending request = new Pending(start, end, callback); calls.add(request); return request;
        }
    }
    private static final class Pending implements CalendarRecordState.Request {
        final LocalDate start, end;
        final CalendarRecordState.Callback callback;
        boolean cancelled;
        Pending(LocalDate start, LocalDate end, CalendarRecordState.Callback callback) { this.start = start; this.end = end; this.callback = callback; }
        @Override public void cancel() { cancelled = true; }
    }

    private static JsonObject combinations() {
        return response(row(JANUARY.atDay(2), true, false, false), row(JANUARY.atDay(3), false, true, false),
                row(JANUARY.atDay(4), false, false, true), row(JANUARY.atDay(5), true, true, false),
                row(JANUARY.atDay(6), true, false, true), row(JANUARY.atDay(7), false, true, true),
                row(JANUARY.atDay(8), true, true, true));
    }
    private static JsonObject row(LocalDate date, boolean food, boolean exercise, boolean weight) {
        JsonObject row = new JsonObject(); row.addProperty("date", date.toString());
        row.addProperty("hasFood", food); row.addProperty("hasExercise", exercise); row.addProperty("hasWeight", weight); return row;
    }
    private static JsonObject response(JsonObject... rows) {
        JsonArray days = new JsonArray(); for (JsonObject row : rows) days.add(row);
        JsonObject response = new JsonObject(); response.add("days", days); return response;
    }
    private static void assertRequest(Pending request, YearMonth month) {
        assertEquals(month.atDay(1), request.start); assertEquals(month.atEndOfMonth(), request.end);
    }
    private static RecordCalendarDayView day(Fixture fixture, int number) { return tagged(fixture, "record-calendar-day-" + JANUARY.atDay(number)); }
    private static RecordDotsView dots(Fixture fixture, int number) { return tagged(fixture, "record-calendar-dots-" + JANUARY.atDay(number)); }
    @SuppressWarnings("unchecked") private static <T extends View> T tagged(Fixture fixture, String tag) {
        View view = fixture.dialog.getWindow().getDecorView().findViewWithTag(tag);
        assertNotNull("Missing calendar view " + tag, view); return (T) view;
    }
    private static void assertPresenceDescription(View cell, boolean food, boolean exercise, boolean weight) {
        String description = cell.getContentDescription().toString();
        assertEquals(food, description.contains("식사 기록")); assertEquals(exercise, description.contains("운동 기록"));
        assertEquals(weight, description.contains("체중 기록")); assertEquals(!food && !exercise && !weight, description.contains("기록 없음"));
    }
    private static void assertPresenceUnknown(View cell) {
        String description = cell.getContentDescription().toString(); assertTrue(description.contains("기록 표시 미확인"));
        assertFalse(description.contains("기록 없음")); assertFalse(description.contains("식사 기록"));
        assertFalse(description.contains("운동 기록")); assertFalse(description.contains("체중 기록"));
    }
    private static void assertDotSlots(RecordDotsView view, boolean food, boolean exercise, boolean weight, boolean selected) {
        assertTrue("Dots must be laid out", view.getWidth() > 0 && view.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            view.draw(new Canvas(bitmap));
            boolean[] present = {food, exercise, weight};
            int[] colors = selected ? new int[]{RecordDotsView.SELECTED_FOOD, RecordDotsView.SELECTED_EXERCISE, RecordDotsView.SELECTED_WEIGHT}
                    : new int[]{RecordDotsView.FOOD, RecordDotsView.EXERCISE, RecordDotsView.WEIGHT};
            for (int slot = 0; slot < 3; slot++) {
                int x = Math.round(view.getWidth() / 2f + (slot - 1) * DesignUi.dp(view.getContext(), 8));
                int pixel = bitmap.getPixel(x, view.getHeight() / 2);
                if (present[slot]) assertEquals("Record type keeps its own color and slot", colors[slot], pixel);
                else assertEquals("Absent record keeps an empty slot", 0, Color.alpha(pixel));
            }
            if (!food && !exercise && !weight) {
                for (int y = 0; y < bitmap.getHeight(); y++) for (int x = 0; x < bitmap.getWidth(); x++)
                    assertEquals("Empty/unknown dates must not draw a dot", 0, Color.alpha(bitmap.getPixel(x, y)));
            }
        } finally { bitmap.recycle(); }
    }
    private static Context fontContext(MainActivity activity, float scale) {
        if (scale == 1f) return activity;
        Configuration configuration = new Configuration(activity.getResources().getConfiguration()); configuration.fontScale = scale;
        ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme()); context.applyOverrideConfiguration(configuration); return context;
    }
    private static void assertTextFits(View root) {
        if (root.getVisibility() != View.VISIBLE) return;
        if (root instanceof TextView) {
            TextView text = (TextView) root;
            if (text.getText().length() > 0) {
                Layout layout = text.getLayout(); assertNotNull("Text must be laid out: " + text.getText(), layout);
                int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals("No truncated text", 0, layout.getEllipsisCount(line));
                    assertTrue("Text exceeds width: " + text.getText(), layout.getLineMax(line) <= width + 1);
                }
                assertTrue("Text exceeds height: " + text.getText(), layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root; for (int index = 0; index < group.getChildCount(); index++) assertTextFits(group.getChildAt(index));
        }
    }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("calendarRecordDotsScreenshots"))) return;
        idle(); SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("calendar-record-dots-synthetic"); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
