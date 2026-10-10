package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * A relative, custom-drawn scale ruler. The fixed blue marker selects the weight under it:
 * dragging the grey ruler left increases weight. Only an uninterrupted release commits a
 * drag; previews are presentation-only and never change the owner's stored value.
 *
 * Existing two-decimal weights remain exact until a real adjustment. Adjustments use 0.1 kg
 * steps, while taps, cancellation, and synchronization never silently round a selection.
 */
@SuppressLint("ViewConstructor") // Programmatic-only: the owner supplies its value and callback.
public final class WeightRulerView extends View {
    private static final int NO_POINTER = -1;
    private static final int UNDECIDED = 0, HORIZONTAL = 1, VERTICAL = 2;
    private static final int MIN_TICK = 1, MAX_TICK = 99999;
    private static final int TICK_COLOR = 0xFFB6BFCD;
    private static final int MAJOR_TICK_COLOR = 0xFF8D99AB;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path marker = new Path();
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final int touchSlop;
    private final Consumer<BigDecimal> onCommitted;
    private Consumer<BigDecimal> onPreviewChanged;
    private BigDecimal committedWeight, previewWeight, downWeight;
    private LinearGradient leftEdgeFade, rightEdgeFade;
    private float edgeFadeWidth;
    private double visualWeight;
    private int activePointer = NO_POINTER, direction = UNDECIDED;
    private float downX, downY, dragTickSpacing;
    private boolean gestureActive, blockedGesture;

    public WeightRulerView(Context context, BigDecimal selectedWeight, Consumer<BigDecimal> committed) {
        super(context);
        committedWeight = WeightRulerValue.requireValid(selectedWeight);
        previewWeight = committedWeight;
        visualWeight = committedWeight.doubleValue();
        onCommitted = Objects.requireNonNull(committed, "Weight callback is required");
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setTag("weight-scale-ruler");
        setContentDescription("체중 조절, 0.1킬로그램 단위");
        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setMinimumHeight(DesignUi.dp(context, 48));
        setSaveEnabled(false);
        setSaveFromParentEnabled(false);
    }

    /** The committed selection, never an in-progress drag preview. */
    public BigDecimal selectedWeight() { return committedWeight; }

    /** Synchronizes an owner's selection without invoking the commit callback. */
    public void setSelectedWeight(BigDecimal selectedWeight) {
        BigDecimal next = WeightRulerValue.requireValid(selectedWeight);
        finishTracking();
        committedWeight = next;
        setVisualWeight(next.doubleValue());
        updatePreview(next);
        invalidate();
    }

    /** Receives the current preview immediately, then changes and cancellation restores. */
    public void setOnPreviewChanged(Consumer<BigDecimal> previewChanged) {
        onPreviewChanged = previewChanged;
        if (previewChanged != null) previewChanged.accept(previewWeight);
    }

    /** True while a single-finger drag has claimed the horizontal gesture. */
    public boolean isAdjusting() { return gestureActive && direction == HORIZONTAL; }

    /** A user adjustment, shared by the owner's +/- controls, keyboard, and TalkBack. */
    public boolean adjustSteps(int steps) {
        if (!isEnabled() || steps == 0) return false;
        cancelGesture();
        return commitWeight(adjustedWeight(committedWeight, steps));
    }

    private BigDecimal adjustedWeight(BigDecimal start, int steps) {
        // Legacy payloads may lie just outside the adjustable grid. An outward attempt must
        // not reverse direction (for example, '+' at 9999.99 must not become 9999.9).
        if (steps > 0 && start.compareTo(WeightRulerValue.MAX_ADJUSTABLE) >= 0
                || steps < 0 && start.compareTo(WeightRulerValue.MIN_ADJUSTABLE) <= 0) return start;
        return WeightRulerValue.adjust(start, steps);
    }

    private float d(float value) { return value * getResources().getDisplayMetrics().density; }
    private float sp(float value) { return value * getResources().getDisplayMetrics().scaledDensity; }
    private float left() { return getPaddingLeft(); }
    private float right() { return getWidth() - getPaddingRight(); }
    private float centerX() { return (left() + right()) / 2f; }

    private void prepareLabelPaint() {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(regular);
        paint.setTextSize(sp(12));
        paint.setShader(null);
    }

