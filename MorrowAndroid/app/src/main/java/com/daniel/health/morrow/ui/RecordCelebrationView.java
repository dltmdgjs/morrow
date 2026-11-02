package com.daniel.health.morrow.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.text.LineBreaker;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A short, non-modal record-save acknowledgment. The presenter owns date/account policy and
 * attaches this wrap-content view above the current screen; this class never reads records.
 * All presentation methods are called on the main thread. No sound, vibration, or saved state.
 */
public class RecordCelebrationView extends FrameLayout {
    private static final long MESSAGE_DURATION_MS = 2_800L;
    private static final long ACCESSIBLE_DURATION_MS = 5_000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LinearLayout surface;
    private final FrameLayout iconSurface;
    private final IconView icon;
    private final TextView title;
    private final TextView subtitle;
    private final Sparks sparks;
    private final Runnable expire = this::dismiss;
    private ValueAnimator particleAnimator;
    private Runnable dismissed;
    private boolean active;
    private boolean celebrating;

    // Constant value 1 is inlined; TextView supports this strategy since API 23.
    @SuppressLint("InlinedApi")
    public RecordCelebrationView(Context context) {
        super(context);
        setTag("record-save-feedback");
        setVisibility(GONE);
        setSaveEnabled(false);
        setClipChildren(true);
        setClipToPadding(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_NONE);
        setFocusable(false);
        setClickable(false);
        setElevation(DesignUi.dp(context, 5));

        surface = DesignUi.row(context);
        surface.setPadding(dp(14), dp(13), dp(24), dp(13));
        surface.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(surface, new FrameLayout.LayoutParams(-1, -2));

        iconSurface = new FrameLayout(context);
        icon = new IconView(context, "check", DesignUi.BLUE);
        iconSurface.addView(icon, new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER));
        surface.addView(iconSurface, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout copy = DesignUi.column(context);
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, -2, 1f);
        copyParams.leftMargin = dp(12);
        surface.addView(copy, copyParams);
        title = DesignUi.text(context, "", 16, DesignUi.INK, true);
        title.setTag("record-feedback-title");
        title.setBreakStrategy(LineBreaker.BREAK_STRATEGY_HIGH_QUALITY);
        copy.addView(title, new LinearLayout.LayoutParams(-1, -2));
        subtitle = DesignUi.text(context, "", 12, DesignUi.MUTED, false);
        subtitle.setTag("record-feedback-subtitle");
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-1, -2);
        subtitleParams.topMargin = dp(4);
        copy.addView(subtitle, subtitleParams);

        sparks = new Sparks(context);
        sparks.setTag("record-feedback-sparks");
        sparks.setVisibility(GONE);
        sparks.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(sparks, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Attach before calling show; a detached presentation never starts again on reattachment. */
    public void show(String heading, String supporting, boolean celebrate, boolean milestone,
                     Runnable onDismissed) {
        dismiss();
        boolean accessible = accessibilityMode();
        boolean motion = motionAllowed() && !accessible;
        celebrating = celebrate && motion && isAttachedToWindow();
        dismissed = onDismissed;
        title.setText(heading == null ? "" : heading);
        subtitle.setText(supporting == null ? "" : supporting);
        subtitle.setVisibility(supporting == null || supporting.trim().isEmpty() ? GONE : VISIBLE);
        surface.setBackground(DesignUi.round(getContext(), celebrating ? DesignUi.SOFT : DesignUi.WHITE,
                18, celebrating ? 0 : DesignUi.LINE));
        iconSurface.setBackground(DesignUi.round(getContext(), celebrating ? 0xFFDCE5FF : DesignUi.SOFT,
                14, 0));
        icon.setIcon(celebrating ? "fire" : "check");
        icon.setIconColor(DesignUi.BLUE);
        setContentDescription(title.getText() + (subtitle.getVisibility() == VISIBLE
                ? ". " + subtitle.getText() : ""));
        setVisibility(VISIBLE);
        active = true;
        setAlpha(1f);
        setTranslationY(0f);
        if (motion && isAttachedToWindow()) {
            setAlpha(0f);
            setTranslationY(-dp(6));
            animate().alpha(1f).translationY(0f).setDuration(150L)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        if (celebrating) startSparks(milestone);
        // A single parent announcement avoids reading each decorative child separately.
        if (accessible && isAttachedToWindow()) announceForAccessibility(getContentDescription());
        handler.postDelayed(expire, accessible ? ACCESSIBLE_DURATION_MS : MESSAGE_DURATION_MS);
    }

    public boolean isCelebrating() { return active && celebrating; }

    /** Idempotent: dismissal, hiding, expiry, and detachment share one completion callback. */
    public void dismiss() {
        handler.removeCallbacks(expire);
        animate().cancel();
        if (particleAnimator != null) {
            particleAnimator.removeAllListeners();
            particleAnimator.removeAllUpdateListeners();
            particleAnimator.cancel();
            particleAnimator = null;
        }
        sparks.setVisibility(GONE);
        sparks.progress = 0f;
        celebrating = false;
        boolean wasActive = active;
        active = false;
        setAlpha(1f);
        setTranslationY(0f);
        setVisibility(GONE);
        Runnable callback = dismissed;
        dismissed = null;
        if (wasActive && callback != null) callback.run();
    }

    /** Protected hooks allow isolated tests without changing the device's accessibility settings. */
    protected boolean motionAllowed() { return ValueAnimator.areAnimatorsEnabled(); }

    protected boolean accessibilityMode() {
        AccessibilityManager manager = (AccessibilityManager) getContext()
                .getSystemService(Context.ACCESSIBILITY_SERVICE);
        return manager != null && manager.isEnabled() && manager.isTouchExplorationEnabled();
    }

    @Override protected void onDetachedFromWindow() {
        dismiss();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (active && visibility != VISIBLE) dismiss();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (active && visibility != VISIBLE) dismiss();
    }

    private void startSparks(boolean milestone) {
        sparks.milestone = milestone;
        sparks.progress = 0f;
        sparks.setVisibility(VISIBLE);
        particleAnimator = ValueAnimator.ofFloat(0f, 1f);
        particleAnimator.setDuration(1_000L);
        particleAnimator.setInterpolator(new DecelerateInterpolator());
        particleAnimator.addUpdateListener(value -> {
            sparks.progress = (float) value.getAnimatedValue();
            sparks.invalidate();
        });
        particleAnimator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                sparks.setVisibility(GONE);
                particleAnimator = null;
            }
        });
        particleAnimator.start();
    }

    private int dp(float value) { return DesignUi.dp(getContext(), value); }

    /** Deterministic, small edge accents; nothing crosses text or escapes the card's bounds. */
    private static final class Sparks extends View {
        private static final int GOLD = Color.rgb(223, 167, 61);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress;
        private boolean milestone;

        Sparks(Context context) { super(context); setClickable(false); setFocusable(false); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (progress <= 0f || progress >= 1f) return;
            float density = getResources().getDisplayMetrics().density;
            int count = milestone ? 12 : 8;
            float fade = Math.min(1f, progress * 6f) * (1f - progress);
            paint.setStrokeWidth(1.7f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int index = 0; index < count; index++) {
                boolean right = index % 2 == 1;
                int lane = index / 2;
                float startX = right ? getWidth() - 12f * density : 12f * density;
                float startY = (10f + lane * (milestone ? 6f : 8f)) * density;
                float movement = (milestone ? 8f : 6f) * density * progress;
                float x = startX + (right ? -1 : 1) * movement;
                float y = startY + (lane % 2 == 0 ? -1 : 1) * 5f * density * progress;
                paint.setColor(index % 3 == 0 ? GOLD : DesignUi.BLUE);
                paint.setAlpha(Math.round(190f * fade));
                if (index % 3 == 0) canvas.drawCircle(x, y, 1.6f * density, paint);
                else {
                    float length = (2.4f + (lane % 2)) * density;
                    canvas.drawLine(x, y, x + (right ? -length : length), y - length, paint);
                }
            }
            paint.setAlpha(255);
        }
    }
}
