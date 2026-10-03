package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.Locale;

/** A compact line chart. Missing samples retain their slot and break the line. */
public final class TrendView extends View {
    private static final int BLUE = Color.rgb(52, 88, 219);
    private static final int LINE = Color.rgb(220, 227, 241);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float density;
    private double[] values = new double[0];

    public TrendView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setValues(null);
    }

    /** Input is copied. NaN and infinite values are treated as missing samples. */
    public void setValues(double[] values) {
        this.values = values == null ? new double[0] : values.clone();
        int count = 0;
        double first = 0;
        double last = 0;
        for (double value : this.values) {
            if (!isFinite(value)) continue;
            if (count == 0) first = value;
            last = value;
            count++;
        }
        if (count == 0) {
            setContentDescription("추이 차트. 표시할 기록이 없습니다.");
        } else {
            setContentDescription("추이 차트. 기록 " + count + "개. 처음 " + format(first)
                    + ", 마지막 " + format(last) + "."
                    + (count < this.values.length ? " 기록이 없는 구간은 선이 끊어집니다." : ""));
        }
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(resolveSize(Math.round(240 * density) + getPaddingLeft()
                        + getPaddingRight(), widthSpec),
                resolveSize(Math.round(88 * density) + getPaddingTop()
                        + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float inset = 5f * density;
        float left = getPaddingLeft() + inset;
        float right = getWidth() - getPaddingRight() - inset;
        float top = getPaddingTop() + inset;
        float bottom = getHeight() - getPaddingBottom() - inset;
        if (right <= left || bottom <= top || values.length == 0) return;

        double min = Double.POSITIVE_INFINITY;
        double max = Double.NEGATIVE_INFINITY;
        for (double value : values) {
            if (!isFinite(value)) continue;
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        if (min == Double.POSITIVE_INFINITY) return;

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density);
        paint.setColor(LINE);
        paint.setAlpha(150);
        canvas.drawLine(left, top, right, top, paint);
        canvas.drawLine(left, bottom, right, bottom, paint);
        paint.setAlpha(255);
        paint.setColor(BLUE);
        paint.setStrokeWidth(2.25f * density);

        path.reset();
        boolean drawing = false;
        for (int i = 0; i < values.length; i++) {
            if (!isFinite(values[i])) {
                drawing = false;
                continue;
            }
            float x = xPosition(i, left, right);
            float y = yPosition(values[i], min, max, top, bottom);
            if (drawing) path.lineTo(x, y);
            else path.moveTo(x, y);
            drawing = true;
        }
        canvas.drawPath(path, paint);

        // An isolated sample still needs a visible mark; never bridge a missing slot.
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < values.length; i++) {
            if (!isFinite(values[i])) continue;
            boolean isolated = (i == 0 || !isFinite(values[i - 1]))
                    && (i == values.length - 1 || !isFinite(values[i + 1]));
            if (isolated || i == values.length - 1) {
                canvas.drawCircle(xPosition(i, left, right),
                        yPosition(values[i], min, max, top, bottom),
                        (i == values.length - 1 ? 3.25f : 2.25f) * density, paint);
            }
        }
    }

    private float xPosition(int index, float left, float right) {
        return values.length == 1 ? (left + right) / 2f
                : left + (right - left) * index / (values.length - 1f);
    }

    private static float yPosition(double value, double min, double max, float top, float bottom) {
        if (min == max) return (top + bottom) / 2f;
        // Scaling first also keeps extreme, finite inputs from overflowing their range.
        double scale = Math.max(Math.abs(min), Math.abs(max));
        double fraction = (value / scale - min / scale) / (max / scale - min / scale);
        return bottom - (float) fraction * (bottom - top);
    }

    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    private static String format(double value) {
        return String.format(Locale.KOREA, "%.1f", value).replaceAll("\\.0$", "");
    }
}
