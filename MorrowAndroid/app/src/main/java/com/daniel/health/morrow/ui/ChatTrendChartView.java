package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import com.daniel.health.morrow.data.ChatPresentation.Block;
import com.daniel.health.morrow.data.ChatPresentation.Point;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.function.IntConsumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Dated, zero-based chart. Null has a gap; a recorded zero has a baseline marker. */
// Created only from a validated message snapshot; XML inflation cannot provide that data.
@SuppressLint("ViewConstructor")
public final class ChatTrendChartView extends View {
    public static final String TAG = "chat-energy-chart";
    public static final int BURNED = 0xFF538F88;
    private static final String[] LABELS = {"열량", "탄수화물", "단백질", "지방"};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int touchSlop;
    private final Block block;
    private final IntConsumer selected;
    private final DashPathEffect goalDash;
    private final double[][] values;
    private final double[] burned, axisMaximum = new double[4], goals = new double[4];
    private final String[][] axisLabels = new String[4][3];
    private final String[] dateLabels;
    private final int[] dateTicks;
    private int nutrient, day;
    private float left, right, top, bottom, step, downX, downY;
    private double maximum;

    public ChatTrendChartView(Context context, Block block, IntConsumer selected) {
        super(context); this.block = block; this.selected = selected;
        goalDash = new DashPathEffect(new float[]{dp(context, 4), dp(context, 3)}, 0);
        int count = block.points.size();
        values = new double[4][count]; burned = new double[count]; dateLabels = new String[count];
        for (int index = 0; index < count; index++) {
            Point point = block.points.get(index);
            burned[index] = decimal(point.burnedCalories);
            dateLabels[index] = String.format(Locale.KOREA, "%d/%d", point.date.getMonthValue(), point.date.getDayOfMonth());
            for (int nutrient = 0; nutrient < 4; nutrient++) values[nutrient][index] = decimal(point.at(nutrient));
        }
        int last = count - 1;
        dateTicks = last == 0 ? new int[]{0} : last == 1 ? new int[]{0, 1} : new int[]{0, last / 2, last};
        for (int nutrient = 0; nutrient < 4; nutrient++) {
            goals[nutrient] = decimal(block.targets.at(nutrient));
            double max = finite(goals[nutrient]) ? goals[nutrient] : 0;
            for (int index = 0; index < count; index++) {
                if (finite(values[nutrient][index])) max = Math.max(max, values[nutrient][index]);
                if (nutrient == 0 && finite(burned[index])) max = Math.max(max, burned[index]);
            }
            double needed = Math.max(nutrient == 0 ? 100 : 10, max * 1.12);
            double tickStep = Math.pow(10, Math.floor(Math.log10(needed))) / 2;
            axisMaximum[nutrient] = Math.ceil(needed / tickStep) * tickStep;
            for (int tick = 0; tick < 3; tick++) axisLabels[nutrient][tick] = number(BigDecimal.valueOf(axisMaximum[nutrient] * tick / 2));
        }
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        day = block.points.size() - 1;
        setTag(TAG); setClickable(true); setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        updateDescription();
    }
    public void setNutrient(int index) {
        if (index < 0 || index > 3) return;
        nutrient = index; updateDescription(); invalidate();
    }
    public int nutrient() { return nutrient; }
    public int selectedDay() { return day; }
    public void selectDay(int index) {
        if (index < 0 || index >= block.points.size()) return;
        day = index; updateDescription(); invalidate();
        if (selected != null) selected.accept(index);
    }
    @Override protected void onMeasure(int width, int height) {
        float extra = Math.max(0, getResources().getConfiguration().fontScale - 1);
        setMeasuredDimension(resolveSize(dp(getContext(), 280), width), resolveSize(dp(getContext(), 202 + extra * 35), height));
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float text = 10 * getResources().getDisplayMetrics().scaledDensity;
        maximum = axisMaximum[nutrient];
        double goal = goals[nutrient];
        paint.setTextSize(text); paint.setStyle(Paint.Style.FILL);
        left = paint.measureText(axisLabels[nutrient][2]) + dp(getContext(), 10);
        right = getWidth() - dp(getContext(), 5);
        top = text * 1.8f + dp(getContext(), 6);
        bottom = getHeight() - text * 1.8f - dp(getContext(), 6);
        if (right <= left || bottom <= top) return;
        step = (right - left) / Math.max(1, block.points.size());
        paint.setColor(SOFT);
        canvas.drawRoundRect(left + day * step + step * .08f, top,
                left + (day + 1) * step - step * .08f, bottom, dp(getContext(), 3), dp(getContext(), 3), paint);
        for (int tick = 0; tick < 3; tick++) {
            float y = bottom - (bottom - top) * tick / 2f;
            paint.setColor(LINE); paint.setStrokeWidth(dp(getContext(), 1)); canvas.drawLine(left, y, right, y, paint);
            paint.setColor(MUTED); paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(axisLabels[nutrient][tick], left - dp(getContext(), 6),
                    y - (paint.ascent() + paint.descent()) / 2, paint);
        }
        paint.setTextAlign(Paint.Align.LEFT); paint.setColor(MUTED);
        canvas.drawText(nutrient == 0 ? "kcal" : "g", 0, -paint.ascent(), paint);
        if (finite(goal) && goal > 0) {
            float y = bottom - (float)(goal / maximum) * (bottom - top);
            paint.setColor(0xFFA3ADC2); paint.setPathEffect(goalDash);
            paint.setStrokeWidth(dp(getContext(), 1)); canvas.drawLine(left, y, right, y, paint); paint.setPathEffect(null);
        }
        float width = Math.min(dp(getContext(), nutrient == 0 ? 10 : 18), step * (nutrient == 0 ? .32f : .65f));
        float gap = Math.min(dp(getContext(), 2), step * .08f);
        for (int index = 0; index < block.points.size(); index++) {
            Point point = block.points.get(index); float center = left + (index + .5f) * step;
            if (nutrient == 0) {
                bar(canvas, values[0][index], center - gap / 2 - width, width, BLUE);
                bar(canvas, burned[index], center + gap / 2, width, BURNED);
            } else bar(canvas, values[nutrient][index], center - width / 2, width, nutrient == 1 ? BLUE : nutrient == 2 ? BURNED : 0xFFC88F5B);
            if (!point.foodRecorded && (nutrient != 0 || !point.exerciseRecorded)) {
                paint.setColor(LINE); canvas.drawCircle(center, bottom - dp(getContext(), 3), dp(getContext(), 2), paint);
            }
        }
        paint.setTextAlign(Paint.Align.CENTER); paint.setColor(MUTED);
        for (int index : dateTicks) {
            String label = dateLabels[index];
            float half = paint.measureText(label) / 2;
            float x = Math.max(left + half, Math.min(right - half, left + (index + .5f) * step));
            canvas.drawText(label, x, getHeight() - dp(getContext(), 2), paint);
        }
    }
    private void bar(Canvas canvas, double value, float x, float width, int color) {
        if (!finite(value)) return;
        paint.setColor(color);
        if (value == 0) {
            paint.setStrokeWidth(dp(getContext(), 2)); canvas.drawLine(x, bottom, x + width, bottom, paint); return;
        }
        float y = bottom - (float)(value / maximum) * (bottom - top);
        canvas.drawRoundRect(x, y, x + width, bottom, Math.min(width / 2, dp(getContext(), 3)),
                Math.min(width / 2, dp(getContext(), 3)), paint);
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = event.getX(); downY = event.getY(); return true; }
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (Math.abs(event.getX() - downX) <= touchSlop && Math.abs(event.getY() - downY) <= touchSlop
                    && step > 0 && event.getX() >= left && event.getX() <= right && event.getY() >= top && event.getY() <= bottom) {
                selectDay(Math.min(block.points.size() - 1, (int)((event.getX() - left) / step))); performClick();
            }
            return true;
        }
        return event.getActionMasked() != MotionEvent.ACTION_CANCEL;
    }
    @Override public boolean performClick() { super.performClick(); return true; }
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && day > 0) { selectDay(day - 1); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && day + 1 < block.points.size()) { selectDay(day + 1); return true; }
        return super.onKeyDown(code, event);
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (day > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (day + 1 < block.points.size()) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }
    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && day > 0) { selectDay(day - 1); return true; }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && day + 1 < block.points.size()) { selectDay(day + 1); return true; }
        return super.performAccessibilityAction(action, arguments);
    }
    private void updateDescription() {
        StringBuilder text = new StringBuilder(LABELS[nutrient] + " 기록 그래프. 단위 " + (nutrient == 0 ? "kcal" : "g") + ".");
        for (Point point : block.points) {
            text.append(' ').append(point.date).append(' ').append(number(point.at(nutrient)));
            if (!point.foodRecorded) text.append(" 식사 기록 미확인");
            if (nutrient == 0) {
                text.append(" 운동 소모 ").append(number(point.burnedCalories));
                if (!point.exerciseRecorded) text.append(" 운동 기록 미확인");
            }
            text.append('.');
        }
        text.append(" 선택 날짜 ").append(block.points.get(day).date).append('.');
        setContentDescription(text.toString());
    }
    private static double decimal(BigDecimal value) { return value == null ? Double.NaN : value.doubleValue(); }
    private static boolean finite(double value) { return Double.isFinite(value); }
    private static String number(BigDecimal value) {
        return value == null ? "미확인" : String.format(Locale.KOREA, value.stripTrailingZeros().scale() > 0 ? "%,.1f" : "%,.0f", value);
    }
}
