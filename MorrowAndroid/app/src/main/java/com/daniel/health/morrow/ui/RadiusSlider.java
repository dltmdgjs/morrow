package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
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
import com.daniel.health.morrow.data.NearbySearchRadius;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * A discrete, custom-drawn radius bar. Dragging only previews a choice; an uninterrupted
 * release commits it once. The owner decides whether that committed choice starts a search.
 * Selection is memory-only and is never saved into a framework state parcel.
 */
@SuppressLint("ViewConstructor") // Programmatic-only: the owner must supply a selection and commit callback.
public final class RadiusSlider extends View {
    private static final int NO_POINTER = -1;
    private static final int UNDECIDED = 0, HORIZONTAL = 1, VERTICAL = 2;
    private static final int ALL_LABELS = 0, COMPACT_LABELS = 1, TWO_ROWS = 2;
    private final int[] meters = NearbySearchRadius.optionsMeters();
    private final String[] labels = NearbySearchRadius.labels();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final int touchSlop;
    private final IntConsumer onCommittedMeters;
    private IntConsumer onPreviewChanged;
    private int committedIndex, previewIndex;
    private int activePointer = NO_POINTER, direction = UNDECIDED;
    private float downX, downY;
    private boolean gestureActive, blockedGesture;

    public RadiusSlider(Context context, int selectedMeters, IntConsumer onCommittedMeters) {
        super(context);
        committedIndex = NearbySearchRadius.indexOf(selectedMeters);
        previewIndex = committedIndex;
        this.onCommittedMeters = Objects.requireNonNull(onCommittedMeters, "Radius callback is required");
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setTag("restaurant-radius-slider");
        setContentDescription("검색 반경 선택");
        setClickable(true);
        setFocusable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setMinimumHeight(DesignUi.dp(context, 48));
        setSaveEnabled(false);
        setSaveFromParentEnabled(false);
    }

    /** Returns the committed choice, not the in-progress drag preview. */
    public int selectedMeters() { return meters[committedIndex]; }

    /** Synchronizes an owner's value without invoking the search/commit callback. */
    public void setSelectedMeters(int selectedMeters) {
        int nextIndex = NearbySearchRadius.indexOf(selectedMeters);
        finishTracking();
        committedIndex = nextIndex;
        updatePreview(nextIndex);
        invalidate();
    }

    /** Optional presentation-only updates; cancellation restores the committed choice. */
    public void setOnPreviewChanged(IntConsumer previewMeters) {
        onPreviewChanged = previewMeters;
        if (previewMeters != null) previewMeters.accept(meters[previewIndex]);
    }

    private float d(float value) { return value * getResources().getDisplayMetrics().density; }
    private float sp(float value) { return value * getResources().getDisplayMetrics().scaledDensity; }
    private float innerWidth(int width) { return Math.max(0, width - getPaddingLeft() - getPaddingRight()); }
    private float trackInset(int width) { return Math.min(d(24), innerWidth(width) / 4f); }
    private float trackLeft(int width) { return getPaddingLeft() + trackInset(width); }
    private float trackRight(int width) { return width - getPaddingRight() - trackInset(width); }
    private float position(int index, int width) {
        float left = trackLeft(width);
        return left + (trackRight(width) - left) * index / (meters.length - 1f);
    }

