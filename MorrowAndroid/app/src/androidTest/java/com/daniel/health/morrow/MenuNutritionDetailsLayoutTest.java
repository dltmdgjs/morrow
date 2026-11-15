package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Model;
import com.daniel.health.morrow.ui.MenuNutritionDetailsSheet.Row;
import com.daniel.health.morrow.ui.NutrientBarView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Synthetic disposable-package view fixtures only. Never signs in, grants consent, requests GPS or calls HTTP/AI/DB. */
@RunWith(AndroidJUnit4.class)
public final class MenuNutritionDetailsLayoutTest {
    private static final String BANNER = "합성 화면 검증 · 실제 추천이나 건강 기록 아님";
    private static final String SUMMARY = "어제와 오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요.";
    private static final String NOTE = "어제 섭취량은 오늘 합계와 별개예요. 운동 소모량은 추가 섭취 허용량이 아니에요.";
    private static final String EVIDENCE = BANNER + "\n오늘 단백질 20 g + 합성 메뉴 단백질 30 g = 50 g / 목표 100 g.\n"
            + "어제 단백질 35 g은 오늘 합계와 별개예요.\n검증용 공식 분량과 공개 수치 · 미공개 영양값은 추정하지 않았어요.";
    private static final String[] KEYS = {"calories", "carbohydrate", "protein", "fat"};
    private static final List<String> SCREENSHOTS = Arrays.asList("menu-details-normal-synthetic.png",
            "menu-details-evidence-synthetic.png", "menu-details-partial-synthetic.png", "menu-details-large-font-synthetic.png");
    private Context target;

    @Before public void requireIsolatedAppWithoutSessionOrLocationPermission() {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertNoSessionOrConsent();
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @After public void viewFixturesLeaveAccountAndTransmissionConsentUntouched() { assertNoSessionOrConsent(); }

    @Test public void normalSheetShowsStackedCurrentAndMenuAmountsWithYesterdaySeparate() throws Exception {
        try (Fixture fixture = new Fixture(1f, normal())) {
            fixture.check(() -> {
                assertEquals(SUMMARY, text(fixture, "menu-detail-summary"));
                assertEquals("오늘 20 g", text(fixture, "menu-detail-protein-recorded"));
                assertEquals("이 메뉴 +30 g", text(fixture, "menu-detail-protein-menu"));
                assertEquals("50 g", text(fixture, "menu-detail-protein-projected"));
                assertEquals("/ 목표 100 g", text(fixture, "menu-detail-protein-target"));
                assertEquals("어제 기록 35 g", text(fixture, "menu-detail-protein-previous"));
                assertEquals("1200 kcal", text(fixture, "menu-detail-calories-projected"));
                assertFalse("Yesterday must never leak into today's projected total", text(fixture, "menu-detail-protein-projected").contains("85"));
                assertEquals(View.GONE, fixture.tag("menu-detail-evidence-body").getVisibility());
                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, fixture.tag("menu-detail-gauge-protein").getImportantForAccessibility());
                assertFalse(fixture.tag("menu-detail-protein-projected").getContentDescription().toString().isEmpty());
                assertStackedPixels(fixture.tag("menu-detail-gauge-protein"), .10f, 0xFF247E79, .35f,
                        blendWhite(0xFF247E79, .72f), .70f, NutrientBarView.TRACK_COLOR);
                assertNoStockProgressBar(fixture.body());
                assertAllTextFits(fixture.body());
            });
            fixture.scrollTo("menu-detail-row-protein");
            fixture.scrollText("menu-detail-note", NOTE);
            fixture.check(() -> assertFullyVisible(fixture.tag("menu-detail-row-protein")));
            captureIfRequested(fixture, SCREENSHOTS.get(0));
        }
    }

    @Test public void originalEvidenceIsCollapsedByDefaultAndCanBeOpenedReadAndCollapsedWithoutLosingFacts() throws Exception {
        try (Fixture fixture = new Fixture(1f, normal())) {
            fixture.scrollTo("menu-detail-evidence-toggle");
            fixture.click("menu-detail-evidence-toggle");
            fixture.check(() -> {
                assertEquals(View.VISIBLE, fixture.tag("menu-detail-evidence-body").getVisibility());
                assertEquals(EVIDENCE, text(fixture, "menu-detail-evidence-body"));
                assertTrue(text(fixture, "menu-detail-evidence-toggle").contains("접기"));
                assertAllTextFits(fixture.body());
            });
            fixture.scrollText("menu-detail-evidence-body", "오늘 단백질 20 g");
            captureIfRequested(fixture, SCREENSHOTS.get(1));
            fixture.scrollText("menu-detail-evidence-body", "미공개 영양값은 추정하지 않았어요.");
            fixture.scrollTo("menu-detail-evidence-toggle"); fixture.click("menu-detail-evidence-toggle");
            fixture.check(() -> {
                assertEquals(View.GONE, fixture.tag("menu-detail-evidence-body").getVisibility());
                assertEquals(EVIDENCE, text(fixture, "menu-detail-evidence-body"));
            });
            fixture.scrollToId(android.R.id.button1);
            fixture.closeAction();
        }
    }

