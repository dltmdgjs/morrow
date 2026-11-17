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
import androidx.core.view.ViewCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.R;
import com.daniel.health.morrow.data.ChatPresentation;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Detached views with synthetic records only; never starts an account, provider or location flow. */
@RunWith(AndroidJUnit4.class)
public final class RecordInsightLayoutTest {
    @Before public void requireDisposableBuild() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }

    @Test public void conciseCardShowsOneCoverageAndActionWithAllCalculationDetailsInitiallyHidden() {
        main(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, payload()); layout(view, context);
            assertNotNull(view.findViewWithTag("chat-insight-headline"));
            assertEquals("식사 2/7일 · 운동 1/7일", text(view, "chat-insight-coverage"));
            assertEquals(2, ((LinearLayout) tagged(view, "chat-insight-evidence")).getChildCount());
            assertNotNull(view.findViewWithTag("chat-insight-next-step"));
            assertFalse(view.isInsightDetailsExpanded());
            assertEquals(View.GONE, tagged(view, "chat-insight-details").getVisibility());
            assertEquals("접힘", ViewCompat.getStateDescription(tagged(view, "chat-insight-details-toggle")));
            String visible = visibleText(view);
            assertEquals(1, occurrences(visible, "식사 2/7일 · 운동 1/7일"));
            assertFalse(visible.contains("기록된 식사만 합산했어요."));
            assertFalse(visible.contains("443 kcal"));
            assertTextFits(view); capture(view, "record-insight-collapsed-synthetic.png");
        });
    }

    @Test public void toggleShowsChartsAndNotesWithoutTurningUnrecordedDatesIntoZero() {
        main(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, payload()); layout(view, context);
            AtomicInteger changes = new AtomicInteger(); view.setInsightDetailsListener(expanded -> changes.incrementAndGet());
            tagged(view, "chat-insight-details-toggle").performClick(); layout(view, context);
            assertTrue(view.isInsightDetailsExpanded()); assertEquals(1, changes.get());
            assertEquals("펼쳐짐", ViewCompat.getStateDescription(tagged(view, "chat-insight-details-toggle")));
            assertTrue(visibleText(view).contains("기록된 식사만 합산했어요."));
            ChatTrendChartView chart = (ChatTrendChartView) tagged(view, ChatTrendChartView.TAG);
            assertTrue(chart.getContentDescription().toString().contains("2026-10-25 미확인"));
            assertTextFits(view); capture(view, "record-insight-expanded-synthetic.png");
            tagged(view, "chat-insight-details-toggle").performClick(); layout(view, context);
            assertFalse(view.isInsightDetailsExpanded()); assertEquals(2, changes.get());
            assertFalse(visibleText(view).contains("기록된 식사만 합산했어요."));
        });
    }

    @Test public void restoredExpansionDoesNotDispatchAnotherUserActionAndRemainsAccessible() {
        main(() -> {
            Context context = context(1f); AtomicInteger changes = new AtomicInteger();
            ChatPresentationView view = view(context, payload()); view.setInsightDetailsListener(expanded -> changes.incrementAndGet());
            view.setInsightDetailsExpanded(true); layout(view, context);
            assertTrue(view.isInsightDetailsExpanded()); assertEquals(0, changes.get());
            assertEquals("수치·계산 접기", text(view, "chat-insight-details-toggle"));
            assertTrue(tagged(view, "chat-insight-details-toggle").isFocusable());
            tagged(view, "chat-insight-details-toggle").performClick(); assertEquals(1, changes.get());
        });
    }

    @Test public void narrowLargeTextRemainsReadableBothCollapsedAndExpanded() {
        main(() -> {
            Context context = context(1.8f); ChatPresentationView view = view(context, payload()); layout(view, context);
            assertTextFits(view); capture(view, "record-insight-large-font-synthetic.png");
            view.setInsightDetailsExpanded(true); layout(view, context); assertTextFits(view);
            assertEquals("식사 2/7일 · 운동 1/7일", text(view, "chat-insight-coverage"));
        });
    }

    @Test public void malformedInsightKeepsLegacyGraphsOutsideTheAnalysisToggle() {
        main(() -> {
            Context context = context(1f); JsonObject source = payload();
            source.getAsJsonArray("blocks").get(0).getAsJsonObject().getAsJsonObject("insight").addProperty("foodRecordedDays", -1);
            ChatPresentation parsed = ChatPresentation.parse(source); assertFalse(parsed.hasRecordInsight());
            ChatPresentationView view = new ChatPresentationView(context, parsed, null); layout(view, context);
            assertNull(view.findViewWithTag("chat-block-RECORD_INSIGHT"));
            assertNull(view.findViewWithTag("chat-insight-details-toggle"));
            assertNotNull(view.findViewWithTag("chat-block-ENERGY_TREND"));
            assertEquals(View.VISIBLE, tagged(view, "chat-block-ENERGY_TREND").getVisibility());
        });
    }

    @Test public void monthlyEvidenceShowsSeparateWeightFoodAndExerciseCardsWithoutDuplicatedParagraphs() {
        main(() -> {
            Context context = context(1f); ChatPresentationView view = view(context, monthlyPayload()); layout(view, context);
            assertEquals(3, ((LinearLayout) tagged(view, "chat-insight-evidence")).getChildCount());
            assertEquals("체중 변화", text(view, "chat-insight-evidence-card-0-title"));
            assertEquals("63.4 → 62.2 kg", text(view, "chat-insight-evidence-card-0-value"));
            assertEquals("기록일 평균 섭취", text(view, "chat-insight-evidence-card-1-title"));
            assertEquals("1689.2 kcal", text(view, "chat-insight-evidence-card-1-value"));
            assertEquals("식사 13일 기록 · 기록한 날 기준 평균", text(view, "chat-insight-evidence-card-1-detail-0"));
            assertEquals("운동 기록", text(view, "chat-insight-evidence-card-2-title"));
            assertEquals("390분", text(view, "chat-insight-evidence-card-2-value"));
            assertEquals("운동 11일 기록", text(view, "chat-insight-evidence-card-2-detail-0"));
            assertEquals("기록 소모량 2019 kcal", text(view, "chat-insight-evidence-card-2-detail-1"));
            String visible = visibleText(view);
            assertEquals(1, occurrences(visible, "내 기록에서 확인한 근거"));
            assertEquals(1, occurrences(visible, "1689.2 kcal"));
            assertFalse(visible.contains("기간 내 기록일 기준:"));
            assertFalse(visible.contains("체중 11/1 63.4 → 11/13 62.2 kg"));
            assertNotNull(tagged(view, "chat-insight-next-step"));
            assertTextFits(view); capture(view, "record-insight-evidence-cards-synthetic.png");
        });
    }

    @Test public void structuredEvidenceWrapsAtLargeFontWithoutClippingOrDroppingValues() {
        main(() -> {
            Context context = context(1.8f); ChatPresentationView view = view(context, monthlyPayload()); layout(view, context);
            assertTextFits(view);
            assertEquals("63.4 → 62.2 kg", text(view, "chat-insight-evidence-card-0-value"));
            assertEquals("단백질 평균 76.5 g", text(view, "chat-insight-evidence-card-1-detail-1"));
            assertEquals("현재 하루 섭취 목표 1780 kcal", text(view, "chat-insight-evidence-card-1-detail-2"));
            assertEquals("기록 소모량 2019 kcal", text(view, "chat-insight-evidence-card-2-detail-1"));
            capture(view, "record-insight-evidence-cards-large-font-synthetic.png");
            view.setInsightDetailsExpanded(true); layout(view, context); assertTextFits(view);
            assertTrue(visibleText(view).contains("기록된 식사만 합산했어요."));
        });
    }

    @Test public void invalidOptionalCardsAndLegacyHistoryKeepOriginalEvidenceReadable() {
        main(() -> {
            Context context = context(1f);
            for (String cards : new String[]{null, "[]", "[{\"category\":\"UNKNOWN\"}]"}) {
                JsonObject source = payload();
                if (cards != null) source.getAsJsonArray("blocks").get(0).getAsJsonObject().add("evidenceCards", JsonParser.parseString(cards));
                ChatPresentationView view = view(context, source); layout(view, context);
                assertNull(view.findViewWithTag("chat-insight-evidence-card-0"));
                assertTrue(visibleText(view).contains("24일에는 식사 4건이 기록돼 있어요."));
                assertTrue(visibleText(view).contains("24일에는 운동 65분이 기록돼 있어요."));
                assertNotNull(view.findViewWithTag("chat-insight-headline")); assertTextFits(view);
            }
        });
    }

    private static JsonObject monthlyPayload() {
        JsonObject source = payload(); source.getAsJsonArray("blocks").remove(1);
        JsonObject block = source.getAsJsonArray("blocks").get(0).getAsJsonObject();
        block.addProperty("title", "기록 분석");
        block.addProperty("startDate", "2026-11-01"); block.addProperty("endDate", "2026-11-13");
        JsonObject insight = block.getAsJsonObject("insight");
        insight.addProperty("headline", "체중은 줄고 현재 목표와의 차이도 더 좁아졌어요");
        insight.addProperty("meaning", "체중이 시작일보다 낮아졌고 목표 체중과의 간격도 줄었어요. 기록된 식사 평균 열량은 목표보다 낮았고 운동은 열한 날 기록됐어요.");
        insight.addProperty("nextStep", "다음 점심에는 비빔밥을 골라보세요.");
        insight.addProperty("totalDays", 13); insight.addProperty("foodRecordedDays", 13); insight.addProperty("exerciseRecordedDays", 11);
        insight.add("evidence", JsonParser.parseString("[\"체중 11/1 63.4 → 11/13 62.2 kg(-1.2 kg, 13일 측정) · 현재 목표 60 kg과 차이 3.4 → 2.2 kg.\","
                + "\"기간 내 기록일 기준: 식사 13일 평균 1689.2 kcal · 단백질 평균 76.5g(현재 하루 목표 1780 kcal) / 운동 11일 · 390분 · 기록 소모 2019 kcal.\"]"));
        block.add("evidenceCards", JsonParser.parseString("[{\"category\":\"WEIGHT\",\"title\":\"체중 변화\",\"value\":\"63.4 → 62.2 kg\","
                + "\"details\":[\"11/1~11/13 · 13일 측정\",\"-1.2 kg · 현재 목표 60 kg\",\"목표와의 차이 3.4 → 2.2 kg\"]},"
                + "{\"category\":\"FOOD\",\"title\":\"기록일 평균 섭취\",\"value\":\"1689.2 kcal\","
                + "\"details\":[\"식사 13일 기록 · 기록한 날 기준 평균\",\"단백질 평균 76.5 g\",\"현재 하루 섭취 목표 1780 kcal\"]},"
                + "{\"category\":\"EXERCISE\",\"title\":\"운동 기록\",\"value\":\"390분\","
                + "\"details\":[\"운동 11일 기록\",\"기록 소모량 2019 kcal\"]}]"));
        return source;
    }

    private static ChatPresentationView view(Context context, JsonObject payload) { return new ChatPresentationView(context, ChatPresentation.parse(payload), null); }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static Context context(float scale) {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
        Configuration config = new Configuration(target.getResources().getConfiguration()); config.fontScale = scale;
        context.applyOverrideConfiguration(config); return context;
    }
    private static void layout(View view, Context context) {
        int width = DesignUi.dp(context, 272);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }
    private static View tagged(View view, String tag) { View found = view.findViewWithTag(tag); assertNotNull(tag, found); return found; }
    private static String text(View view, String tag) { return ((TextView) tagged(view, tag)).getText().toString(); }
    private static String visibleText(View view) {
        if (view.getVisibility() != View.VISIBLE) return "";
        StringBuilder result = new StringBuilder(); if (view instanceof TextView) result.append(((TextView) view).getText());
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) result.append(' ').append(visibleText(((ViewGroup) view).getChildAt(i)));
        return result.toString();
    }
    private static int occurrences(String text, String phrase) { int result = 0, from = 0; while ((from = text.indexOf(phrase, from)) >= 0) { result++; from += phrase.length(); } return result; }
    private static void assertTextFits(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView) {
            TextView text = (TextView) view; Layout layout = text.getLayout();
            if (text.length() > 0) {
                assertNotNull(layout); assertEquals(text.length(), layout.getLineEnd(layout.getLineCount() - 1));
                int available = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals("No ellipsized insight", 0, layout.getEllipsisCount(line));
                    assertTrue("Visible text must fit: " + text.getText(), layout.getLineMax(line) <= available + 2);
                }
                assertTrue("Text must not be clipped vertically: " + text.getText(), layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 2);
            }
        }
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) assertTextFits(((ViewGroup) view).getChildAt(i));
    }
    private static void capture(View view, String name) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("recordInsightScreenshots"))) return;
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap); canvas.drawColor(DesignUi.BG); view.draw(canvas);
            File cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
            try (FileOutputStream output = new FileOutputStream(new File(cache, name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        } catch (java.io.IOException error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }
    private static JsonObject payload() {
        return JsonParser.parseString("{\"version\":1,\"blocks\":["
                + "{\"type\":\"RECORD_INSIGHT\",\"title\":\"이번 주 기록\",\"startDate\":\"2026-10-19\",\"endDate\":\"2026-10-25\","
                + "\"insight\":{\"headline\":\"기록이 있는 날부터 식사와 운동을 함께 살펴봤어요.\","
                + "\"meaning\":\"식사 기록이 이틀뿐이라 주간 섭취 부족을 단정하지 않았어요.\","
                + "\"evidence\":[\"24일에는 식사 4건이 기록돼 있어요.\",\"24일에는 운동 65분이 기록돼 있어요.\"],"
                + "\"nextStep\":\"다음 식사는 평소 먹었던 메뉴와 목표를 함께 비교해 골라보세요.\","
                + "\"totalDays\":7,\"foodRecordedDays\":2,\"exerciseRecordedDays\":1,"
                + "\"detailNotes\":[\"기록된 식사만 합산했어요.\",\"미기록일은 실제 섭취나 운동 여부를 뜻하지 않아요.\"]}},"
                + "{\"type\":\"ENERGY_TREND\",\"title\":\"기록 비교\",\"startDate\":\"2026-10-19\",\"endDate\":\"2026-10-25\","
                + "\"points\":[{\"date\":\"2026-10-23\",\"foodRecorded\":true,\"exerciseRecorded\":false,\"consumedCalories\":446},"
                + "{\"date\":\"2026-10-24\",\"foodRecorded\":true,\"exerciseRecorded\":true,\"consumedCalories\":1085,\"burnedCalories\":443},"
                + "{\"date\":\"2026-10-25\",\"foodRecorded\":false,\"exerciseRecorded\":false,\"consumedCalories\":0,\"burnedCalories\":0}]}]}").getAsJsonObject();
    }
}