    private float tickSpacing() {
        prepareLabelPaint();
        // Keep neighboring whole-kilogram labels separated at larger system font sizes.
        return Math.max(d(10), (paint.measureText("9999") + d(24)) / 10f);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.max(getSuggestedMinimumWidth(), Math.round(d(280))
                + getPaddingLeft() + getPaddingRight()), widthMeasureSpec);
        prepareLabelPaint();
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float textHeight = (float) Math.ceil(metrics.descent - metrics.ascent);
        int desiredHeight = Math.round(getPaddingTop() + d(108) + textHeight + getPaddingBottom());
        setMeasuredDimension(width, resolveSize(Math.max(getSuggestedMinimumHeight(), desiredHeight), heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (right() <= left()) return;
        int opacity = isEnabled() ? 255 : 105;
        float center = centerX(), spacing = tickSpacing();
        float ticksBottom = getPaddingTop() + d(76);
        double selectedTick = visualWeight * 10d;
        int first = Math.max(MIN_TICK, (int) Math.floor(selectedTick - (center - left()) / spacing) - 1);
        int last = Math.min(MAX_TICK, (int) Math.ceil(selectedTick + (right() - center) / spacing) + 1);
        int saved = canvas.save();
        canvas.clipRect(left(), getPaddingTop(), right(), getHeight() - getPaddingBottom());
        prepareLabelPaint();
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float labelBaseline = ticksBottom + d(11) - metrics.ascent;
        for (int tick = first; tick <= last; tick++) {
            float x = center + (float) (tick - selectedTick) * spacing;
            boolean major = tick % 10 == 0, middle = tick % 5 == 0;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(d(major ? 1.6f : 1.2f));
            paint.setColor(major ? MAJOR_TICK_COLOR : TICK_COLOR);
            paint.setAlpha(opacity);
            canvas.drawLine(x, ticksBottom - d(major ? 39 : middle ? 27 : 16), x, ticksBottom, paint);
            if (major) {
                prepareLabelPaint();
                paint.setColor(DesignUi.MUTED);
                paint.setAlpha(opacity);
                canvas.drawText(Integer.toString(tick / 10), x, labelBaseline, paint);
            }
        }

        // Fade only the moving scale; the fixed indicator remains crisp and easy to find.
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        if (edgeFadeWidth > 0 && leftEdgeFade != null && rightEdgeFade != null) {
            paint.setShader(leftEdgeFade);
            canvas.drawRect(left(), getPaddingTop(), left() + edgeFadeWidth, getHeight() - getPaddingBottom(), paint);
            paint.setShader(rightEdgeFade);
            canvas.drawRect(right() - edgeFadeWidth, getPaddingTop(), right(), getHeight() - getPaddingBottom(), paint);
            paint.setShader(null);
        }
        paint.setColor(DesignUi.BLUE);
        paint.setAlpha(opacity);
        marker.reset();
        float markerTop = getPaddingTop() + d(17);
        marker.moveTo(center - d(4.5f), markerTop);
        marker.lineTo(center + d(4.5f), markerTop);
        marker.lineTo(center, markerTop + d(6));
        marker.close();
        canvas.drawPath(marker, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(d(isPressed() && direction == HORIZONTAL ? 3 : 2.5f));
        canvas.drawLine(center, markerTop + d(12), center, ticksBottom + d(3), paint);
        canvas.restoreToCount(saved);
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(d(1.5f));
            paint.setColor(DesignUi.BLUE);
            paint.setAlpha(opacity);
            canvas.drawRoundRect(d(1), d(1), getWidth() - d(1), getHeight() - d(1), d(12), d(12), paint);
        }
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelGesture();
            if (event.getPointerCount() != 1) { blockedGesture = true; return true; }
            gestureActive = true;
            activePointer = event.getPointerId(0);
            downWeight = committedWeight;
            downX = event.getX();
            downY = event.getY();
            dragTickSpacing = tickSpacing();
            direction = UNDECIDED;
            setPressed(true);
            disallowParentIntercept(true);
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            cancelGesture();
            blockedGesture = true;
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL) { cancelGesture(); return true; }
        if (blockedGesture) {
            if (action == MotionEvent.ACTION_UP) finishTracking();
            return true;
        }
        if (!gestureActive) return false;
        int pointerIndex = event.findPointerIndex(activePointer);
        if (pointerIndex < 0 || event.getPointerCount() != 1) {
            cancelGesture();
            blockedGesture = true;
            return true;
        }
        float x = event.getX(pointerIndex), y = event.getY(pointerIndex);
        if (!Float.isFinite(x) || !Float.isFinite(y)) { cancelGesture(); return true; }
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
            if (direction == UNDECIDED) {
                if (dy > touchSlop && dy >= dx) {
                    direction = VERTICAL;
                    setPressed(false);
                    setVisualWeight(committedWeight.doubleValue());
                    updatePreview(committedWeight);
                    disallowParentIntercept(false);
                } else if (dx > touchSlop && dx > dy) {
                    direction = HORIZONTAL;
                }
            }
            if (direction == HORIZONTAL) previewDrag(x);
            if (action == MotionEvent.ACTION_UP) {
                boolean horizontal = direction == HORIZONTAL;
                BigDecimal next = horizontal ? previewWeight : committedWeight;
                finishTracking();
                setVisualWeight(next.doubleValue());
                if (horizontal) performClick();
                commitWeight(next);
            }
            return true;
        }
        return true;
    }

    private void previewDrag(float x) {
        double delta = (downX - x) / dragTickSpacing;
        long rounded = (long) Math.copySign(Math.floor(Math.abs(delta) + .5d), delta);
        int steps = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, rounded));
        BigDecimal next = adjustedWeight(downWeight, steps);
        double minimum = Math.min(downWeight.doubleValue(), WeightRulerValue.MIN_ADJUSTABLE.doubleValue());
        double maximum = Math.max(downWeight.doubleValue(), WeightRulerValue.MAX_ADJUSTABLE.doubleValue());
        setVisualWeight(Math.max(minimum, Math.min(maximum, downWeight.doubleValue() + delta / 10d)));
        updatePreview(next);
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private void setVisualWeight(double value) {
        if (Double.compare(visualWeight, value) == 0) return;
        visualWeight = value;
        invalidate();
    }

    private void updatePreview(BigDecimal next) {
        boolean changed = previewWeight == null || previewWeight.compareTo(next) != 0;
        previewWeight = next;
        invalidate();
        if (changed && onPreviewChanged != null) onPreviewChanged.accept(next);
    }

    private boolean commitWeight(BigDecimal next) {
        if (!isEnabled()) return false;
        finishTracking();
        boolean changed = committedWeight.compareTo(next) != 0;
        committedWeight = next;
        setVisualWeight(next.doubleValue());
        updatePreview(next);
        invalidate();
        if (changed) {
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
            onCommitted.accept(next);
        }
        return changed;
    }

    private void finishTracking() {
        gestureActive = false;
        blockedGesture = false;
        direction = UNDECIDED;
        activePointer = NO_POINTER;
        downWeight = null;
        setPressed(false);
        disallowParentIntercept(false);
    }

    private void cancelGesture() {
        finishTracking();
        if (committedWeight != null) {
            setVisualWeight(committedWeight.doubleValue());
            updatePreview(committedWeight);
        }
    }

    private void disallowParentIntercept(boolean disallow) {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(disallow);
    }

    @Override public void setEnabled(boolean enabled) {
        if (!enabled) cancelGesture();
        super.setEnabled(enabled);
        invalidate();
    }

    @Override protected void onDetachedFromWindow() { cancelGesture(); super.onDetachedFromWindow(); }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) cancelGesture();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) cancelGesture();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        edgeFadeWidth = Math.min(d(32), Math.max(0, (right() - left()) / 4f));
        leftEdgeFade = edgeFadeWidth > 0 ? new LinearGradient(left(), 0, left() + edgeFadeWidth, 0,
                DesignUi.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP) : null;
        rightEdgeFade = edgeFadeWidth > 0 ? new LinearGradient(right() - edgeFadeWidth, 0, right(), 0,
                0x00FFFFFF, DesignUi.WHITE, Shader.TileMode.CLAMP) : null;
        if ((width != oldWidth || height != oldHeight) && gestureActive) cancelGesture();
    }

    @Override protected void onFocusChanged(boolean focused, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        if (!focused && gestureActive) cancelGesture();
        invalidate();
    }

    @Override public CharSequence getAccessibilityClassName() { return "android.widget.SeekBar"; }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(getAccessibilityClassName());
        info.setClickable(false);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
        info.setScrollable(isEnabled());
        // The payload range also includes exact legacy values outside the adjustable .1 grid.
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, .01f, 9999.99f, committedWeight.floatValue()));
        String state = WeightRulerValue.display(committedWeight) + "킬로그램";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) info.setStateDescription(state);
        else info.setContentDescription("체중 조절, " + state + ", 0.1킬로그램 단위");
        if (isEnabled()) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            if (committedWeight.compareTo(WeightRulerValue.MIN_ADJUSTABLE) > 0)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (committedWeight.compareTo(WeightRulerValue.MAX_ADJUSTABLE) < 0)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        }
    }

    @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
        super.onInitializeAccessibilityEvent(event);
        event.setClassName(getAccessibilityClassName());
        if (committedWeight != null) event.getText().add(WeightRulerValue.display(committedWeight) + "킬로그램");
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            return adjustSteps(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : -1);
        }
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()) {
            if (!isEnabled() || arguments == null
                    || !arguments.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) return false;
            float value = arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
            if (!Float.isFinite(value)) return false;
            cancelGesture();
            return commitWeight(WeightRulerValue.snap(value));
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!isEnabled()) return false;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_MINUS || keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) {
            adjustSteps(-1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_DPAD_UP
                || keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_EQUALS
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ADD) {
            adjustSteps(1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MOVE_HOME || keyCode == KeyEvent.KEYCODE_MOVE_END) {
            cancelGesture();
            commitWeight(keyCode == KeyEvent.KEYCODE_MOVE_HOME
                    ? WeightRulerValue.MIN_ADJUSTABLE : WeightRulerValue.MAX_ADJUSTABLE);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
