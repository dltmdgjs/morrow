package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.WorkoutPlans;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** One compact card for today's saved plans. A checked item is a server-confirmed exercise record. */
public final class TodayWorkoutView extends LinearLayout {
    public interface Listener {
        void onComplete(WorkoutPlans.Plan plan, WorkoutPlans.Item item);
        void onRefresh();
        void onRecordWeight();
        void onRecommend();
    }
    public TodayWorkoutView(Context context) {
        super(context); setOrientation(VERTICAL); setTag("today-workout");
        int pad = dp(context, 14); setPadding(pad, pad, pad, pad); setBackground(round(context, WHITE, 20, LINE));
    }
    public void update(WorkoutPlans value, boolean busy, long busyItemId, String error,
                       boolean weightRequired, Listener listener) {
        removeAllViews(); Context context = getContext(); LinearLayout heading = row(context);
        TextView title = text(context, "오늘의 운동", 17, INK, true); ViewCompat.setAccessibilityHeading(title, true);
        heading.addView(title, new LayoutParams(0, -2, 1));
        TextView progress = text(context, value == null ? "확인 중" : value.completedCount + "/" + value.totalCount, 12, BLUE, true);
        progress.setTag("workout-progress"); heading.addView(progress); addView(heading);
        if (value == null) add(this, text(context, error == null || error.isEmpty() ? "운동 계획을 불러오는 중이에요." : "운동 계획을 확인하지 못했어요.", 12, MUTED, false), 12);
        else if (value.plans.isEmpty()) {
            add(this, text(context, "추천받은 운동을 계획으로 저장하고, 마친 운동을 체크해 보세요.", 12, MUTED, false), 12);
            ActionButton recommend = button(context, "운동 추천받기", false, listener::onRecommend);
            recommend.setTag("workout-recommend"); recommend.setEnabled(!busy); add(this, recommend, 8);
        } else {
            for (WorkoutPlans.Plan plan : value.plans) {
                LinearLayout group = column(context); group.setTag("workout-plan-" + plan.id);
                if (value.plans.size() > 1) add(group, text(context, plan.title + " · " + plan.totalMinutes + "분", 11, MUTED, true), 4);
                for (WorkoutPlans.Item item : plan.items) {
                    LinearLayout line = row(context); line.setTag("workout-item-" + item.id);
                    line.setPadding(0, dp(context, 5), 0, dp(context, 5));
                    LinearLayout words = column(context); words.setMinimumHeight(dp(context, 48)); words.setGravity(Gravity.CENTER_VERTICAL);
                    add(words, text(context, item.name, 14, item.completed ? MUTED : INK, true), 0);
                    String description = item.durationMinutes + "분";
                    if (item.completed) description += " · " + item.caloriesBurned + " kcal · 완료";
                    else if (busyItemId == item.id) description += " · 기록 중";
                    add(words, text(context, description, 11, MUTED, false), 4);
                    if (!item.completed && !item.reason.isEmpty()) {
                        TextView reason = text(context, item.reason, 10, MUTED, false); reason.setMaxLines(2); add(words, reason, 4);
                    }
                    LayoutParams labels = new LayoutParams(0, -2, 1); labels.rightMargin = dp(context, 8); line.addView(words, labels);
                    WorkoutCheck check = new WorkoutCheck(context, item.completed);
                    check.setTag("workout-complete-" + item.id); check.setEnabled(!busy && !item.completed);
                    check.setAlpha(busy && !item.completed ? .45f : 1);
                    check.setContentDescription(item.name + ", " + item.durationMinutes + "분, " + (item.completed ? "완료" : "완료하고 운동 기록 저장"));
                    check.setOnClickListener(ignored -> { if (check.isEnabled()) listener.onComplete(plan, item); });
                    line.addView(check, new LayoutParams(dp(context, 48), dp(context, 48))); add(group, line, 4);
                }
                add(this, group, 10);
            }
            add(this, text(context, "마친 운동을 체크하면 계획한 시간으로 기록됩니다. 기록 탭에서 수정할 수 있어요.", 10, MUTED, false), 10);
        }
        if (error != null && !error.isEmpty()) { TextView failure = text(context, error, 12, 0xff9B4033, false); failure.setTag("workout-error"); add(this, failure, 12); }
        if (weightRequired) {
            ActionButton weight = button(context, "체중 기록하기", false, listener::onRecordWeight); weight.setTag("workout-record-weight"); weight.setEnabled(!busy); add(this, weight, 8);
        } else if (error != null && !error.isEmpty()) {
            ActionButton refresh = button(context, "계획 다시 확인", false, listener::onRefresh); refresh.setTag("workout-refresh"); refresh.setEnabled(!busy); add(this, refresh, 8);
        }
    }
    /** Draw a custom checkbox while exposing its real state to assistive technology. */
    private static final class WorkoutCheck extends View {
        private final boolean checked; private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG); private final Path tick = new Path();
        private final RectF box = new RectF();
        WorkoutCheck(Context context, boolean checked) { super(context); this.checked = checked; setClickable(true); setFocusable(true); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas); float size = dp(getContext(), 24), left = (getWidth() - size) / 2f, top = (getHeight() - size) / 2f;
            box.set(left, top, left + size, top + size); paint.setStyle(Paint.Style.FILL); paint.setColor(checked ? BLUE : BG); canvas.drawRoundRect(box, dp(getContext(), 7), dp(getContext(), 7), paint);
            if (!checked) { paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 1.5f)); paint.setColor(LINE); canvas.drawRoundRect(box, dp(getContext(), 7), dp(getContext(), 7), paint); }
            else { paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 2)); paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(WHITE); tick.reset(); tick.moveTo(left + size * .27f, top + size * .5f); tick.lineTo(left + size * .44f, top + size * .67f); tick.lineTo(left + size * .75f, top + size * .33f); canvas.drawPath(tick, paint); }
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) { super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.CheckBox"); info.setCheckable(true); info.setChecked(checked); }
    }
}