    @Test public void partialUnknownNoFoodAndLiteralZeroNeverBecomeInterchangeable() throws Exception {
        List<Row> partial = Arrays.asList(row("calories", "칼로리", "kcal", "700", "500", "1200", "2000", "650"),
                row("carbohydrate", "탄수화물", "g", "80", null, null, "250", null),
                row("protein", "단백질", "g", "20", "30", "50", "100", "35"),
                row("fat", "지방", "g", "20", null, null, "66.7", null));
        try (Fixture fixture = new Fixture(1f, model("합성 일부 영양 메뉴", partial, EVIDENCE))) {
            fixture.check(() -> {
                assertUnknown(text(fixture, "menu-detail-carbohydrate-menu"));
                assertUnknown(text(fixture, "menu-detail-carbohydrate-projected"));
                assertEquals("오늘 80 g", text(fixture, "menu-detail-carbohydrate-recorded"));
                assertEquals("50 g", text(fixture, "menu-detail-protein-projected"));
                assertEquals(View.GONE, fixture.tag("menu-detail-carbohydrate-previous").getVisibility());
                assertAllTextFits(fixture.body());
            });
        }
        // The adapter's real partial-nutrition presentation omits unpublished rows rather
        // than displaying four rows. Keep the four-row defensive assertions above separate.
        String unpublished = "기록한 식사만 비교했어요. 미기록 식사는 포함하지 않았어요. 탄수화물·지방은 미공개예요.";
        Model displayedPartial = new Model("합성 일부 영양 메뉴", "합성 공식 1인분 250 g", SUMMARY,
                Arrays.asList(row("protein", "단백질", "g", "20", "30", "50", "100", "35"),
                        row("calories", "칼로리", "kcal", "700", "500", "1200", "2000", null)),
                List.of("어제 합성 걷기 25분 · 예상 180 kcal"), Arrays.asList(unpublished, NOTE,
                        "공식 기본 분량 기준이에요. 구성·지점에 따라 달라질 수 있어요.",
                        "앱 목표는 참고값이며 진단·처방이 아니에요."), EVIDENCE);
        try (Fixture fixture = new Fixture(1f, displayedPartial)) {
            fixture.check(() -> {
                assertNull(fixture.find("menu-detail-row-carbohydrate")); assertNull(fixture.find("menu-detail-row-fat"));
                assertEquals("50 g", text(fixture, "menu-detail-protein-projected"));
                assertEquals("1200 kcal", text(fixture, "menu-detail-calories-projected"));
                assertAllTextFits(fixture.body());
            });
            fixture.scrollText("menu-detail-note", unpublished);
            captureIfRequested(fixture, SCREENSHOTS.get(2));
        }
        try (Fixture fixture = new Fixture(1f, new Model("합성 분량·영양 미확인 메뉴", "분량 미공개", SUMMARY,
                List.of(), List.of(BANNER), List.of("분량과 영양정보가 미공개이므로 메뉴명만 참고해요."), EVIDENCE))) {
            fixture.check(() -> {
                for (String key : KEYS) assertNull(fixture.find("menu-detail-gauge-" + key));
                assertNull(fixture.find("menu-detail-confirmed-info"));
                assertEquals(SUMMARY, text(fixture, "menu-detail-summary"));
                assertEquals(EVIDENCE, text(fixture, "menu-detail-evidence-body"));
                assertAllTextFits(fixture.body());
            });
        }
        try (Fixture fixture = new Fixture(1f, model("합성 오늘 무기록 메뉴", List.of(
                row("protein", "단백질", "g", null, "30", null, "100", "35")), EVIDENCE))) {
            fixture.check(() -> {
                assertUnknown(text(fixture, "menu-detail-protein-recorded"));
                assertUnknown(text(fixture, "menu-detail-protein-projected"));
                assertEquals("이 메뉴 +30 g", text(fixture, "menu-detail-protein-menu"));
            });
        }
        try (Fixture fixture = new Fixture(1f, model("합성 실제 0 기록 메뉴", List.of(
                row("protein", "단백질", "g", "0", "0", "0", "100", null)), EVIDENCE))) {
            fixture.check(() -> {
                assertEquals("오늘 0 g", text(fixture, "menu-detail-protein-recorded"));
                assertEquals("이 메뉴 +0 g", text(fixture, "menu-detail-protein-menu"));
                assertEquals("0 g", text(fixture, "menu-detail-protein-projected"));
                assertPixels(fixture.tag("menu-detail-gauge-protein"), .1f, NutrientBarView.TRACK_COLOR);
            });
        }
    }

