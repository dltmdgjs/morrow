package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Small, resolution-independent line icons on a 24-unit drawing grid. */
public final class IconView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF bounds = new RectF();
    private String icon;

    public IconView(Context context, String icon, int color) {
        super(context);
        this.icon = icon == null ? "" : icon;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
    }

    public void setIcon(String icon) {
        this.icon = icon == null ? "" : icon;
        invalidate();
    }

    public void setIconColor(int color) {
        paint.setColor(color);
        invalidate();
    }

    @Override public void setContentDescription(CharSequence description) {
        super.setContentDescription(description);
        setImportantForAccessibility(description == null || description.length() == 0
                ? IMPORTANT_FOR_ACCESSIBILITY_NO : IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = Math.round(24f * getResources().getDisplayMetrics().density);
        setMeasuredDimension(resolveSize(size + getPaddingLeft() + getPaddingRight(), widthSpec),
                resolveSize(size + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth() - getPaddingLeft() - getPaddingRight();
        float height = getHeight() - getPaddingTop() - getPaddingBottom();
        float size = Math.min(width, height);
        if (size <= 0) return;
        int saved = canvas.save();
        canvas.translate(getPaddingLeft() + (width - size) / 2f,
                getPaddingTop() + (height - size) / 2f);
        canvas.scale(size / 24f, size / 24f);
        path.reset();
        switch (icon) {
            case "community":
                canvas.drawCircle(9,7,3,paint);canvas.drawCircle(17.5f,8,2.5f,paint);
                path.moveTo(2.5f,21);path.lineTo(2.5f,18);path.cubicTo(2.5f,11.5f,15.5f,11.5f,15.5f,18);path.lineTo(15.5f,21);
                path.moveTo(17,13);path.cubicTo(22,13,22,17,22,20);canvas.drawPath(path,paint);break;
            case "heart":
                path.moveTo(12,21);path.cubicTo(9,18,2.5f,13.5f,2.5f,8);path.cubicTo(2.5f,2,9,1.5f,12,6);
                path.cubicTo(15,1.5f,21.5f,2,21.5f,8);path.cubicTo(21.5f,13.5f,15,18,12,21);canvas.drawPath(path,paint);break;
            case "bookmark":
                path.moveTo(5,3);path.lineTo(19,3);path.lineTo(19,22);path.lineTo(12,17);path.lineTo(5,22);path.close();canvas.drawPath(path,paint);break;
            case "more":
                canvas.drawCircle(5,12,.8f,paint);canvas.drawCircle(12,12,.8f,paint);canvas.drawCircle(19,12,.8f,paint);break;
            case "flag":
                line(canvas,5,3,5,22);path.moveTo(5,4);path.cubicTo(11,0,14,8,21,4);path.lineTo(21,14);path.cubicTo(14,18,11,10,5,14);canvas.drawPath(path,paint);break;
            case "camera":
                path.moveTo(3,7);path.lineTo(7,7);path.lineTo(9,4);path.lineTo(15,4);path.lineTo(17,7);path.lineTo(21,7);
                path.lineTo(21,20);path.lineTo(3,20);path.close();canvas.drawPath(path,paint);
                canvas.drawCircle(12,13,4,paint);break;
            case "fire":
                path.moveTo(13,2); path.cubicTo(14,8,21,9,19,16); path.cubicTo(17,23,6,23,4,16);
                path.cubicTo(3,12,6,8,8,7); path.lineTo(9,12); path.cubicTo(12,10,13,6,13,2); canvas.drawPath(path,paint); break;
            case "pin":
                canvas.drawCircle(12,9,2.7f,paint);path.moveTo(12,22);path.cubicTo(3,13,3,8,7,4);path.cubicTo(10,1,16,1,19,5);path.cubicTo(23,11,17,18,12,22);canvas.drawPath(path,paint);break;
            case "send":
                path.moveTo(3,11);path.lineTo(21,3);path.lineTo(15,21);path.lineTo(11,13);path.close();canvas.drawPath(path,paint);line(canvas,11,13,21,3);break;
            case "trash":
                line(canvas,4,6,20,6);line(canvas,9,3,15,3);path.moveTo(6,6);path.lineTo(7,21);path.lineTo(17,21);path.lineTo(18,6);canvas.drawPath(path,paint);line(canvas,10,10,10,17);line(canvas,14,10,14,17);break;
            case "sun":
                canvas.drawCircle(12, 12, 4, paint);
                line(canvas, 12, 2, 12, 4);
                line(canvas, 12, 20, 12, 22);
                line(canvas, 2, 12, 4, 12);
                line(canvas, 20, 12, 22, 12);
                line(canvas, 4.9f, 4.9f, 6.3f, 6.3f);
                line(canvas, 17.7f, 17.7f, 19.1f, 19.1f);
                line(canvas, 4.9f, 19.1f, 6.3f, 17.7f);
                line(canvas, 17.7f, 6.3f, 19.1f, 4.9f);
                break;
            case "trend":
                path.moveTo(3, 17);
                path.lineTo(9, 11);
                path.lineTo(13, 14);
                path.lineTo(21, 6);
                path.moveTo(15, 6);
                path.lineTo(21, 6);
                path.lineTo(21, 12);
                canvas.drawPath(path, paint);
                break;
            case "chat":
                path.moveTo(8, 18.5f);
                path.lineTo(3.5f, 21);
                path.lineTo(4.5f, 16);
                path.cubicTo(1, 10, 4.7f, 3.5f, 12, 3.5f);
                path.cubicTo(17.3f, 3.5f, 21, 6.7f, 21, 11);
                path.cubicTo(21, 15.9f, 15.1f, 19.8f, 8, 18.5f);
                canvas.drawPath(path, paint);
                line(canvas, 8, 9, 16, 9);
                line(canvas, 8, 13, 13, 13);
                break;
            case "plus":
                line(canvas, 12, 5, 12, 19);
                line(canvas, 5, 12, 19, 12);
                break;
            case "pencil":
                path.moveTo(4, 15.8f);
                path.lineTo(15.9f, 3.9f);
                path.cubicTo(16.8f, 3, 18.2f, 3, 19.1f, 3.9f);
                path.lineTo(20.1f, 4.9f);
                path.cubicTo(21, 5.8f, 21, 7.2f, 20.1f, 8.1f);
                path.lineTo(8.2f, 20);
                path.lineTo(3, 21);
                path.close();
                canvas.drawPath(path, paint);
                line(canvas, 14.5f, 5.3f, 18.7f, 9.5f);
                line(canvas, 4, 15.8f, 8.2f, 20);
                break;
            case "list":
                for (int y=6; y<=18; y+=6) {
                    line(canvas, 4, y, 5, y);
                    line(canvas, 9, y, 20, y);
                }
                break;
            case "arrow":
                line(canvas, 4, 12, 20, 12);
                path.moveTo(14, 6);
                path.lineTo(20, 12);
                path.lineTo(14, 18);
                canvas.drawPath(path, paint);
                break;
            case "back":
                path.moveTo(15, 5);
                path.lineTo(8, 12);
                path.lineTo(15, 19);
                canvas.drawPath(path, paint);
                break;
            case "arrow-left":
                line(canvas, 20, 12, 4, 12);
                path.moveTo(10, 6); path.lineTo(4, 12); path.lineTo(10, 18);
                canvas.drawPath(path, paint);
                break;
            case "arrow-down":
                line(canvas, 12, 4, 12, 20);
                path.moveTo(6, 14); path.lineTo(12, 20); path.lineTo(18, 14);
                canvas.drawPath(path, paint);
                break;
            case "refresh":
                bounds.set(4, 4, 20, 20);
                canvas.drawArc(bounds, 35, 290, false, paint);
                path.moveTo(20, 4); path.lineTo(20, 10); path.lineTo(14, 10);
                canvas.drawPath(path, paint);
                break;
            case "user":
                canvas.drawCircle(12, 7, 3.5f, paint);
                path.moveTo(4.5f, 21);
                path.lineTo(4.5f, 19.5f);
                path.cubicTo(4.5f, 12.5f, 19.5f, 12.5f, 19.5f, 19.5f);
                path.lineTo(19.5f, 21);
                canvas.drawPath(path, paint);
                break;
            case "meal":
                line(canvas, 4, 3, 4, 8);
                line(canvas, 7, 3, 7, 21);
                line(canvas, 10, 3, 10, 8);
                path.moveTo(4, 8);
                path.cubicTo(4, 12, 10, 12, 10, 8);
                canvas.drawPath(path, paint);
                path.reset();
                path.moveTo(19, 21);
                path.lineTo(19, 3);
                path.cubicTo(15.3f, 5.2f, 15, 9.2f, 15, 12);
                path.lineTo(19, 12);
                canvas.drawPath(path, paint);
                break;
            case "activity":
                path.moveTo(2, 12);
                path.lineTo(6, 12);
                path.lineTo(9, 5);
                path.lineTo(14, 20);
                path.lineTo(17, 12);
                path.lineTo(22, 12);
                canvas.drawPath(path, paint);
                break;
            case "weight":
                bounds.set(3, 3, 21, 21);
                canvas.drawRoundRect(bounds, 4, 4, paint);
                bounds.set(7, 6, 17, 14);
                canvas.drawArc(bounds, 200, 140, false, paint);
                line(canvas, 12, 11, 14.5f, 7.5f);
                break;
            case "close":
                line(canvas, 6, 6, 18, 18);
                line(canvas, 18, 6, 6, 18);
                break;
            case "check":
                path.moveTo(4.5f, 12);
                path.lineTo(9.5f, 17);
                path.lineTo(20, 6.5f);
                canvas.drawPath(path, paint);
                break;
            case "calendar":
                bounds.set(3, 5, 21, 21);
                canvas.drawRoundRect(bounds, 3, 3, paint);
                line(canvas, 3, 10, 21, 10);
                line(canvas, 8, 2.5f, 8, 7);
                line(canvas, 16, 2.5f, 16, 7);
                line(canvas, 8, 14, 10, 14);
                line(canvas, 14, 14, 16, 14);
                line(canvas, 8, 17.5f, 10, 17.5f);
                break;
            default:
                break;
        }
        canvas.restoreToCount(saved);
    }

    private void line(Canvas canvas, float x1, float y1, float x2, float y2) {
        canvas.drawLine(x1, y1, x2, y2, paint);
    }
}
