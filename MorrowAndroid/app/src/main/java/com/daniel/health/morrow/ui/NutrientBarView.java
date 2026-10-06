package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import java.math.BigDecimal;

/** Decorative horizontal bar. Accessible, unclamped values live in adjacent TextViews. */
public final class NutrientBarView extends View {
    public static final int TRACK_COLOR = 0xFFEDF0F6;
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private int color = DesignUi.BLUE;
    private float fillFraction;

    public NutrientBarView(Context context) { this(context, null); }
    public NutrientBarView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public NutrientBarView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setColor(int color) { this.color = color; invalidate(); }

    public void setPercentage(BigDecimal percentage) {
        fillFraction = percentage == null || percentage.signum() <= 0 ? 0f
                : percentage.compareTo(HUNDRED) >= 0 ? 1f : percentage.floatValue() / 100f;
        invalidate();
    }

    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(resolveSize(DesignUi.dp(getContext(), 160), width),
                resolveSize(DesignUi.dp(getContext(), 8), height));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        bounds.set(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(), getHeight() - getPaddingBottom());
        if (bounds.width() <= 0 || bounds.height() <= 0) return;
        float radius = bounds.height() / 2f;
        paint.setColor(TRACK_COLOR);
        canvas.drawRoundRect(bounds, radius, radius, paint);
        if (fillFraction > 0) {
            bounds.right = bounds.left + bounds.width() * fillFraction;
            paint.setColor(color);
            canvas.drawRoundRect(bounds, radius, radius, paint);
        }
    }
}
