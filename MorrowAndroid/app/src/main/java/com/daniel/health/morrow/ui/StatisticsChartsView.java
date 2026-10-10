package com.daniel.health.morrow.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.StatisticsChartData;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Production statistics cards, independent of session/requests and backed by measured values. */
public final class StatisticsChartsView extends LinearLayout {
    public static final String TAG = "stats-charts";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN);
    private static final DateTimeFormatter YEAR_DAY = DateTimeFormatter.ofPattern("yyyy.M.d", Locale.KOREAN);

    public StatisticsChartsView(Context context) { this(context, null); }
    public StatisticsChartsView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public StatisticsChartsView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style); setTag(TAG); setOrientation(VERTICAL);
    }

    public void update(StatisticsChartData data) {
        removeAllViews();
        if (data == null) { add(this, text(getContext(), "통계 기록을 확인하지 못했어요.", 13, MUTED, false), 0); return; }
        Context context = getContext();
        DateTimeFormatter rangeDate = data.start.getYear() == data.end.getYear() ? DAY : YEAR_DAY;
        String range = data.start.format(rangeDate) + " – " + data.end.format(rangeDate);
        LinearLayout weight = card(context, "stats-weight-card");
        add(weight, text(context, "체중 변화", 15, INK, true), 0);
        add(weight, text(context, range, 11, MUTED, false), 5);
        if (data.weightCount() > 0) {
            TextView latest = text(context, decimal(data.lastWeight()) + " kg", 25, INK, true);
            latest.setTag("stats-weight-latest"); add(weight, latest, 12);
            add(weight, text(context, "마지막 기록 " + data.lastWeightDate().format(DAY), 11, MUTED, false), 5);
            if (data.weightCount() > 1) {
                double change = data.weightChange();
                String sign = change > 0 ? "+" : change < 0 ? "−" : "";
                add(weight, text(context, "처음 기록 대비 " + sign + decimal(Math.abs(change)) + " kg", 12, MUTED, false), 7);
            }
        }
        SmoothWeightChartView curve = new SmoothWeightChartView(context); curve.setData(data.start, data.weights());
        add(weight, curve, 12);
        add(weight, text(context, "점은 실제 체중 기록입니다. 빈 날짜는 앞뒤 기록을 연결합니다.", 11, MUTED, false), 6);
        add(this, weight, 0);

        LinearLayout calories = card(context, "stats-calorie-card");
        add(calories, text(context, "섭취 · 운동 소모", 15, INK, true), 0);
        add(calories, text(context, range, 11, MUTED, false), 5);
        LinearLayout totals = row(context);
        totals.addView(total(context, "총 섭취", data.intakeTotal(), "stats-intake-total"), new LayoutParams(0, -2, 1));
        LayoutParams burnParams = new LayoutParams(0, -2, 1); burnParams.leftMargin = dp(context, 12);
        totals.addView(total(context, "운동 소모", data.burnedTotal(), "stats-burned-total"), burnParams);
        add(calories, totals, 12);
        LinearLayout legend = row(context); legend.setTag("stats-calorie-legend");
        legend.addView(legendItem(context, "섭취", CalorieComparisonChartView.INTAKE));
        LayoutParams legendParams = new LayoutParams(-2, -2); legendParams.leftMargin = dp(context, 18);
        legend.addView(legendItem(context, "운동 소모", CalorieComparisonChartView.BURNED), legendParams);
        add(calories, legend, 12);
        double[] intake = data.intake(), burned = data.burned();
        TextView detail = text(context, "", 12, INK, false); detail.setTag("stats-calorie-day-detail");
        detail.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        detail.setBackground(round(context, BG, 12, 0));
        CalorieComparisonChartView bars = new CalorieComparisonChartView(context);
        bars.setOnDaySelected(index -> {
            String value = data.dateAt(index).format(DAY) + "\n섭취 " + calorie(intake[index]) + " · 운동 소모 " + calorie(burned[index]);
            detail.setText(value);
        });
        bars.setData(data.start, intake, burned); add(calories, bars, 10);
        add(calories, detail, 12);
        add(calories, text(context, "막대를 눌러 날짜별 수치를 확인하세요. 소모량은 기록한 운동 기준입니다.", 11, MUTED, false), 8);
        add(this, calories, 12);
    }

    private static LinearLayout card(Context context, String tag) {
        LinearLayout card = column(context); card.setTag(tag);
        int padding = dp(context, 18); card.setPadding(padding, padding, padding, padding);
        card.setBackground(round(context, WHITE, 20, LINE)); return card;
    }
    private static LinearLayout total(Context context, String title, Long value, String tag) {
        LinearLayout column = column(context); column.addView(text(context, title, 11, MUTED, false));
        TextView number = text(context, value == null ? "합계 미확인" : String.format(Locale.KOREA, "%,d kcal", value), 18, INK, true);
        number.setTag(tag); add(column, number, 6); return column;
    }
    private static LinearLayout legendItem(Context context, String label, int color) {
        LinearLayout item = row(context);
        View mark = new View(context); mark.setBackground(round(context, color, 2, 0));
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(mark, new LayoutParams(dp(context, 10), dp(context, 5)));
        TextView name = text(context, label, 11, MUTED, false);
        LayoutParams labelParams = new LayoutParams(-2, -2); labelParams.leftMargin = dp(context, 6); item.addView(name, labelParams); return item;
    }
    private static String calorie(double value) { return Double.isFinite(value) ? String.format(Locale.KOREA, "%,.0f kcal", value) : "미확인"; }
    private static String decimal(double value) { return new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.KOREA)).format(value); }
}
