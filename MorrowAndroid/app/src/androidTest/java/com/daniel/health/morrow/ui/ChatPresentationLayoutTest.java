package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.R;
import com.daniel.health.morrow.data.ChatPresentation;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.File;
import java.io.FileOutputStream;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Disposable-package, synthetic facts only. No account, external provider, HTTP, or database. */
@RunWith(AndroidJUnit4.class)
public final class ChatPresentationLayoutTest {
    @Before public void requireDisposablePackage() {
        assertEquals("com.daniel.health.morrow.e2e", InstrumentationRegistry.getInstrumentation().getTargetContext().getPackageName());
    }
    @Test public void dailyUsesThreeHorizontalCellsAndSmallGoalLabels() {
        onUi(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, daily(), null); layout(view, context);
            LinearLayout macros = tagged(view, "chat-macros");
            assertEquals(LinearLayout.HORIZONTAL, macros.getOrientation()); assertEquals(3, macros.getChildCount());
            assertEquals(macros.getChildAt(0).getTop(), macros.getChildAt(1).getTop());
            assertTrue(macros.getChildAt(0).getLeft() < macros.getChildAt(1).getLeft());
            assertTrue(macros.getChildAt(1).getLeft() < macros.getChildAt(2).getLeft());
            TextView calories = tagged(view, "chat-calories"), target = tagged(view, "chat-calorie-target");
            assertTrue(target.getTextSize() < calories.getTextSize());
            assertTrue(allText(view).contains("2,000 kcal")); assertTrue(allText(view).contains("250 g"));
            assertTextFits(view);
            capture(view, "chat-presentation-daily-synthetic.png");
        });
    }
    @Test public void compactCardsRemainReadableAt320DpWithLargeFonts() {
        onUi(() -> {
            Context context = context(1.8f);
            for (JsonObject payload : new JsonObject[]{daily(), meals(false), trend()}) {
                ChatPresentationView view = view(context, payload, unused -> {}); layout(view, context);
                assertTrue(view.getMeasuredHeight() > 0); assertTextFits(view);
                LinearLayout macros = view.findViewWithTag("chat-macros");
                if (macros != null) assertEquals(LinearLayout.HORIZONTAL, macros.getOrientation());
            }
        });
    }
    @Test public void mealCardsSwipeAndRecordOnlyAfterExplicitClick() {
        onUi(() -> {
            Context context = context(1f); AtomicInteger calls = new AtomicInteger();
            ChatPresentationView view = view(context, meals(false), meal -> { assertEquals(43, meal.foodMasterId); calls.incrementAndGet(); });
            layout(view, context); SwipeCardDeck deck = tagged(view, "chat-meal-deck");
            assertEquals(2, deck.count()); assertEquals(0, calls.get());
            capture(view, "chat-presentation-meals-synthetic.png");
            assertEquals(0, deck.selectedIndex()); ((TextView)tagged(view, "chat-meal-next")).performClick(); layout(view, context);
            assertEquals(1, deck.selectedIndex()); assertEquals("2 / 2", ((TextView)tagged(view, "chat-meal-count")).getText().toString());
            assertFalse(tagged(view, "chat-meal-next").isEnabled());
            tagged(view, "chat-record-meal").performClick(); assertEquals(1, calls.get());
            assertTrue(allText(view).contains("두 번째 식사"));
            tagged(view, "chat-meal-previous").performClick(); assertEquals(0, deck.selectedIndex());
        });
    }
    @Test public void unknownPriorIntakeStillShowsKnownMealWithoutInventedTotal() {
        onUi(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, meals(true), unused -> {}); layout(view, context);
            String text = allText(view);
            assertTrue(text.contains("식사 후 총 섭취량 미확인"));
            assertTrue(text.contains("기존 섭취가 미확인")); assertFalse(text.contains("식사 후 총 500"));
            View bar = tagged(view, "chat-calorie-bar"); Bitmap bitmap = snapshot(bar);
            try {
                assertNotEquals("Known meal still needs a visible portion segment", NutrientBarView.TRACK_COLOR,
                        bitmap.getPixel(bitmap.getWidth() / 8, bitmap.getHeight() / 2));
                assertEquals("Do not imply a whole-day total", NutrientBarView.TRACK_COLOR,
                        bitmap.getPixel(bitmap.getWidth() * 3 / 4, bitmap.getHeight() / 2));
            } finally { bitmap.recycle(); }
        });
    }
    @Test public void projectedPortionBarUsesTwoTonesWithoutHidingOverGoalValue() {
        onUi(() -> {
            Context context = context(1f); JsonObject payload = meals(false);
            first(payload).getAsJsonObject("consumed").addProperty("calories", 1900);
            ChatPresentationView view = view(context, payload, null); layout(view, context);
            assertTrue(allText(view).contains("식사 후 예상")); assertTrue(allText(view).contains("2,400 kcal"));
            View bar = tagged(view, "chat-calorie-bar"); Bitmap bitmap = snapshot(bar);
            try {
                assertEquals(DesignUi.BLUE, bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
                assertNotEquals(DesignUi.BLUE, bitmap.getPixel(bitmap.getWidth() * 97 / 100, bitmap.getHeight() / 2));
                assertNotEquals(NutrientBarView.TRACK_COLOR, bitmap.getPixel(bitmap.getWidth() * 97 / 100, bitmap.getHeight() / 2));
            } finally { bitmap.recycle(); }
        });
    }
    @Test public void trendSelectorChangesNutritionAndDayDetailsDistinguishMissingFromZero() {
        onUi(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, trend(), null); layout(view, context);
            ChatTrendChartView chart = tagged(view, ChatTrendChartView.TAG);
            capture(view, "chat-presentation-trend-synthetic.png");
            assertTrue(chart.getContentDescription().toString().contains("2026-10-08 미확인"));
            chart.selectDay(1); assertTrue(((TextView)tagged(view, "chat-trend-details")).getText().toString().contains("식사 미확인"));
            chart.selectDay(2); assertTrue(((TextView)tagged(view, "chat-trend-details")).getText().toString().contains("0 kcal"));
            DesignUi.SegmentControl selector = tagged(view, "chat-trend-selector"); selector.getChildAt(2).performClick();
            assertEquals(2, chart.nutrient()); assertTrue(chart.getContentDescription().toString().contains("단백질 기록 그래프"));
            assertTrue(allText(view).contains("단백질 섭취")); assertTrue(((TextView)tagged(view, "chat-trend-details")).getText().toString().contains("0 g"));
            assertTextFits(view);
        });
    }
    @Test public void unsupportedPayloadAddsNothingAndLegacyTextRendererStillWorks() {
        onUi(() -> {
            Context context = context(1f); JsonObject payload = daily(); payload.addProperty("version", 20);
            ChatPresentationView view = view(context, payload, null); assertEquals(0, view.getChildCount());
            CoachAnswerView answer = new CoachAnswerView(context, "기존 대화를 그대로 읽을 수 있어요."); layout(answer, context);
            assertTrue(allText(answer).contains("기존 대화를 그대로"));
        });
    }
    private static ChatPresentationView view(Context context, JsonObject payload, java.util.function.Consumer<ChatPresentation.Meal> action) {
        return new ChatPresentationView(context, ChatPresentation.parse(payload), action);
    }
    private static Context context(float scale) {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
        Configuration configuration = new Configuration(target.getResources().getConfiguration()); configuration.fontScale = scale;
        context.applyOverrideConfiguration(configuration); return context;
    }
    private static void onUi(Runnable work) { InstrumentationRegistry.getInstrumentation().runOnMainSync(work); }
    private static void layout(View view, Context context) {
        int width = DesignUi.dp(context, 272); // A 320dp screen with the production 24dp side margins.
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }
    private static Bitmap snapshot(View view) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE); view.draw(new Canvas(bitmap)); return bitmap;
    }
    private static void capture(View view, String name) {
        Bitmap bitmap = snapshot(view);
        File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        try (FileOutputStream output = new FileOutputStream(new File(cache, name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (java.io.IOException error) { throw new AssertionError("Cannot save synthetic UI preview", error); }
        finally { bitmap.recycle(); }
    }
    @SuppressWarnings("unchecked") private static <T extends View> T tagged(View view, String tag) {
        View found = view.findViewWithTag(tag); assertNotNull("Missing production element: " + tag, found); return (T)found;
    }
    private static String allText(View view) {
        StringBuilder text = new StringBuilder(); if (view instanceof TextView) text.append(((TextView)view).getText());
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) text.append(' ').append(allText(((ViewGroup)view).getChildAt(i)));
        return text.toString();
    }
    private static void assertTextFits(View view) {
        if (view instanceof TextView) {
            TextView text = (TextView)view; Layout layout = text.getLayout();
            if (layout != null) for (int i = 0; i < layout.getLineCount(); i++)
                assertTrue("Overflow: " + text.getText(), layout.getLineWidth(i) <= layout.getWidth() + 2);
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup)view).getChildCount(); i++) assertTextFits(((ViewGroup)view).getChildAt(i));
    }
    private static JsonObject daily() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":[{\"type\":\"NUTRIENT_PROGRESS\",\"title\":\"섭취 기록\",\"startDate\":\"2026-10-09\",\"endDate\":\"2026-10-09\",\"consumed\":{\"calories\":1200,\"carbohydrate\":125,\"protein\":60,\"fat\":35},\"targets\":{\"calories\":2000,\"carbohydrate\":250,\"protein\":100,\"fat\":66.7}}]}").getAsJsonObject();
    }
    private static JsonObject meals(boolean unknown) {
        JsonObject reply = daily(); JsonObject block = first(reply); block.addProperty("type", "MEAL_OPTIONS");
        if (unknown) block.add("consumed", new JsonObject());
        JsonArray rows = new JsonArray();
        for (int i = 0; i < 2; i++) rows.add(JsonParser.parseString("{\"foodMasterId\":" + (42 + i)
                + ",\"name\":\"" + (i == 0 ? "검증된 첫 번째 식사" : "두 번째 식사")
                + "\",\"amount\":180,\"unit\":\"g\",\"nutrition\":{\"calories\":500,\"carbohydrate\":45,\"protein\":28,\"fat\":null},\"reason\":\"기록된 단백질 섭취량을 참고한 식사 후보입니다.\",\"sourceLabel\":\"확인된 영양 자료\"}"));
        block.add("meals", rows); return reply;
    }
    private static JsonObject trend() {
        JsonObject reply = daily(); JsonObject block = first(reply); block.addProperty("type", "ENERGY_TREND"); block.addProperty("startDate", "2026-10-07");
        block.add("points", JsonParser.parseString("[{\"date\":\"2026-10-07\",\"consumedCalories\":1600,\"burnedCalories\":300,\"carbohydrate\":180,\"protein\":80,\"fat\":40,\"foodRecorded\":true,\"exerciseRecorded\":true},{\"date\":\"2026-10-09\",\"consumedCalories\":0,\"burnedCalories\":0,\"carbohydrate\":0,\"protein\":0,\"fat\":0,\"foodRecorded\":true,\"exerciseRecorded\":true}]")); return reply;
    }
    private static JsonObject first(JsonObject reply) { return reply.getAsJsonArray("blocks").get(0).getAsJsonObject(); }
}