    @Test public void excessKeepsTheRealAmountWhileOnlyTheBarIsClampedAndMissingGoalDoesNotDivideByZero() {
        try (Fixture fixture = new Fixture(1f, model("합성 목표 초과 메뉴", List.of(
                row("protein", "단백질", "g", "80", "80", "160", "100", null)), EVIDENCE))) {
            fixture.check(() -> {
                assertEquals("160 g", text(fixture, "menu-detail-protein-projected"));
                assertEquals("/ 목표 100 g", text(fixture, "menu-detail-protein-target"));
                assertEquals("목표의 160%", text(fixture, "menu-detail-protein-percentage"));
                assertPixels(fixture.tag("menu-detail-gauge-protein"), .4f, 0xFF247E79);
                assertPixels(fixture.tag("menu-detail-gauge-protein"), .9f, blendWhite(0xFF247E79, .72f));
                assertAllTextFits(fixture.body());
            });
        }
        for (String goal : Arrays.asList(null, "0")) {
            try (Fixture fixture = new Fixture(1f, model("합성 목표 미설정 메뉴", List.of(
                    row("protein", "단백질", "g", "20", "30", "50", goal, null)), EVIDENCE))) {
                fixture.check(() -> {
                    assertEquals("50 g", text(fixture, "menu-detail-protein-projected"));
                    assertTrue(text(fixture, "menu-detail-protein-target").contains("미확인"));
                    assertPixels(fixture.tag("menu-detail-gauge-protein"), .1f, NutrientBarView.TRACK_COLOR);
                });
            }
        }
    }

    @Test public void largeFontAt320DpKeepsEveryRowNoteEvidenceAndCloseAccessibleAndReopeningClearsOldMenuState() throws Exception {
        try (Fixture fixture = new Fixture(1.8f, normal())) {
            fixture.check(() -> {
                assertEquals(1.8f, fixture.body().getResources().getConfiguration().fontScale, .001f);
                assertTrue(fixture.dialog.getWindow().getDecorView().getWidth() <= DesignUi.dp(fixture.context, 320));
                assertAllTextFits(fixture.body());
            });
            for (String key : KEYS) for (String part : new String[]{"projected", "recorded", "menu", "target", "previous"})
                fixture.scrollTo("menu-detail-" + key + "-" + part);
            fixture.scrollText("menu-detail-note", NOTE);
            fixture.scrollTo("menu-detail-evidence-toggle"); fixture.click("menu-detail-evidence-toggle");
            fixture.scrollText("menu-detail-evidence-body", "미공개 영양값은 추정하지 않았어요.");
            fixture.check(() -> assertAllTextFits(fixture.body()));
            captureIfRequested(fixture, SCREENSHOTS.get(3));
            fixture.scrollToId(android.R.id.button1); fixture.closeAction();
            String secondEvidence = BANNER + "\n두 번째 합성 메뉴는 영양 수치가 미공개예요.";
            fixture.reopen(new Model("두 번째 합성 미확인 메뉴", "분량 미공개", "다른 확인 메뉴를 살펴봤어요.",
                    List.of(), List.of(BANNER), List.of("메뉴명만 참고해요."), secondEvidence));
            fixture.check(() -> {
                assertEquals(View.GONE, fixture.tag("menu-detail-evidence-body").getVisibility());
                assertEquals(secondEvidence, text(fixture, "menu-detail-evidence-body"));
                assertEquals("다른 확인 메뉴를 살펴봤어요.", text(fixture, "menu-detail-summary"));
                assertNull(fixture.find("menu-detail-gauge-protein"));
                assertAllTextFits(fixture.body());
            });
        }
    }

