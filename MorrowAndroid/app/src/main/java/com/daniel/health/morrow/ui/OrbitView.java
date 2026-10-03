package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** A decorative, scalable motif of gradual progress; no external image assets. */
public final class OrbitView extends View {
    private static final int INK = Color.rgb(23, 38, 60);
    private static final int BLUE = Color.rgb(52, 88, 219);
    private static final int SOFT_BLUE = Color.rgb(230, 236, 255);
    private static final int PEACH = Color.rgb(246, 218, 198);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcBounds = new RectF();

    public OrbitView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        float density = getResources().getDisplayMetrics().density;
        setMeasuredDimension(resolveSize(Math.round(300 * density) + getPaddingLeft()
                        + getPaddingRight(), widthSpec),
                resolveSize(Math.round(270 * density) + getPaddingTop()
                        + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth() - getPaddingLeft() - getPaddingRight();
        float height = getHeight() - getPaddingTop() - getPaddingBottom();
        float scale = Math.min(width / 320f, height / 288f);
        if (scale <= 0) return;
        int saved = canvas.save();
        canvas.translate(getPaddingLeft() + (width - 320f * scale) / 2f,
                getPaddingTop() + (height - 288f * scale) / 2f);
        canvas.scale(scale, scale);

        disc(canvas, 160, 145, 104, SOFT_BLUE);
        disc(canvas, 160, 145, 80, Color.WHITE);
        arc(canvas, 160, 145, 103, 140, 233, INK, 11);
        arc(canvas, 160, 145, 79, 153, 257, BLUE, 13);
        arc(canvas, 160, 145, 54, 154, 172, PEACH, 15);
        disc(canvas, 160, 145, 29, SOFT_BLUE);
        disc(canvas, 160, 145, 13, BLUE);

        // Deliberately asymmetric accents keep the motif calm rather than mechanical.
        disc(canvas, 249, 55, 21, PEACH);
        disc(canvas, 249, 55, 7, Color.WHITE);
        disc(canvas, 61, 235, 12, BLUE);
        disc(canvas, 278, 190, 6, INK);
        disc(canvas, 62, 63, 5, PEACH);
        arc(canvas, 160, 145, 124, 35, 27, PEACH, 3);
        arc(canvas, 160, 145, 124, 194, 20, BLUE, 3);

        canvas.restoreToCount(saved);
    }

    private void disc(Canvas canvas, float x, float y, float radius, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(x, y, radius, paint);
    }

    private void arc(Canvas canvas, float x, float y, float radius,
                     float start, float sweep, int color, float stroke) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(color);
        arcBounds.set(x - radius, y - radius, x + radius, y + radius);
        canvas.drawArc(arcBounds, start, sweep, false, paint);
    }
}