    private void prepareLabelPaint(boolean selected) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(selected ? medium : regular);
        paint.setTextSize(sp(12));
    }

    private float labelCenter(int index, int width, float textWidth) {
        float left = getPaddingLeft() + d(2) + textWidth / 2f;
        float right = width - getPaddingRight() - d(2) - textWidth / 2f;
        if (right < left) return (getPaddingLeft() + width - getPaddingRight()) / 2f;
        return Math.max(left, Math.min(position(index, width), right));
    }

    /** Use the widest font for every label so dragging never changes row height. */
    private float labelWidth(int index) {
        prepareLabelPaint(true);
        float boldWidth = paint.measureText(labels[index]);
        prepareLabelPaint(false);
        return Math.max(boldWidth, paint.measureText(labels[index]));
    }

    private boolean labelsFit(int width, int[] indices) {
        float previousRight = -Float.MAX_VALUE;
        for (int index : indices) {
            float textWidth = labelWidth(index);
            float center = labelCenter(index, width, textWidth);
            if (center - textWidth / 2f < previousRight + d(4)) return false;
            previousRight = center + textWidth / 2f;
        }
        return true;
    }

    private int labelMode(int width) {
        int[] all = new int[meters.length];
        for (int i = 0; i < all.length; i++) all[i] = i;
        if (labelsFit(width, all)) return ALL_LABELS;
        // Large text keeps endpoints plus the current choice, never a cramped seven-label row.
        for (int i = 1; i < meters.length - 1; i++) {
            if (!labelsFit(width, new int[] {0, i, meters.length - 1})) return TWO_ROWS;
        }
        return COMPACT_LABELS;
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(Math.max(getSuggestedMinimumWidth(), Math.round(d(280))
                + getPaddingLeft() + getPaddingRight()), widthMeasureSpec);
        prepareLabelPaint(false);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float lineHeight = (float) Math.ceil(metrics.descent - metrics.ascent);
        float desiredHeight = getPaddingTop() + d(44) + lineHeight + d(10) + getPaddingBottom();
        if (labelMode(width) == TWO_ROWS) desiredHeight += lineHeight + d(8);
        int height = Math.max(getSuggestedMinimumHeight(), Math.round(desiredHeight));
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = trackLeft(getWidth()), right = trackRight(getWidth());
        float y = getPaddingTop() + d(24), thumbX = position(previewIndex, getWidth());
        int opacity = isEnabled() ? 255 : 110;
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(d(4));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(DesignUi.LINE);
        paint.setAlpha(opacity);
        canvas.drawLine(left, y, right, y, paint);
        paint.setColor(DesignUi.BLUE);
        paint.setAlpha(opacity);
        if (thumbX > left) canvas.drawLine(left, y, thumbX, y, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < meters.length; i++) {
            paint.setColor(i <= previewIndex ? DesignUi.BLUE : DesignUi.MUTED);
            paint.setAlpha(i <= previewIndex ? opacity : Math.round(opacity * .48f));
            canvas.drawCircle(position(i, getWidth()), y, d(2.5f), paint);
        }
        paint.setColor(DesignUi.SOFT);
        paint.setAlpha(opacity);
        canvas.drawCircle(thumbX, y, d(isPressed() ? 17 : 14), paint);
        paint.setColor(DesignUi.WHITE);
        paint.setAlpha(opacity);
        canvas.drawCircle(thumbX, y, d(10), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(d(2.5f));
        paint.setColor(DesignUi.BLUE);
        paint.setAlpha(opacity);
        canvas.drawCircle(thumbX, y, d(10), paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(thumbX, y, d(3), paint);

        prepareLabelPaint(false);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baseline = getPaddingTop() + d(44) - metrics.ascent;
        int mode = labelMode(getWidth());
        if (mode == ALL_LABELS) {
            for (int i = 0; i < meters.length; i++) drawLabel(canvas, i, baseline, false);
        } else {
            drawLabel(canvas, 0, baseline, false);
            drawLabel(canvas, meters.length - 1, baseline, false);
            if (previewIndex > 0 && previewIndex < meters.length - 1) {
                float selectedBaseline = mode == TWO_ROWS
                        ? baseline + (float) Math.ceil(metrics.descent - metrics.ascent) + d(8) : baseline;
                drawLabel(canvas, previewIndex, selectedBaseline, mode == TWO_ROWS);
            }
        }
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(d(1.5f));
            paint.setColor(DesignUi.BLUE);
            paint.setAlpha(opacity);
            canvas.drawRoundRect(d(1), d(1), getWidth() - d(1), getHeight() - d(1), d(12), d(12), paint);
        }
        paint.setAlpha(255);
    }

    private void drawLabel(Canvas canvas, int index, float baseline, boolean centeredRow) {
        prepareLabelPaint(index == previewIndex);
        paint.setColor(index == previewIndex ? DesignUi.BLUE : DesignUi.MUTED);
        paint.setAlpha(isEnabled() ? 255 : 110);
        float center = centeredRow ? (getPaddingLeft() + getWidth() - getPaddingRight()) / 2f
                : labelCenter(index, getWidth(), paint.measureText(labels[index]));
        canvas.drawText(labels[index], center, baseline, paint);
    }

    private int indexAt(float x) {
        float left = trackLeft(getWidth()), length = trackRight(getWidth()) - left;
        if (length <= 0) return committedIndex;
        return Math.max(0, Math.min(meters.length - 1, Math.round((x - left) / length * (meters.length - 1))));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelGesture();
            if (event.getPointerCount() != 1) { blockedGesture = true; return true; }
            gestureActive = true;
            blockedGesture = false;
            activePointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            direction = UNDECIDED;
            setPressed(true);
            disallowParentIntercept(true);
            updatePreview(indexAt(downX));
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
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
            if (direction == UNDECIDED) {
                if (dy > touchSlop && dy >= dx) {
                    direction = VERTICAL;
                    setPressed(false);
                    updatePreview(committedIndex);
                    disallowParentIntercept(false);
                } else if (dx > touchSlop && dx > dy) {
                    direction = HORIZONTAL;
                }
            }
            if (direction != VERTICAL) updatePreview(indexAt(x));
            if (action == MotionEvent.ACTION_UP) {
                boolean vertical = direction == VERTICAL;
                int nextIndex = vertical ? committedIndex : previewIndex;
                // Clear all touch state before the callback, which may replace/detach this view.
                finishTracking();
                if (!vertical) performClick();
                commitIndex(nextIndex);
            }
            return true;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private void updatePreview(int nextIndex) {
        if (previewIndex == nextIndex) return;
        previewIndex = nextIndex;
        invalidate();
        if (onPreviewChanged != null) onPreviewChanged.accept(meters[nextIndex]);
    }

    private boolean commitIndex(int nextIndex) {
        if (!isEnabled() || nextIndex < 0 || nextIndex >= meters.length) return false;
        finishTracking();
        boolean changed = nextIndex != committedIndex;
        committedIndex = nextIndex;
        updatePreview(nextIndex);
        invalidate();
        if (changed) {
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
            onCommittedMeters.accept(meters[nextIndex]);
        }
        return true;
    }

    private void finishTracking() {
        gestureActive = false;
        blockedGesture = false;
        direction = UNDECIDED;
        activePointer = NO_POINTER;
        setPressed(false);
        disallowParentIntercept(false);
    }

    private void cancelGesture() {
        finishTracking();
        updatePreview(committedIndex);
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
        if (width != oldWidth && gestureActive) cancelGesture();
    }

    @Override protected void onFocusChanged(boolean focused, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        invalidate();
    }

    @Override public CharSequence getAccessibilityClassName() { return "android.widget.SeekBar"; }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(getAccessibilityClassName());
        // Adjustment actions are the interaction; a no-op generic click is not useful here.
        info.setClickable(false);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
        info.setScrollable(isEnabled());
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, meters.length - 1, committedIndex));
        String state = "반경 " + labels[committedIndex];
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) info.setStateDescription(state);
        else info.setContentDescription("검색 반경 선택, " + state);
        if (isEnabled()) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            if (committedIndex > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            if (committedIndex < meters.length - 1) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        }
    }

    @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
        super.onInitializeAccessibilityEvent(event);
        event.setClassName(getAccessibilityClassName());
        event.getText().add("반경 " + labels[committedIndex]);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            if (!isEnabled()) return false;
            cancelGesture();
            return commitIndex(committedIndex + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : -1));
        }
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()) {
            if (!isEnabled() || arguments == null
                    || !arguments.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) return false;
            float value = arguments.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, Float.NaN);
            if (Float.isNaN(value) || Float.isInfinite(value)) return false;
            cancelGesture();
            return commitIndex(Math.max(0, Math.min(meters.length - 1, Math.round(value))));
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!isEnabled()) return false;
        int nextIndex;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MINUS) nextIndex = committedIndex - 1;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_PLUS
                || keyCode == KeyEvent.KEYCODE_EQUALS) nextIndex = committedIndex + 1;
        else if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) nextIndex = 0;
        else if (keyCode == KeyEvent.KEYCODE_MOVE_END) nextIndex = meters.length - 1;
        else return super.onKeyDown(keyCode, event);
        cancelGesture();
        return commitIndex(nextIndex);
    }
}
