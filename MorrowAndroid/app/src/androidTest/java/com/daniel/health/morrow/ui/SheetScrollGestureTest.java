package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Model;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Row;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Real touchscreen gestures on detached views in the disposable app. No account, HTTP, GPS or AI. */
@RunWith(AndroidJUnit4.class)
public final class SheetScrollGestureTest {
    @Before public void requireDisposableViewOnlyHost() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void expandedMenuEvidenceScrollsBackUpWithoutDraggingOrDismissingTheSheet() throws Exception {
        try (Fixture fixture = new Fixture(context -> MenuNutritionDetailsSheet.show(context, menu()))) {
            fixture.reveal(fixture.tag("menu-detail-evidence-toggle"));
            fixture.tap(fixture.tag("menu-detail-evidence-toggle"));
            fixture.check(() -> assertEquals(View.VISIBLE, fixture.tag("menu-detail-evidence-body").getVisibility()));
            fixture.gesture(true, true);
            fixture.capture("sheet-menu-after-scroll-down-synthetic.png");
            fixture.gesture(false, true);
            fixture.capture("sheet-menu-after-scroll-up-synthetic.png");
            fixture.gesture(true, true);
            fixture.gesture(false, true);
            fixture.reveal(fixture.dialog.findViewById(android.R.id.button1));
            fixture.tap(fixture.dialog.findViewById(android.R.id.button1));
            fixture.check(() -> assertFalse("Explicit close remains available", fixture.dialog.isShowing()));
        }
    }

    @Test public void longChoiceListScrollsInBothDirectionsAndAChoiceStillClosesIt() {
        String[] labels = new String[30];
        for (int index = 0; index < labels.length; index++) labels[index] = "합성 선택 " + index + "\n스크롤 동작 검증용 설명";
        AtomicInteger selected = new AtomicInteger(-1);
        try (Fixture fixture = new Fixture(context -> ChoiceSheet.show(context, "합성 선택 목록", null, labels, -1, selected::set))) {
            fixture.gesture(true, true); fixture.gesture(false, true);
            fixture.check(() -> assertEquals("Swiping never selects a row", -1, selected.get()));
            fixture.reveal(fixture.tag("choice-index-0"));
            fixture.tap(fixture.tag("choice-index-0"));
            fixture.check(() -> { assertEquals(0, selected.get()); assertFalse(fixture.dialog.isShowing()); });
        }
    }

    @Test public void longChatRoomListRemainsFixedDuringScrollAndRefreshAndCloseStillWork() {
        AtomicInteger refreshes = new AtomicInteger();
        List<JsonObject> rooms = new ArrayList<>();
        for (int index = 1; index <= 30; index++) {
            JsonObject room = new JsonObject(); room.addProperty("id", index);
            room.addProperty("title", "합성 검증 채팅 " + index); room.addProperty("updatedAt", "2026-10-24T09:00:00+09:00");
            rooms.add(room);
        }
        try (Fixture fixture = new Fixture(context -> {
            ChatRoomsSheet content = new ChatRoomsSheet(context, new ChatRoomsSheet.Listener() {
                @Override public void onOpen(long id, String title) { fail("A drag must not open a chat"); }
                @Override public void onDelete(long id) { fail("A drag must not delete a chat"); }
                @Override public void onRefresh() { refreshes.incrementAndGet(); }
                @Override public void onMore() { fail("No pagination action was requested"); }
            });
            content.update(rooms, false, false, null, false); return content.open();
        })) {
            fixture.gesture(true, true); fixture.gesture(false, true);
            fixture.reveal(fixture.tag("chat-rooms-refresh")); fixture.tap(fixture.tag("chat-rooms-refresh"));
            fixture.check(() -> { assertEquals(1, refreshes.get()); assertTrue(fixture.dialog.isShowing()); });
            fixture.closeViaHeader();
        }
    }

    @Test public void swipesBeyondBothLongContentEdgesNeverMoveOrDismissTheSheet() {
        String[] labels = new String[30];
        for (int index = 0; index < labels.length; index++) labels[index] = "합성 경계 검증 " + index + "\n긴 목록의 끝에서도 팝업은 고정됩니다.";
        try (Fixture fixture = new Fixture(context -> ChoiceSheet.show(context, "합성 스크롤 경계", null,
                labels, -1, index -> fail("An edge swipe must not select a row")))) {
            fixture.check(() -> fixture.scroll().scrollTo(0, 0)); idle(250);
            fixture.check(() -> { assertEquals(0, fixture.scroll().getScrollY()); assertFalse(fixture.scroll().canScrollVertically(-1)); });
            fixture.gesture(false, false);
            fixture.check(() -> assertEquals("A downward swipe at the top stays at the top", 0, fixture.scroll().getScrollY()));
            fixture.check(() -> fixture.scroll().scrollTo(0, fixture.scroll().getChildAt(0).getHeight())); idle(250);
            int[] bottom = {0};
            fixture.check(() -> { bottom[0] = fixture.scroll().getScrollY(); assertTrue(bottom[0] > 0); assertFalse(fixture.scroll().canScrollVertically(1)); });
            fixture.gesture(true, false);
            fixture.check(() -> assertEquals("An upward swipe at the bottom stays at the bottom", bottom[0], fixture.scroll().getScrollY()));
            fixture.closeViaHeader();
        }
    }

