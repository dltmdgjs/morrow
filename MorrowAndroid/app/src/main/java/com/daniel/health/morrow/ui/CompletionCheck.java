package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Shared mission/workout checkbox. Only server-confirmed completion renders as checked. */
final class CompletionCheck extends View {
    private final boolean checked;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tick = new Path();
    private final RectF box = new RectF();

    CompletionCheck(Context context, boolean checked) {
        super(context); this.checked = checked;
        setMinimumWidth(dp(context, 48)); setMinimumHeight(dp(context, 48));
        setClickable(true); setFocusable(true);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = dp(getContext(), 24), left = (getWidth() - size) / 2f, top = (getHeight() - size) / 2f;
        box.set(left, top, left + size, top + size);
        paint.setStyle(Paint.Style.FILL); paint.setColor(checked ? BLUE : BG);
        canvas.drawRoundRect(box, dp(getContext(), 7), dp(getContext(), 7), paint);
        if (!checked) {
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 1.5f)); paint.setColor(LINE);
            canvas.drawRoundRect(box, dp(getContext(), 7), dp(getContext(), 7), paint);
        } else {
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 2));
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(WHITE);
            tick.reset(); tick.moveTo(left + size * .27f, top + size * .5f);
            tick.lineTo(left + size * .44f, top + size * .67f); tick.lineTo(left + size * .75f, top + size * .33f);
            canvas.drawPath(tick, paint);
        }
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.CheckBox"); info.setCheckable(true); info.setChecked(checked);
    }
}
