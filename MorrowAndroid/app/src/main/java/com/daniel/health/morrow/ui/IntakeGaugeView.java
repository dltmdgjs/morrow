package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import java.util.Locale;

/** Actual intake / user goal. No inferred nutrient targets or calorie allowance. */
public final class IntakeGaugeView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private double intake, goal;
    public IntakeGaugeView(Context context, double intake, double goal) {
        super(context); this.intake = Math.max(0, intake); this.goal = Math.max(0, goal);
        setContentDescription(String.format(Locale.KOREA, "섭취 %,.0f kcal, 목표 %,.0f kcal%s", intake, goal,
                goal > 0 ? String.format(Locale.KOREA, ", 목표 대비 %.0f%%", intake / goal * 100) : ""));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    private float d(float value) { return value * getResources().getDisplayMetrics().density; }
    private float sp(float value) { return value * getResources().getDisplayMetrics().scaledDensity; }
    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(resolveSize((int)d(270),w),resolveSize((int)d(180),h)); }
    @Override protected void onDraw(Canvas canvas) {
        float r = Math.min(getWidth() * .37f, getHeight() * .49f), x = getWidth()/2f, y = getHeight()*.56f;
        oval.set(x-r,y-r,x+r,y+r);
        paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(d(11)); paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xffE9EDF6); canvas.drawArc(oval,145,250,false,paint);
        paint.setColor(intake > goal && goal > 0 ? 0xffCF713B : DesignUi.BLUE);
        if(goal > 0 && intake > 0) canvas.drawArc(oval,145,(float)(250*Math.min(intake/goal,1)),false,paint);
        paint.setStyle(Paint.Style.FILL); paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        paint.setTextSize(sp(30)); paint.setColor(DesignUi.INK);
        canvas.drawText(String.format(Locale.KOREA,"%,.0f",intake),x,y+d(5),paint);
        paint.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL)); paint.setTextSize(sp(12)); paint.setColor(DesignUi.MUTED);
        canvas.drawText("섭취 kcal",x,y+d(26),paint);
        paint.setTextSize(sp(13)); paint.setColor(DesignUi.BLUE);
        canvas.drawText(goal > 0 ? String.format(Locale.KOREA,"목표 대비 %.0f%%",intake/goal*100) : "목표 미설정",x,getHeight()-d(5),paint);
    }
}
