package com.daniel.health.morrow.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * A memory-only, variable-height horizontal deck. Only the selected card and, while moving,
 * one neighbour exist. The owner keeps selection state and disposes photo work via release.
 */
public final class SwipeCardDeck extends FrameLayout {
    private static final int NO_POINTER = -1;
    private static final int UNDECIDED = 0, HORIZONTAL = 1, VERTICAL = 2;
    private final int touchSlop, minimumFling, maximumFling;
    private final float cardGap;
    private final String cardTag, accessibilityLabel;
    private IntFunction<View> factory;
    private Consumer<View> release;
    private IntConsumer selected;
    private View current, neighbour;
    private int itemCount, index = -1, neighbourIndex = -1;
    private ValueAnimator animator;
    private int animationGeneration;
    private int activePointer = NO_POINTER, direction = UNDECIDED;
    private float downX, downY, displacement;
    private boolean gestureActive, blockedGesture, cancellingTouch, disposed;
    private VelocityTracker velocity;
    private MotionEvent lastTouch;

    public SwipeCardDeck(Context context) {
        this(context, "restaurant", "식당");
    }

    /** Separate identities allow a menu deck inside a restaurant without ambiguous tags or speech. */
    public SwipeCardDeck(Context context, String tagPrefix, String accessibilityLabel) {
        super(context);
        cardTag = Objects.requireNonNull(tagPrefix, "Tag prefix is required") + "-swipe-card";
        this.accessibilityLabel = Objects.requireNonNull(accessibilityLabel, "Accessibility label is required");
        ViewConfiguration configuration = ViewConfiguration.get(context);
        touchSlop = configuration.getScaledTouchSlop();
        minimumFling = Math.max(configuration.getScaledMinimumFlingVelocity(), DesignUi.dp(context, 550));
        maximumFling = configuration.getScaledMaximumFlingVelocity();
        cardGap = DesignUi.dp(context, 14);
        setTag(tagPrefix + "-swipe-deck");
        setSaveEnabled(false);
        setSaveFromParentEnabled(false);
        setClipChildren(true);
        setClipToPadding(false);
        setFocusable(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** Replaces the dataset without emitting a selection event for its initial position. */
    public void bind(int count, int selectedIndex, IntFunction<View> factory,
                     Consumer<View> release, IntConsumer selected) {
        if (count < 0) throw new IllegalArgumentException("Card count must not be negative");
        if (count > 0) Objects.requireNonNull(factory, "Card factory is required");
        cancelInteraction();
        releaseAll();
        this.factory = factory;
        this.release = release;
        this.selected = selected;
        itemCount = count;
        index = count == 0 ? -1 : Math.max(0, Math.min(selectedIndex, count - 1));
        disposed = false;
        if (index >= 0) {
            current = createCard(index, true);
            addView(current);
        }
        requestLayout();
    }

    /** Invalid positions are ignored. Selecting the current card also cancels a pending swipe. */
    public void select(int nextIndex, boolean animate) {
        if (disposed || nextIndex < 0 || nextIndex >= itemCount) return;
        cancelInteraction();
        if (nextIndex == index) return;
        settleTo(nextIndex, animate && Math.abs(nextIndex - index) == 1);
    }

    public int selectedIndex() { return index; }
    public int count() { return itemCount; }

    /** Never writes cards, photos or selection into a framework saved-state parcel. */
    public void dispose() {
        cancelInteraction();
        releaseAll();
        factory = null;
        release = null;
        selected = null;
        itemCount = 0;
        index = -1;
        disposed = true;
        requestLayout();
    }

    private View createCard(int position, boolean isSelected) {
        View card = Objects.requireNonNull(factory.apply(position), "Card factory returned null");
        if (card.getParent() != null) throw new IllegalArgumentException("Card already has a parent");
        card.setLayoutParams(new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        card.setSaveEnabled(false);
        card.setSaveFromParentEnabled(false);
        card.setTag(isSelected ? cardTag : cardTag + "-preview");
        card.setImportantForAccessibility(isSelected ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return card;
    }

    private boolean ensureNeighbour(int nextIndex) {
        if (nextIndex < 0 || nextIndex >= itemCount || nextIndex == index) {
            releaseNeighbour();
            return false;
        }
        if (neighbour != null && neighbourIndex == nextIndex) return true;
        releaseNeighbour();
        neighbour = createCard(nextIndex, false);
        neighbourIndex = nextIndex;
        addView(neighbour, 0);
        neighbour.setTranslationX((nextIndex > index ? 1 : -1) * travel());
        neighbour.setScaleX(.98f);
        neighbour.setScaleY(.98f);
        return true;
    }

    private float travel() {
        return Math.max(1, getWidth() - getPaddingLeft() - getPaddingRight()) + cardGap;
    }

    private void applyMovement(float distance) {
        displacement = distance;
        if (current == null) return;
        float fraction = Math.min(1f, Math.abs(distance) / travel());
        current.setTranslationX(distance);
        current.setScaleX(1f - .02f * fraction);
        current.setScaleY(1f - .02f * fraction);
        if (neighbour != null) {
            neighbour.setTranslationX((neighbourIndex > index ? 1 : -1) * travel() + distance);
            neighbour.setScaleX(.98f + .02f * fraction);
            neighbour.setScaleY(.98f + .02f * fraction);
        }
        // Taller cards must not be clipped at selection; shorter ones leave no permanent gap.
        requestLayout();
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (current == null) return;
        int cardHeight = current.getMeasuredHeight();
        if (neighbour != null) {
            float fraction = Math.min(1f, Math.abs(displacement) / travel());
            cardHeight = Math.round(cardHeight + (neighbour.getMeasuredHeight() - cardHeight) * fraction);
        }
        int height = cardHeight + getPaddingTop() + getPaddingBottom();
        height = Math.max(getSuggestedMinimumHeight(), height);
        setMeasuredDimension(getMeasuredWidth(), resolveSizeAndState(height, heightMeasureSpec,
                getMeasuredState() << MEASURED_HEIGHT_STATE_SHIFT));
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width != oldWidth && current != null) cancelInteraction();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (disposed || !isEnabled() || current == null) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelInteraction();
            gestureActive = true;
            blockedGesture = false;
            activePointer = event.getPointerId(0);
            downX = event.getX();
            downY = event.getY();
            direction = UNDECIDED;
            velocity = VelocityTracker.obtain();
            // Only defer the parent's first movement while deciding its direction. A vertical
            // gesture immediately releases this guard; horizontal swipes keep it until UP.
            disallowParentIntercept(true);
        }
        rememberTouch(event);
        if (velocity != null) velocity.addMovement(event);
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) endTracking();
        return handled;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (cancellingTouch) return false;
        if (!isEnabled()) return true;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) return false;
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            blockMultiTouch();
            return true;
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP)
            return direction == HORIZONTAL || blockedGesture;
        if (action != MotionEvent.ACTION_MOVE) return direction == HORIZONTAL || blockedGesture;
        int previousDirection = direction;
        resolveDirection(event);
        // The first intercepted MOVE is delivered to the child as CANCEL, not necessarily to
        // our onTouchEvent. Apply it here so a short DOWN/MOVE/UP sequence can still swipe.
        if (previousDirection != HORIZONTAL && direction == HORIZONTAL && !blockedGesture)
            updateDrag(event);
        // ViewGroup sends ACTION_CANCEL to the original child when this first becomes true.
        return direction == HORIZONTAL || blockedGesture;
    }

    private void resolveDirection(MotionEvent event) {
        if (!gestureActive || blockedGesture || direction != UNDECIDED) return;
        int pointer = event.findPointerIndex(activePointer);
        if (pointer < 0) { blockMultiTouch(); return; }
        float dx = Math.abs(event.getX(pointer) - downX);
        float dy = Math.abs(event.getY(pointer) - downY);
        if (dx > touchSlop && dx > 1.2f * dy) {
            direction = HORIZONTAL;
            disallowParentIntercept(true);
        } else if (dy > touchSlop) {
            direction = VERTICAL;
            disallowParentIntercept(false);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (cancellingTouch) return true;
        if (disposed || !isEnabled() || current == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true; // Background drags work too; clickable descendants receive their own DOWN.
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                blockMultiTouch();
                return true;
            case MotionEvent.ACTION_MOVE:
                resolveDirection(event);
                if (direction == HORIZONTAL && !blockedGesture) updateDrag(event);
                return true;
            case MotionEvent.ACTION_UP:
                if (direction == HORIZONTAL && !blockedGesture) finishSwipe();
                else if (!blockedGesture) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (direction == HORIZONTAL || blockedGesture) settleTo(index, true);
                return true;
            default:
                return true;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }

    private void updateDrag(MotionEvent event) {
        int pointer = event.findPointerIndex(activePointer);
        if (pointer < 0) { blockMultiTouch(); return; }
        float raw = event.getX(pointer) - downX;
        int nextIndex = raw < 0 ? index + 1 : index - 1;
        if (ensureNeighbour(nextIndex)) applyMovement(Math.max(-travel(), Math.min(raw, travel())));
        else applyMovement(Math.max(-DesignUi.dp(getContext(), 42),
                Math.min(raw * .18f, DesignUi.dp(getContext(), 42))));
    }

    private void finishSwipe() {
        float velocityX = 0, velocityY = 0;
        if (velocity != null && activePointer != NO_POINTER) {
            velocity.computeCurrentVelocity(1000, maximumFling);
            velocityX = velocity.getXVelocity(activePointer);
            velocityY = velocity.getYVelocity(activePointer);
        }
        float threshold = Math.max(touchSlop * 2f, Math.min(travel() * .24f, DesignUi.dp(getContext(), 96)));
        boolean distancePassed = Math.abs(displacement) >= threshold;
        boolean flingPassed = Math.abs(displacement) >= touchSlop * 2f && Math.abs(velocityX) >= minimumFling
                && Math.abs(velocityX) > Math.abs(velocityY) * 1.2f
                && Math.signum(velocityX) == Math.signum(displacement);
        int target = neighbour != null && (distancePassed || flingPassed) ? neighbourIndex : index;
        settleTo(target, true);
    }

    private void blockMultiTouch() {
        blockedGesture = true;
        direction = VERTICAL;
        activePointer = NO_POINTER;
        cancelAnimation();
        resetMovement();
        disallowParentIntercept(false);
    }

    private void settleTo(int target, boolean animate) {
        cancelAnimation();
        if (target != index && !ensureNeighbour(target)) return;
        float destination = target == index ? 0 : (target > index ? -travel() : travel());
        if (!animate || !isShown() || !isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()
                || Math.abs(displacement - destination) < .5f) {
            completeSelection(target);
            return;
        }
        final int generation = ++animationGeneration;
        ValueAnimator movement = ValueAnimator.ofFloat(displacement, destination);
        animator = movement;
        movement.setDuration(Math.max(150, Math.min(270, Math.round(240f * Math.abs(destination - displacement) / travel()))));
        movement.setInterpolator(new DecelerateInterpolator(1.35f));
        movement.addUpdateListener(value -> {
            if (animator == value && generation == animationGeneration && current != null)
                applyMovement((float) value.getAnimatedValue());
        });
        movement.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator != animation || generation != animationGeneration) return;
                animator = null;
                completeSelection(target);
            }
        });
        movement.start();
    }

    private void completeSelection(int target) {
        if (target == index) { resetMovement(); return; }
        if (neighbour == null || neighbourIndex != target) return;
        View previous = current;
        current = neighbour;
        neighbour = null;
        neighbourIndex = -1;
        index = target;
        current.setTag(cardTag);
        current.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        current.bringToFront();
        resetMovement();
        releaseCard(previous);
        sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED);
        IntConsumer callback = selected;
        if (callback != null) callback.accept(index);
    }

    private void resetMovement() {
        displacement = 0;
        if (current != null) {
            current.setTranslationX(0);
            current.setScaleX(1);
            current.setScaleY(1);
        }
        releaseNeighbour();
        requestLayout();
    }

    private void cancelAnimation() {
        ++animationGeneration;
        ValueAnimator cancelled = animator;
        animator = null;
        if (cancelled != null) cancelled.cancel();
    }

    private void cancelInteraction() {
        cancelAnimation();
        if (gestureActive && lastTouch != null && !cancellingTouch) {
            MotionEvent cancel = MotionEvent.obtain(lastTouch);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            cancellingTouch = true;
            try { super.dispatchTouchEvent(cancel); }
            finally { cancellingTouch = false; cancel.recycle(); }
        }
        endTracking();
        resetMovement();
    }

    private void rememberTouch(MotionEvent event) {
        if (lastTouch != null) lastTouch.recycle();
        lastTouch = MotionEvent.obtain(event);
    }

    private void endTracking() {
        gestureActive = false;
        blockedGesture = false;
        direction = UNDECIDED;
        activePointer = NO_POINTER;
        disallowParentIntercept(false);
        if (velocity != null) { velocity.recycle(); velocity = null; }
        if (lastTouch != null) { lastTouch.recycle(); lastTouch = null; }
    }

    private void disallowParentIntercept(boolean disallow) {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(disallow);
    }

    private void releaseNeighbour() {
        View previous = neighbour;
        neighbour = null;
        neighbourIndex = -1;
        releaseCard(previous);
    }

    private void releaseCard(View card) {
        if (card == null) return;
        if (card.getParent() == this) removeView(card);
        if (release != null) release.accept(card);
    }

    private void releaseAll() {
        releaseNeighbour();
        View previous = current;
        current = null;
        releaseCard(previous);
    }

    @Override public void setEnabled(boolean enabled) {
        if (!enabled) cancelInteraction();
        super.setEnabled(enabled);
    }

    @Override protected void onDetachedFromWindow() {
        cancelInteraction();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != View.VISIBLE) cancelInteraction();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != View.VISIBLE) cancelInteraction();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("androidx.viewpager.widget.ViewPager");
        info.setScrollable(itemCount > 1 && isEnabled());
        if (itemCount > 0) {
            info.setContentDescription(accessibilityLabel + " " + (index + 1) + " / " + itemCount);
            info.setCollectionInfo(AccessibilityNodeInfo.CollectionInfo.obtain(1, itemCount, false));
        }
        if (isEnabled() && index > 0) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT);
        }
        if (isEnabled() && index >= 0 && index < itemCount - 1) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT);
        }
    }

    @Override public void onInitializeAccessibilityEvent(AccessibilityEvent event) {
        super.onInitializeAccessibilityEvent(event);
        event.setClassName("androidx.viewpager.widget.ViewPager");
        event.setScrollable(itemCount > 1 && isEnabled());
        event.setItemCount(itemCount);
        event.setFromIndex(index);
        event.setToIndex(index);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        boolean forward = action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                || action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.getId();
        boolean backward = action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                || action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.getId();
        if (forward || backward) return moveSelection(forward ? 1 : -1);
        return super.performAccessibilityAction(action, arguments);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return moveSelection(1);
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) return moveSelection(-1);
        return super.onKeyDown(keyCode, event);
    }

    private boolean moveSelection(int increment) {
        int next = index + increment;
        if (!isEnabled() || disposed || next < 0 || next >= itemCount) return false;
        select(next, true);
        return true;
    }
}