    @Test public void shortConfirmationDoesNotSlideAndItsCancelAndConfirmActionsRemainDistinct() {
        AtomicInteger confirmed = new AtomicInteger(), declined = new AtomicInteger();
        Factory open = context -> ConfirmSheet.show(context, "합성 확인", "테스트용 짧은 안내입니다.",
                "확인", "취소", false, confirmed::incrementAndGet, declined::incrementAndGet);
        try (Fixture fixture = new Fixture(open)) {
            fixture.check(() -> {
                // Material reserves navigation padding outside the viewport, even for compact
                // content. That inset-sized range must not be mistaken for a moving popup.
                int overflow = Math.max(0, fixture.scroll().getChildAt(0).getHeight() - fixture.scroll().getHeight());
                assertTrue("Compact overflow must be limited to container insets", overflow
                        <= fixture.sheet().getPaddingTop() + fixture.sheet().getPaddingBottom() + 1);
                assertTrue("Short content should wrap instead of filling 88%", fixture.sheet().getHeight()
                        < fixture.sheet().getResources().getDisplayMetrics().heightPixels * .7f);
                for (int id : new int[]{android.R.id.button1, android.R.id.button2}) {
                    View action = fixture.dialog.findViewById(id); Rect bounds = visible(action);
                    assertTrue("Full action touch target must remain visible", bounds.height() >= action.getHeight() - 1);
                    assertTrue("Full action width must remain visible", bounds.width() >= action.getWidth() - 1);
                }
            });
            fixture.gesture(false, false);
            fixture.tap(fixture.dialog.findViewById(android.R.id.button2));
            fixture.check(() -> { assertEquals(0, confirmed.get()); assertEquals(1, declined.get()); assertFalse(fixture.dialog.isShowing()); });
        }
        try (Fixture fixture = new Fixture(open)) {
            fixture.tap(fixture.dialog.findViewById(android.R.id.button1));
            fixture.check(() -> { assertEquals(1, confirmed.get()); assertEquals(1, declined.get()); assertFalse(fixture.dialog.isShowing()); });
        }
    }

    @Test public void fixedSheetStillAllowsExplicitHeaderCloseOutsideTapAndSystemBack() {
        Factory open = context -> ConfirmSheet.info(context, "합성 안내", "취소 동작만 확인하는 테스트 화면입니다.", "닫기");
        try (Fixture fixture = new Fixture(open)) { fixture.closeViaHeader(); }
        try (Fixture fixture = new Fixture(open)) {
            Rect[] rect = {null}; fixture.check(() -> rect[0] = visible(fixture.sheet()));
            assertTrue("Short sheet leaves a real outside area", rect[0].top > 100);
            touch(rect[0].exactCenterX(), rect[0].top / 2f);
            idle(300); fixture.check(() -> assertFalse(fixture.dialog.isShowing()));
        }
        try (Fixture fixture = new Fixture(open)) {
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            idle(300); fixture.check(() -> assertFalse(fixture.dialog.isShowing()));
        }
    }

