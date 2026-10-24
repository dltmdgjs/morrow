package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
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
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.MealRecordsView;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Shared component with synthetic records in the disposable package. No auth, HTTP, GPS or database access. */
@RunWith(AndroidJUnit4.class)
public final class MealRecordsLayoutTest {
    @Before public void requireIsolatedPackage() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }

    @Test public void homeShowsOnlySavedMealsInMealOrderAndKeepsEveryMenuWithinItsMealCard() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            Fixture[] fixture = {null};
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show(saved(), false); }); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; assertEquals(Arrays.asList("BREAKFAST", "DINNER", "SNACK", "UNKNOWN"), f.mealTypes());
                assertNull(f.find("meal-group-LUNCH"));
                assertEquals("522 kcal", f.text("meal-total-BREAKFAST"));
                assertEquals("335 kcal", f.text("meal-total-DINNER"));
                assertTrue(isDescendant(f.find("meal-record-1"), f.find("meal-group-BREAKFAST")));
                assertTrue(isDescendant(f.find("meal-record-2"), f.find("meal-group-BREAKFAST")));
                assertTrue(order(f.find("meal-record-1")) < order(f.find("meal-record-2")));
                assertEquals("100 g", f.text("meal-record-amount-1"));
                assertEquals("250 ml", f.text("meal-record-amount-4"));
                assertEquals("김치볶음, 100 g · 106 kcal, 수정 또는 삭제", f.find("meal-record-1").getContentDescription());
                assertTrue(f.added.isEmpty()); assertTrue(f.edited.isEmpty());
            });
        }
    }

    @Test public void recordTabShowsEmptyMealAsOneCompactHeaderWithAnAddAction() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            Fixture[] fixture = {null};
            host.onActivity(activity -> { fixture[0] = new Fixture(activity, 1f); fixture[0].show(saved(), true); }); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; assertEquals(Arrays.asList("BREAKFAST", "LUNCH", "DINNER", "SNACK", "UNKNOWN"), f.mealTypes());
                LinearLayout empty = f.find("meal-group-LUNCH"); assertEquals(1, empty.getChildCount());
                assertEquals("미기록", f.text("meal-total-LUNCH"));
                assertTrue("Empty meals should not reserve an unused body", empty.getHeight() <= DesignUi.dp(empty.getContext(), 64));
                for (String type : new String[]{"BREAKFAST", "LUNCH", "DINNER", "SNACK"}) {
                    View add = f.find("meal-add-" + type); assertNotNull(add);
                    assertTrue(add.getWidth() >= DesignUi.dp(add.getContext(), 48));
                    assertTrue(add.getHeight() >= DesignUi.dp(add.getContext(), 48));
                    assertTrue(add.performClick());
                }
                assertEquals(Arrays.asList("BREAKFAST", "LUNCH", "DINNER", "SNACK"), f.added);
                assertNull(f.find("meal-add-UNKNOWN"));
                assertFalse(((ViewGroup) empty).getChildAt(0).isClickable());
            });
        }
    }

    @Test public void menuTapPassesTheExactRecordWithoutLettingTheHostMutateTheDisplayedSnapshot() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                Fixture f = new Fixture(activity, 1f); JsonArray source = saved(); f.show(source, false);
                source.get(1).getAsJsonObject().addProperty("foodName", "외부에서 바뀐 이름");
                assertTrue(f.find("meal-record-1").performClick());
                assertEquals(1L, f.edited.get(0).get("id").getAsLong());
                assertEquals("BREAKFAST", f.edited.get(0).get("mealType").getAsString());
                assertEquals("김치볶음", f.edited.get(0).get("foodName").getAsString());
                f.edited.get(0).addProperty("foodName", "콜백에서 바뀐 이름");
                assertTrue(f.find("meal-record-1").performClick());
                assertEquals("김치볶음", f.edited.get(1).get("foodName").getAsString());
                assertEquals("김치볶음", f.text("meal-record-name-1"));
            });
        }
    }

    @Test public void unknownCaloriesStayUnknownWhileLiteralZeroAndExactIntegralDecimalsRemainKnown() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                Fixture f = new Fixture(activity, 1f); JsonArray source = new JsonArray();
                JsonObject unknown = food(1, "BREAKFAST", "영양 미확인 음식", 100, "g", 0); unknown.add("calories", JsonNull.INSTANCE);
                source.add(unknown); source.add(food(2, "BREAKFAST", "칼로리가 있는 음식", 100, "g", 106));
                JsonObject zero = food(3, "LUNCH", "실제 영 칼로리", 250, "ml", 0); source.add(zero);
                JsonObject exact = food(4, "DINNER", "정수 소수표현", 100, "g", 0); exact.addProperty("calories", 106.0); source.add(exact);
                JsonObject fraction = food(5, "SNACK", "잘못된 소수 기록", 100, "g", 0); fraction.addProperty("calories", 106.5); source.add(fraction);
                f.show(source, true);
                assertEquals("— kcal", f.text("meal-total-BREAKFAST")); assertEquals("— kcal", f.text("meal-record-calories-1"));
                assertEquals("0 kcal", f.text("meal-total-LUNCH")); assertEquals("0 kcal", f.text("meal-record-calories-3"));
                assertEquals("106 kcal", f.text("meal-total-DINNER")); assertEquals("106 kcal", f.text("meal-record-calories-4"));
                assertEquals("— kcal", f.text("meal-total-SNACK")); assertEquals("— kcal", f.text("meal-record-calories-5"));
            });
        }
    }

    @Test public void updateRemovesOldRowsAndAnEmptyHomeDoesNotPretendThereAreFourRecordedMeals() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                Fixture f = new Fixture(activity, 1f); f.show(saved(), true); assertNotNull(f.find("meal-record-1"));
                f.show(new JsonArray(), false); assertEquals(0, f.view.getChildCount()); assertNull(f.find("meal-record-1"));
                f.show(null, true); assertEquals(Arrays.asList("BREAKFAST", "LUNCH", "DINNER", "SNACK"), f.mealTypes());
                assertEquals("미기록", f.text("meal-total-BREAKFAST")); assertTrue(f.edited.isEmpty());
            });
        }
    }

    @Test public void compactMenuNamesAndAmountsWrapWithoutOverlapAt320Dp() throws Exception {
        checkNarrowLayout(1f, "meal-groups-normal-synthetic.png");
    }

    @Test public void compactMenuNamesAndAmountsWrapWithoutTruncationAt320DpAndLargeFont() throws Exception {
        checkNarrowLayout(1.8f, "meal-groups-large-font-synthetic.png");
    }

    private static void checkNarrowLayout(float fontScale, String screenshot) throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            Fixture[] fixture = {null};
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, fontScale); JsonArray source = saved();
                source.get(1).getAsJsonObject().addProperty("foodName", "김치볶음과 구운 채소를 곁들인 긴 이름의 검증용 음식");
                fixture[0].show(source, true);
            }); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; assertEquals(DesignUi.dp(activity, 288), f.view.getWidth());
                assertTextFits(f.view);
                for (String id : new String[]{"1", "2", "3", "4", "5"}) {
                    View row = f.find("meal-record-" + id);
                    assertTrue(row.getHeight() >= DesignUi.dp(row.getContext(), 48));
                    LinearLayout line = (LinearLayout) row;
                    assertTrue("Menu copy must never overlap calories", line.getChildAt(0).getRight() <= line.getChildAt(1).getLeft());
                    assertTrue("Calories must never overlap the arrow", line.getChildAt(1).getRight() <= line.getChildAt(2).getLeft());
                }
                assertTrue(((TextView) f.find("meal-record-name-1")).getLineCount() > 1);
            }); captureIfRequested(screenshot);
        }
    }

    private static final class Fixture {
        final MealRecordsView view;
        final List<String> added = new ArrayList<>();
        final List<JsonObject> edited = new ArrayList<>();
        final MealRecordsView.Listener listener = new MealRecordsView.Listener() {
            @Override public void onAdd(String mealType) { added.add(mealType); }
            @Override public void onEdit(JsonObject record) { edited.add(record); }
        };
        Fixture(MainActivity activity, float fontScale) {
            DesignUi.Screen screen = DesignUi.screen(activity);
            screen.scroll.setLayoutParams(new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -1, Gravity.CENTER_HORIZONTAL));
            screen.content.setPadding(DesignUi.dp(activity, 16), DesignUi.dp(activity, 16), DesignUi.dp(activity, 16), DesignUi.dp(activity, 24));
            Context context = activity;
            if (fontScale != 1f) {
                Configuration enlarged = new Configuration(activity.getResources().getConfiguration()); enlarged.fontScale = fontScale;
                ContextThemeWrapper wrapped = new ContextThemeWrapper(activity, activity.getTheme()); wrapped.applyOverrideConfiguration(enlarged); context = wrapped;
            }
            view = new MealRecordsView(context); DesignUi.add(screen.content, view, 0);
        }
        void show(JsonArray foods, boolean showEmpty) { view.update(foods, showEmpty, listener); }
        @SuppressWarnings("unchecked") <T extends View> T find(String tag) { return (T) view.findViewWithTag(tag); }
        String text(String tag) { TextView text = find(tag); assertNotNull(tag, text); return text.getText().toString(); }
        List<String> mealTypes() {
            List<String> types = new ArrayList<>();
            for (int index = 0; index < view.getChildCount(); index++) types.add(view.getChildAt(index).getTag().toString().substring("meal-group-".length()));
            return types;
        }
    }

    private static JsonArray saved() {
        JsonArray foods = new JsonArray(); foods.add(food(3, "DINNER", "저녁 식사", 300, "g", 335));
        foods.add(food(1, "BREAKFAST", "김치볶음", 100, "g", 106)); foods.add(food(4, "SNACK", "우유", 250, "ml", 110));
        foods.add(food(2, "BREAKFAST", "국밥", 800, "g", 416)); foods.add(food(5, "LEGACY", "이전 기록", 10, "g", 20)); return foods;
    }
    private static JsonObject food(long id, String meal, String name, int amount, String unit, long calories) {
        JsonObject record = new JsonObject(); record.addProperty("id", id); record.addProperty("mealType", meal); record.addProperty("foodName", name);
        record.addProperty("amount", amount); record.addProperty("amountUnit", unit); record.addProperty("calories", calories); return record;
    }
    private static boolean isDescendant(View child, View ancestor) {
        for (View view = child; view != null; view = view.getParent() instanceof View ? (View) view.getParent() : null) if (view == ancestor) return true;
        return false;
    }
    private static int order(View view) { return ((ViewGroup) view.getParent()).indexOfChild(view); }
    private static void assertTextFits(View view) {
        if (view instanceof TextView && ((TextView) view).length() > 0) {
            TextView text = (TextView) view; Layout layout = text.getLayout(); assertNotNull("Text must be laid out: " + text.getText(), layout);
            int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
            assertTrue("All text must remain readable: " + text.getText(), layout.getLineEnd(layout.getLineCount() - 1) >= text.length());
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals("No ellipsis", 0, layout.getEllipsisCount(line));
                assertTrue("No horizontal clipping: " + text.getText(), layout.getLineMax(line) <= width + 1);
            }
            assertTrue("No vertical clipping", layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) assertTextFits(((ViewGroup) view).getChildAt(i));
    }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(100); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void captureIfRequested(String name) throws Exception {
        String requested = InstrumentationRegistry.getArguments().getString("mealGroupScreenshot", "");
        if (!"all".equals(requested) && !name.equals(requested)) return;
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(image);
        File file = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), name);
        try (FileOutputStream output = new FileOutputStream(file)) { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        image.recycle();
    }
}