    private void assertNoSessionOrConsent() {
        if (target == null) return;
        HealthGateway api = HealthGateway.get(target);
        assertFalse(api.hasSession()); assertFalse(api.hasMenuComparisonConsent());
        assertFalse(api.hasMealGuidanceConsent()); assertFalse(api.hasMealGuidanceDecision());
    }
    private static Model normal() {
        return model("합성 닭구이 정식", Arrays.asList(row("calories", "칼로리", "kcal", "700", "500", "1200", "2000", "650"),
                row("carbohydrate", "탄수화물", "g", "80", "50", "130", "250", "75"),
                row("protein", "단백질", "g", "20", "30", "50", "100", "35"),
                row("fat", "지방", "g", "20", "15", "35", "66.7", "23")), EVIDENCE);
    }
    private static Model model(String name, List<Row> rows, String evidence) {
        return new Model(name, "합성 공식 1인분 250 g", SUMMARY, rows,
                List.of("어제 합성 걷기 25분 · 예상 180 kcal"), List.of(NOTE), evidence);
    }
    private static Row row(String key, String label, String unit, String recorded, String menu, String projected, String target, String previous) {
        return new Row(key, label, unit, decimal(recorded), decimal(menu), decimal(projected), decimal(target), decimal(previous));
    }
    private static BigDecimal decimal(String value) { return value == null ? null : new BigDecimal(value); }
    private static void assertUnknown(String text) {
        assertTrue("Unknown must be explicit rather than zero", text.contains("미확인") || text.contains("미공개") || text.contains("—"));
        assertFalse("Unknown is not 0 g", text.contains("0 g"));
    }
    private static String text(Fixture fixture, String tag) { return ((TextView) fixture.tag(tag)).getText().toString(); }
    private static int blendWhite(int color, float fraction) {
        return Color.rgb(Math.round(Color.red(color) * (1 - fraction) + 255 * fraction),
                Math.round(Color.green(color) * (1 - fraction) + 255 * fraction), Math.round(Color.blue(color) * (1 - fraction) + 255 * fraction));
    }
    private static void assertStackedPixels(View view, float a, int aColor, float b, int bColor, float c, int cColor) {
        assertPixels(view, a, aColor); assertPixels(view, b, bColor); assertPixels(view, c, cColor);
    }
    private static void assertPixels(View view, float fraction, int color) {
        assertTrue(view.getWidth() > 0); assertTrue(view.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try { view.draw(new Canvas(bitmap)); assertEquals(color, bitmap.getPixel(Math.round((view.getWidth() - 1) * fraction), view.getHeight() / 2)); }
        finally { bitmap.recycle(); }
    }
    private static void assertAllTextFits(View root) {
        if (root.getVisibility() != View.VISIBLE) return;
        if (root instanceof TextView) {
            TextView view = (TextView) root;
            if (view.getText().length() > 0) {
                Layout layout = view.getLayout(); assertNotNull(layout);
                int width = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
                assertTrue("Every character must be laid out", layout.getLineEnd(layout.getLineCount() - 1) >= view.getText().length());
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals("No clipped or ellipsized detail text", 0, layout.getEllipsisCount(line));
                    assertTrue("Every detail line must fit its width", layout.getLineMax(line) <= width + 1);
                }
                assertTrue(layout.getHeight() <= view.getHeight() - view.getCompoundPaddingTop() - view.getCompoundPaddingBottom() + 1);
            }
        }
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) assertAllTextFits(((ViewGroup) root).getChildAt(index));
    }
    private static void assertNoStockProgressBar(View root) {
        assertFalse(root instanceof ProgressBar);
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) assertNoStockProgressBar(((ViewGroup) root).getChildAt(index));
    }
    private static void assertFullyVisible(View view) {
        Rect visible = new Rect(); assertTrue(view.isShown() && view.getGlobalVisibleRect(visible));
        assertEquals("Whole width must remain visible", view.getWidth(), visible.width());
        assertEquals("Whole row must remain visible", view.getHeight(), visible.height());
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        final float fontScale;
        Context context;
        BottomSheetDialog dialog;
        Fixture(float fontScale, Model model) {
            this.fontScale = fontScale; reopen(model);
        }
        void reopen(Model model) {
            host.onActivity(activity -> {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
                if (fontScale == 1f) context = activity;
                else {
                    Configuration config = new Configuration(activity.getResources().getConfiguration()); config.fontScale = fontScale;
                    ContextThemeWrapper wrapper = new ContextThemeWrapper(activity, activity.getTheme());
                    wrapper.applyOverrideConfiguration(config); context = wrapper;
                }
                dialog = MenuNutritionDetailsSheet.show(context, model);
                dialog.getWindow().setLayout(DesignUi.dp(context, 320), ViewGroup.LayoutParams.MATCH_PARENT);
            });
            idle();
        }
        void check(Runnable assertions) { host.onActivity(activity -> assertions.run()); }
        View body() { return tag("menu-detail-sheet"); }
        View find(String tag) { return dialog.getWindow().getDecorView().findViewWithTag(tag); }
        View tag(String tag) { View found = find(tag); assertNotNull("Expected detail view " + tag, found); return found; }
        void click(String tag) { host.onActivity(activity -> assertTrue(this.tag(tag).performClick())); idle(); }
        void scrollTo(String tag) { scrollView(tag(tag)); }
        void scrollToId(int id) { scrollView(dialog.findViewById(id)); }
        void scrollView(View view) {
            host.onActivity(activity -> { assertNotNull(view); assertEquals(View.VISIBLE, view.getVisibility());
                view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true); });
            idle();
            host.onActivity(activity -> {
                Rect visible = new Rect(); assertTrue(view.isShown() && view.getGlobalVisibleRect(visible));
                assertEquals("Whole width must remain visible", view.getWidth(), visible.width());
                assertEquals("Whole row element must remain visible", view.getHeight(), visible.height());
            });
        }
        void scrollText(String tag, String content) {
            TextView view = (TextView) tag(tag);
            host.onActivity(activity -> {
                int offset = view.getText().toString().indexOf(content); assertTrue(offset >= 0); assertNotNull(view.getLayout());
                int line = view.getLayout().getLineForOffset(offset);
                int end = view.getLayout().getLineForOffset(offset + content.length() - 1);
                view.requestRectangleOnScreen(new Rect(view.getCompoundPaddingLeft(), view.getTotalPaddingTop() + view.getLayout().getLineTop(line),
                        view.getWidth() - view.getCompoundPaddingRight(), view.getTotalPaddingTop() + view.getLayout().getLineBottom(end)), true);
            });
            idle();
            host.onActivity(activity -> {
                int offset = view.getText().toString().indexOf(content);
                Rect expected = new Rect(view.getCompoundPaddingLeft(), view.getTotalPaddingTop() + view.getLayout().getLineTop(view.getLayout().getLineForOffset(offset)),
                        view.getWidth() - view.getCompoundPaddingRight(), view.getTotalPaddingTop() + view.getLayout().getLineBottom(view.getLayout().getLineForOffset(offset + content.length() - 1)));
                Rect visible = new Rect(); assertTrue(view.getLocalVisibleRect(visible) && visible.contains(expected));
            });
        }
        void closeAction() {
            host.onActivity(activity -> assertTrue(dialog.findViewById(android.R.id.button1).performClick())); idle();
            host.onActivity(activity -> assertFalse(dialog.isShowing()));
        }
        @Override public void close() { host.onActivity(activity -> { if (dialog != null) dialog.dismiss(); }); host.close(); }
    }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void captureIfRequested(Fixture fixture, String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("menuNutritionDetailsScreenshots"))) return;
        assertTrue(SCREENSHOTS.contains(name)); idle(); SystemClock.sleep(200);
        fixture.check(() -> assertTrue(fixture.dialog.isShowing() && fixture.dialog.getWindow().getDecorView().hasWindowFocus()));
        TextView[] label = {null};
        Bitmap bitmap = null;
        try {
            fixture.check(() -> {
                FrameLayout decor = (FrameLayout) fixture.dialog.getWindow().getDecorView();
                TextView badge = DesignUi.text(fixture.context, "테스트용 예시 데이터", 11, DesignUi.INK, true);
                // Capture annotation only: an overlay above the sheet, never a child of its
                // measured/scrolling content. Keep its size independent of fixture font scale.
                badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
                badge.setGravity(Gravity.CENTER); badge.setTag("menu-detail-synthetic-capture-label");
                badge.setPadding(DesignUi.dp(fixture.context, 8), DesignUi.dp(fixture.context, 3),
                        DesignUi.dp(fixture.context, 8), DesignUi.dp(fixture.context, 3));
                badge.setBackground(DesignUi.round(fixture.context, DesignUi.PEACH, 8, 0));
                badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                badge.setClickable(false); badge.setFocusable(false);
                FrameLayout.LayoutParams placement = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(decor);
                placement.topMargin = (insets == null ? 0 : insets.getInsets(WindowInsetsCompat.Type.statusBars()).top)
                        + DesignUi.dp(fixture.context, 4);
                decor.addView(badge, placement); label[0] = badge;
            });
            idle(); SystemClock.sleep(150);
            bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
            File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("menu-nutrition-details-synthetic");
            assertNotNull(directory);
            try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
        } finally {
            if (bitmap != null) bitmap.recycle();
            fixture.check(() -> { if (label[0] != null && label[0].getParent() instanceof ViewGroup)
                ((ViewGroup) label[0].getParent()).removeView(label[0]); });
            idle();
        }
    }
}