    private interface Factory { BottomSheetDialog show(Context context); }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        BottomSheetDialog dialog;
        Fixture(Factory factory) {
            host.onActivity(activity -> dialog = factory.show(activity)); idle(500);
            check(() -> { assertTrue(dialog.isShowing()); assertEquals(BottomSheetBehavior.STATE_EXPANDED, dialog.getBehavior().getState()); });
        }
        void check(Runnable assertion) { host.onActivity(activity -> assertion.run()); }
        View sheet() { return dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet); }
        ScrollView scroll() { ScrollView scroll = findScroll(sheet()); assertNotNull("Shared sheet must contain its own viewport", scroll); return scroll; }
        View tag(String tag) { View view = dialog.getWindow().getDecorView().findViewWithTag(tag); assertNotNull(tag, view); return view; }
        void reveal(View view) {
            check(() -> { assertNotNull(view); view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true); }); idle(250);
        }
        void tap(View view) {
            Rect[] rect = {null}; check(() -> rect[0] = visible(view)); touch(rect[0].exactCenterX(), rect[0].exactCenterY()); idle(300);
        }
        void closeViaHeader() {
            View[] close = {null}; check(() -> close[0] = byDescription(sheet(), "닫기"));
            assertNotNull(close[0]); reveal(close[0]); tap(close[0]); check(() -> assertFalse(dialog.isShowing()));
        }
        /** towardEnd=true means a finger swipes upward; the content must move downward. */
        void gesture(boolean towardEnd, boolean expectContentMovement) {
            Rect[] viewport = {null}; int[] before = new int[2], largestDisplacement = {0}; boolean[] movedState = {false};
            check(() -> {
                viewport[0] = visible(scroll()); before[0] = scroll().getScrollY(); before[1] = sheet().getTop();
                if (expectContentMovement) assertTrue("Fixture must have room in requested direction", scroll().canScrollVertically(towardEnd ? 1 : -1));
            });
            float x = viewport[0].exactCenterX(), upper = viewport[0].top + viewport[0].height() * .27f,
                    lower = viewport[0].top + viewport[0].height() * .76f;
            float from = towardEnd ? lower : upper, to = towardEnd ? upper : lower;
            long down = SystemClock.uptimeMillis();
            inject(down, MotionEvent.ACTION_DOWN, x, from);
            try {
                for (int step = 1; step <= 12; step++) {
                    SystemClock.sleep(35); inject(down, MotionEvent.ACTION_MOVE, x, from + (to - from) * step / 12f);
                    check(() -> {
                        largestDisplacement[0] = Math.max(largestDisplacement[0], Math.abs(sheet().getTop() - before[1]));
                        movedState[0] |= dialog.getBehavior().getState() != BottomSheetBehavior.STATE_EXPANDED;
                    });
                }
            } finally { SystemClock.sleep(80); inject(down, MotionEvent.ACTION_UP, x, to); }
            idle(450);
            check(() -> {
                assertTrue("Reading a popup must not dismiss it", dialog.isShowing());
                assertEquals("Popup must stay fixed throughout a real swipe, not only settle back afterward", 0, largestDisplacement[0]);
                assertFalse("A content swipe must never put the sheet into dragging or settling state", movedState[0]);
                assertEquals(before[1], sheet().getTop());
                assertEquals(BottomSheetBehavior.STATE_EXPANDED, dialog.getBehavior().getState());
                if (expectContentMovement) {
                    int delta = scroll().getScrollY() - before[0];
                    assertTrue("A real swipe must scroll content in the intended direction; before=" + before[0] + ", after=" + scroll().getScrollY(),
                            towardEnd ? delta > 20 : delta < -20);
                }
            });
        }
        void capture(String name) throws Exception {
            if (!"true".equals(InstrumentationRegistry.getArguments().getString("sheetScrollScreenshots"))) return;
            Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
            try (FileOutputStream output = new FileOutputStream(new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), name))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            } finally { bitmap.recycle(); }
        }
        @Override public void close() { host.onActivity(activity -> { if (dialog != null) dialog.dismiss(); }); host.close(); }
    }

    private static Model menu() {
        StringBuilder evidence = new StringBuilder("합성 검증 자료 · 실제 개인 기록이나 추천이 아닙니다.\n");
        for (int index = 1; index <= 35; index++) evidence.append("검증용 근거 ").append(index).append(" · 오늘과 어제 기록을 구분하는 합성 설명입니다.\n");
        return new Model("합성 메뉴 · 스크롤 검증", "합성 공식 1인분 250 g", "추천 이유 상세 팝업의 스크롤을 확인합니다.",
                List.of(new Row("protein", "단백질", "g", new BigDecimal("20"), new BigDecimal("30"),
                                new BigDecimal("50"), new BigDecimal("100"), new BigDecimal("35")),
                        new Row("calories", "열량", "kcal", new BigDecimal("700"), new BigDecimal("500"),
                                new BigDecimal("1200"), new BigDecimal("2000"), new BigDecimal("650"))),
                List.of("합성 걷기 25분 · 180 kcal"), List.of("합성 데이터이며 기록을 저장하지 않습니다."), evidence.toString());
    }
    private static ScrollView findScroll(View view) {
        if (view instanceof ScrollView) return (ScrollView) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            ScrollView found = findScroll(((ViewGroup) view).getChildAt(index)); if (found != null) return found;
        }
        return null;
    }
    private static View byDescription(View view, String description) {
        if (view.getContentDescription() != null && description.contentEquals(view.getContentDescription())) return view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            View found = byDescription(((ViewGroup) view).getChildAt(index), description); if (found != null) return found;
        }
        return null;
    }
    private static Rect visible(View view) { Rect rect = new Rect(); assertTrue(view != null && view.getGlobalVisibleRect(rect)); assertTrue(rect.width() > 0 && rect.height() > 0); return rect; }
    private static void touch(float x, float y) { long down = SystemClock.uptimeMillis(); inject(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(80); inject(down, MotionEvent.ACTION_UP, x, y); }
    private static void inject(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); }
        finally { event.recycle(); }
    }
    private static void idle(long millis) { SystemClock.sleep(millis); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
}
