package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.IntConsumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Same-date paired bars share a zero-based calorie axis. Burn is recorded exercise, not TDEE. */
public final class CalorieComparisonChartView extends View {
    public static final String TAG = "stats-calorie-comparison-chart";
    public static final int INTAKE = BLUE, BURNED = 0xFF528F87;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M/d", Locale.KOREAN);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int touchSlop;
    private double[] intake = new double[0], burned = new double[0];
    private String[] dates = new String[0], axisLabels = new String[0];
    private int[] labeledDays = new int[0];
    private String emptyLabel = "미확인";
    private float left, right, top, bottom, labelSize, axisSize, unitBaseline, step, barWidth, barGap;
    private float downX, downY;
    private double axisMaximum;
    private int selectedDay = -1;
    private IntConsumer selected;

    public CalorieComparisonChartView(Context context) { this(context, null); }
    public CalorieComparisonChartView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public CalorieComparisonChartView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style); setTag(TAG);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES); setClickable(true); setFocusable(true);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        paint.setStrokeCap(Paint.Cap.ROUND);
        setData(null, null, null);
    }

    public void setData(LocalDate firstDate, double[] food, double[] exercise) {
        if (firstDate == null || food == null || exercise == null || food.length != exercise.length
                || food.length == 0 || food.length > 366 || firstDate.isAfter(LocalDate.MAX.minusDays(food.length - 1L))) {
            intake = burned = new double[0]; dates = new String[0];
        } else {
            intake = food.clone(); burned = exercise.clone(); dates = new String[food.length];
            for (int i = 0; i < food.length; i++) {
                if (!valid(intake[i])) intake[i] = Double.NaN;
                if (!valid(burned[i])) burned[i] = Double.NaN;
                dates[i] = firstDate.plusDays(i).format(DATE);
            }
        }
        selectedDay = intake.length - 1;
        rebuild(); updateDescription(); requestLayout(); invalidate();
        if (selected != null && selectedDay >= 0) selected.accept(selectedDay);
    }

    public void setOnDaySelected(IntConsumer listener) { selected = listener; }
    public int selectedDay() { return selectedDay; }
    public void selectDay(int index) {
        if (index < 0 || index >= intake.length) return;
        selectedDay = index; updateDescription(); invalidate();
        if (selected != null) selected.accept(index);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float fontScale = getResources().getConfiguration().fontScale;
        setMeasuredDimension(resolveSize(dp(getContext(), 280), widthSpec),
                resolveSize(dp(getContext(), 210 + Math.max(0, fontScale - 1) * 36), heightSpec));
    }
    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) { super.onSizeChanged(w, h, oldw, oldh); rebuild(); }

    private void rebuild() {
        labelSize = 10 * getResources().getDisplayMetrics().scaledDensity;
        axisSize = 10 * getResources().getDisplayMetrics().scaledDensity;
        double maximum = 0; int known = 0;
        for (double value : intake) if (valid(value)) { maximum = Math.max(maximum, value); known++; }
        for (double value : burned) if (valid(value)) { maximum = Math.max(maximum, value); known++; }
        // A partial zero series is not a confirmed zero for the whole requested period.
        boolean complete = intake.length > 0 && known == intake.length * 2;
        emptyLabel = maximum > 0 ? "" : complete ? "0 kcal" : "미확인";
        // Keep integer kcal tick labels truthful even when the largest record is only 1 kcal.
        axisMaximum = maximum == 0 ? 1000 : Math.max(2, Math.ceil(maximum / niceStep(maximum)) * niceStep(maximum));
        axisLabels = new String[]{"0", axisNumber(axisMaximum / 2), axisNumber(axisMaximum)};
        paint.setTextSize(axisSize); float labelWidth = 0;
        for (String value : axisLabels) labelWidth = Math.max(labelWidth, paint.measureText(value));
        left = getPaddingLeft() + labelWidth + dp(getContext(), 9);
        right = getWidth() - getPaddingRight() - dp(getContext(), 6);
        float axisTextHeight = paint.descent() - paint.ascent();
        unitBaseline = getPaddingTop() - paint.ascent();
        // Give the unit its own row so large text cannot collide with the maximum tick.
        top = getPaddingTop() + axisTextHeight * 1.5f + dp(getContext(), 12);
        bottom = getHeight() - getPaddingBottom() - labelSize * 1.6f - dp(getContext(), 9);
        step = intake.length == 0 ? 0 : Math.max(0, right - left) / intake.length;
        barGap = Math.min(dp(getContext(), 2), step * .10f);
        barWidth = Math.min(dp(getContext(), 12), Math.max(0, (step * .74f - barGap) / 2));
        paint.setTextSize(labelSize); float dateWidth = 0;
        for (String date : dates) dateWidth = Math.max(dateWidth, paint.measureText(date));
        int labels = intake.length >= 20 && right - left >= 4 * (dateWidth + dp(getContext(), 12)) ? 5 : 3;
        if (intake.length < 3) labels = intake.length;
        labeledDays = new int[labels];
        for (int i = 0; i < labels; i++) labeledDays[i] = labels == 1 ? 0 : Math.round(i * (intake.length - 1f) / (labels - 1));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas); if (right <= left || bottom <= top) return;
        paint.setStyle(Paint.Style.FILL);
        if (selectedDay >= 0) {
            paint.setColor(SOFT); float x = left + selectedDay * step;
            canvas.drawRoundRect(x + step * .06f, top, x + step * .94f, bottom, dp(getContext(), 3), dp(getContext(), 3), paint);
        }
        paint.setTextSize(axisSize);
        for (int tick = 0; tick < 3; tick++) {
            float y = bottom - (bottom - top) * tick / 2f;
            paint.setColor(LINE); paint.setStrokeWidth(dp(getContext(), 1)); canvas.drawLine(left, y, right, y, paint);
            paint.setColor(MUTED); paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(axisLabels[tick], left - dp(getContext(), 7), y - (paint.ascent() + paint.descent()) / 2, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT); paint.setColor(MUTED);
        canvas.drawText("kcal", getPaddingLeft(), unitBaseline, paint);
        for (int day = 0; day < intake.length; day++) {
            float center = left + (day + .5f) * step;
            drawBar(canvas, intake[day], center - barGap / 2 - barWidth, INTAKE);
            drawBar(canvas, burned[day], center + barGap / 2, BURNED);
        }
        paint.setTextSize(labelSize); paint.setColor(MUTED); paint.setTextAlign(Paint.Align.CENTER);
        for (int index : labeledDays) {
            float x = left + (index + .5f) * step;
            float half = paint.measureText(dates[index]) / 2;
            x = Math.max(left + half, Math.min(right - half, x));
            canvas.drawText(dates[index], x, getHeight() - getPaddingBottom() - dp(getContext(), 3), paint);
        }
        if (!emptyLabel.isEmpty()) {
            paint.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
            paint.setColor(MUTED); paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(emptyLabel, (left + right) / 2, (top + bottom) / 2, paint);
        }
    }

    private void drawBar(Canvas canvas, double value, float x, int color) {
        if (!valid(value)) return;
        paint.setColor(color); paint.setStyle(Paint.Style.FILL);
        if (value == 0) { paint.setStrokeWidth(dp(getContext(), 1)); canvas.drawLine(x, bottom, x + barWidth, bottom, paint); return; }
        float y = bottom - (float) (value / axisMaximum) * (bottom - top);
        float corner = Math.min(barWidth / 2, dp(getContext(), 3));
        canvas.drawRoundRect(x, y, x + barWidth, bottom, corner, corner, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (intake.length == 0) return super.onTouchEvent(event);
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = event.getX(); downY = event.getY(); return true; }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (Math.abs(event.getX() - downX) <= touchSlop && Math.abs(event.getY() - downY) <= touchSlop
                    && event.getX() >= left && event.getX() <= right && event.getY() >= top && event.getY() <= bottom) {
                selectedDay = Math.min(intake.length - 1, (int) ((event.getX() - left) / step));
                updateDescription(); invalidate(); performClick();
            } return true;
        }
        return event.getActionMasked() != MotionEvent.ACTION_CANCEL;
    }
    @Override public boolean performClick() { super.performClick(); if (selected != null && selectedDay >= 0) selected.accept(selectedDay); return true; }
    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && selectedDay > 0) { selectDay(selectedDay - 1); return true; }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && selectedDay < intake.length - 1) { selectDay(selectedDay + 1); return true; }
        return super.onKeyDown(keyCode, event);
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (selectedDay > 0) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, "이전 날짜"));
        if (selectedDay < intake.length - 1) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, "다음 날짜"));
    }
    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && selectedDay > 0) { selectDay(selectedDay - 1); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && selectedDay < intake.length - 1) { selectDay(selectedDay + 1); return true; }
        return super.performAccessibilityAction(action, arguments);
    }
    private void updateDescription() {
        StringBuilder description = new StringBuilder("섭취와 운동 소모 칼로리 비교. 같은 날짜와 같은 눈금의 막대입니다.");
        for (int i = 0; i < dates.length; i++) description.append(' ').append(dates[i]).append(" 섭취 ")
                .append(valid(intake[i]) ? number(intake[i]) + " kcal" : "미확인").append(", 운동 소모 ")
                .append(valid(burned[i]) ? number(burned[i]) + " kcal" : "미확인").append('.');
        if (dates.length == 0) description.append(" 칼로리 미확인.");
        else description.append(" 선택 날짜 ").append(dates[selectedDay]).append('.');
        setContentDescription(description.toString());
    }
    private static boolean valid(double value) { return Double.isFinite(value) && value >= 0 && value <= Integer.MAX_VALUE; }
    private static String number(double value) { return String.format(Locale.KOREA, "%,.0f", value); }
    private static String axisNumber(double value) { return String.format(Locale.KOREA, value == Math.rint(value) ? "%,.0f" : "%,.1f", value); }
    private static double niceStep(double maximum) { return Math.pow(10, Math.floor(Math.log10(maximum))) / 2; }
}
