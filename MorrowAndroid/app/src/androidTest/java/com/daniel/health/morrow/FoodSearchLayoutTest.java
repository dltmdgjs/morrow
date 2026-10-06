package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.ui.ChoiceSheet;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Synthetic e2e-only sheets. MainActivity is a local window host, never an account or API route. */
@RunWith(AndroidJUnit4.class)
public final class FoodSearchLayoutTest {
    private static final String TITLE = "합성 음식 검색 · 화면 검증";
    private static final String NAME = "합성 음식 · 바삭한 통곡물 번과 구운 채소, 치즈를 곁들인 긴 이름의 버거"
            + " · 같은 이름이지만 기준량과 탄수화물, 단백질, 지방 수치로 구분하는 테스트용 음식";

    @Before public void requireDisposablePackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void longNamesAndNutritionWrapAt320DpAndTwentyChoicesRemainSelectable() throws Exception {
        checkChoices(1f, "food-search-320dp-synthetic.png");
    }

    @Test public void largeFontLongNamesAndNutritionWrapAt320DpAndTwentyChoicesRemainSelectable() throws Exception {
        checkChoices(1.8f, "food-search-320dp-large-font-synthetic.png");
    }

    @Test public void largeFontConfirmationAndLongActionButtonsRemainReadableAndCancelable() throws Exception {
        BottomSheetDialog[] dialog = {null};
        List<String> callbacks = new ArrayList<>();
        ActivityScenario<MainActivity> host = host();
        try {
            host.onActivity(activity -> {
                Context context = fontContext(activity, 1.8f);
                JsonObject original = new JsonObject();
                original.addProperty("foodName", NAME); original.addProperty("amount", "175.25");
                original.addProperty("amountUnit", "ml"); original.addProperty("calories", "350");
                original.addProperty("carbohydrate", "35"); original.addProperty("protein", "17.5");
                original.addProperty("fat", "8.75");
                dialog[0] = ConfirmSheet.show(context, "합성 음식 기준 변경 · 화면 검증",
                        FoodCatalogSelection.confirmation(original, food(0)),
                        "현재 음식의 단위와 영양 기준을 확인하고 선택",
                        "기존 기록의 단위와 영양 기준을 유지하고 취소", false,
                        () -> callbacks.add("confirmed"));
                narrow(dialog[0], activity);
            });
            idle();
            host.onActivity(activity -> {
                for (TextView text : textViews(dialog[0].getWindow().getDecorView())) {
                    assertTextFits(text);
                    assertNoCorrectionNotice(text);
                }
                TextView positive = dialog[0].findViewById(android.R.id.button1);
                assertTrue("Long action text must wrap instead of clipping", positive.getLineCount() > 1);
                assertTrue(positive.getHeight() >= DesignUi.dp(positive.getContext(), 52));
            });
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo()).check(matches(isDisplayed()));
            host.onActivity(activity -> assertFullyVisible(dialog[0].findViewById(android.R.id.button2)));
            captureIfRequested("food-confirmation-320dp-large-font-synthetic.png");
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            host.onActivity(activity -> { assertFalse(dialog[0].isShowing()); assertTrue(callbacks.isEmpty()); });
        } finally { dismiss(dialog[0]); host.close(); }
    }

    private static void checkChoices(float fontScale, String imageName) throws Exception {
        BottomSheetDialog[] dialog = {null};
        List<Integer> callbacks = new ArrayList<>();
        String[] labels = new String[20];
        for (int i = 0; i < labels.length; i++) labels[i] = FoodCatalogSelection.label(food(i));
        ActivityScenario<MainActivity> host = host();
        try {
            host.onActivity(activity -> {
                dialog[0] = ChoiceSheet.show(fontContext(activity, fontScale), TITLE,
                        "예시 데이터만 사용합니다. 음식명과 영양 기준을 끝까지 확인하세요.", labels, -1, callbacks::add);
                narrow(dialog[0], activity);
            });
            idle();
            host.onActivity(activity -> {
                View decor = dialog[0].getWindow().getDecorView();
                ScrollView scroll = scroll(decor);
                assertNotNull(scroll);
                assertTrue("Twenty long rows must actually scroll", scroll.canScrollVertically(1));
                assertEquals(DesignUi.dp(activity, 320), scroll.getWidth());
                for (TextView text : textViews(decor)) {
                    assertTextFits(text); assertNoCorrectionNotice(text);
                }
                for (int i = 0; i < labels.length; i++) {
                    LinearLayout cell = decor.findViewWithTag("choice-index-" + i);
                    assertNotNull(cell);
                    assertEquals(labels[i], cell.getContentDescription().toString());
                    assertTrue(cell.getHeight() >= DesignUi.dp(cell.getContext(), 58));
                    LinearLayout copy = (LinearLayout) cell.getChildAt(0);
                    TextView name = (TextView) copy.getChildAt(0), details = (TextView) copy.getChildAt(1);
                    assertEquals(NAME, name.getText().toString());
                    assertEquals(labels[i].substring(labels[i].indexOf('\n') + 1), details.getText().toString());
                    String visible = details.getText().toString();
                    assertTrue(visible.contains("기준 " + (100 + i) + " g · 230.5 kcal"));
                    assertTrue(visible.contains("탄수화물 24.25 g · 단백질 " + (10 + i) + " g · 지방 8.75 g"));
                    assertTrue("Nutrition must remain on its own explicit line", visible.contains("\n탄수화물"));
                    assertTrue(details.getLineCount() >= 2);
                    assertTextFits(name); assertTextFits(details);
                    assertNoCorrectionNotice(name); assertNoCorrectionNotice(details);
                    assertTrue("Copy must not overlap the row arrow", copy.getRight() <= cell.getChildAt(1).getLeft());
                    assertEquals(fontScale, name.getResources().getConfiguration().fontScale, .001f);
                }
                assertTrue(callbacks.isEmpty());
            });
            captureIfRequested(imageName);
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                onView(withTagValue(is((Object) ("choice-index-" + i)))).inRoot(isDialog())
                        .perform(scrollTo()).check(matches(isDisplayed()));
                host.onActivity(activity -> assertFullyVisible(dialog[0].getWindow().getDecorView().findViewWithTag("choice-index-" + index)));
            }
            host.onActivity(activity -> assertTrue(scroll(dialog[0].getWindow().getDecorView()).getScrollY() > 0));
            captureIfRequested(imageName.replace(".png", "-last-choice.png"));
            onView(withTagValue(is((Object) "choice-index-19"))).inRoot(isDialog()).perform(click());
            host.onActivity(activity -> {
                assertEquals(java.util.Collections.singletonList(19), callbacks);
                assertFalse(dialog[0].isShowing());
            });
        } finally { dismiss(dialog[0]); host.close(); }
    }

    private static ActivityScenario<MainActivity> host() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            DesignUi.Screen screen = DesignUi.screen(activity);
            DesignUi.add(screen.content, DesignUi.text(activity, "디자인 검증 · 합성 음식만 표시", 20, DesignUi.INK, true), 20);
        });
        return host;
    }

    private static Context fontContext(MainActivity activity, float fontScale) {
        if (fontScale == 1f) return activity;
        Configuration configuration = new Configuration(activity.getResources().getConfiguration());
        configuration.fontScale = fontScale;
        ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme());
        context.applyOverrideConfiguration(configuration);
        return context;
    }

    private static void narrow(BottomSheetDialog dialog, Context context) {
        dialog.getWindow().setLayout(DesignUi.dp(context, 320), ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static JsonObject food(int index) {
        JsonObject food = new JsonObject();
        food.addProperty("id", index + 1); food.addProperty("name", NAME);
        food.addProperty("baseAmount", 100 + index); food.addProperty("baseUnit", "g");
        food.addProperty("servingWeight", 150 + index);
        food.addProperty("calories", "230.50"); food.addProperty("carbohydrate", "24.25");
        food.addProperty("protein", 10 + index); food.addProperty("fat", "8.75");
        food.addProperty("sourceBaseUnit", "ml"); food.addProperty("unitCorrected", true);
        return food;
    }

    private static void assertNoCorrectionNotice(TextView text) {
        String visible = text.getText().toString();
        assertFalse("Unit policy details must not be displayed", visible.contains("보정"));
        assertFalse("Unit policy transitions must not be displayed", visible.contains("ml → g"));
    }

    private static void assertTextFits(TextView text) {
        if (text.getText().length() == 0) return;
        Layout layout = text.getLayout();
        assertNotNull("Text must be laid out", layout);
        int contentWidth = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        assertTrue("The final line must contain the end of the complete text", layout.getLineEnd(layout.getLineCount() - 1) >= text.getText().length());
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals("No ellipsis is allowed", 0, layout.getEllipsisCount(line));
            // getLineWidth includes a word-break's trailing spaces outside the painted text.
            assertTrue("Visible text must fit: line=" + line + ", width=" + layout.getLineMax(line)
                    + ", allocated=" + contentWidth + ", text=" + text.getText(), layout.getLineMax(line) <= contentWidth + 1);
        }
        assertTrue("All text lines must fit their allocated height", layout.getHeight()
                <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }

    private static void assertFullyVisible(View view) {
        Rect visible = new Rect();
        assertTrue(view.getGlobalVisibleRect(visible));
        assertEquals("The complete row/button width must be visible", view.getWidth(), visible.width());
        assertEquals("The complete row/button height must be visible", view.getHeight(), visible.height());
    }

    private static ScrollView scroll(View root) {
        if (root instanceof ScrollView) return (ScrollView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) { ScrollView found = scroll(group.getChildAt(i)); if (found != null) return found; }
        }
        return null;
    }

    private static List<TextView> textViews(View root) {
        List<TextView> result = new ArrayList<>();
        if (root instanceof TextView) result.add((TextView) root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) result.addAll(textViews(group.getChildAt(i)));
        }
        return result;
    }

    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static void dismiss(BottomSheetDialog dialog) {
        if (dialog != null) InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> { if (dialog.isShowing()) dialog.dismiss(); });
    }

    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("foodLayoutScreenshots"))) return;
        idle();
        // Main-thread idle does not guarantee that SurfaceFlinger has presented a scrolled frame.
        SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File directory = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir("food-layout-synthetic");
        assertNotNull(directory);
        try (FileOutputStream out = new FileOutputStream(new File(directory, name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); }
        finally { bitmap.recycle(); }
    }
}
