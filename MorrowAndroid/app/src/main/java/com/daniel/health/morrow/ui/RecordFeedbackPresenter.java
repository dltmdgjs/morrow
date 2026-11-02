package com.daniel.health.morrow.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.daniel.health.morrow.data.RecordFeedbackPolicy;
import com.daniel.health.morrow.data.RecordFeedbackReceipts;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.remote.HealthGateway;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.BooleanSupplier;

/** Stable decor overlay: ordinary screen refreshes cannot replay or replace its animation. */
public final class RecordFeedbackPresenter {
    private final Activity activity;
    private final HealthGateway gateway;
    private final BooleanSupplier session;
    private final String scope;
    private final RecordFeedbackReceipts receipts;
    private RecordCelebrationView card;
    private int revision;

    public RecordFeedbackPresenter(Activity activity, HealthGateway gateway) {
        this.activity = activity; this.gateway = gateway; session = gateway.sessionValidity();
        scope = gateway.getBaseUrl() + "|" + gateway.memberId();
        SharedPreferences prefs = activity.getApplicationContext()
                .getSharedPreferences("morrow_record_feedback_v1", Context.MODE_PRIVATE);
        receipts = new RecordFeedbackReceipts(new RecordFeedbackReceipts.Storage() {
            public String read() { return prefs.getString("receipts", null); }
            public boolean write(String value) { return prefs.edit().putString("receipts", value).commit(); }
        });
    }

    public void show(RecordSaveEvent event) {
        if (event == null || !valid()) return;
        final int request = ++revision;
        View decor = activity.getWindow().getDecorView();
        decor.post(() -> {
            if (request != revision || !valid() || !decor.isAttachedToWindow()
                    || !(decor instanceof FrameLayout)) return;
            LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
            RecordFeedbackPolicy.Presentation copy = RecordFeedbackPolicy.present(event, today);
            RecordFeedbackReceipts.Decision decision = receipts.claim(scope, event, copy);
            if (decision == RecordFeedbackReceipts.Decision.SKIP) return;
            if (decision == RecordFeedbackReceipts.Decision.CONFIRM && copy.celebrate)
                copy = copy.withoutCelebration(event, today);
            removeCard();
            FrameLayout parent = (FrameLayout) decor;
            RecordCelebrationView showing = new RecordCelebrationView(activity); card = showing;
            int margin = DesignUi.dp(activity, 20);
            int width = Math.min(parent.getWidth() - margin * 2, DesignUi.dp(activity, 480));
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.max(1, width), -2,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            WindowInsetsCompat windowInsets = ViewCompat.getRootWindowInsets(decor);
            Insets safe = windowInsets == null ? Insets.NONE : windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            params.topMargin = safe.top + DesignUi.dp(activity, 64);
            View anchor = decor.findViewWithTag("record-feedback-anchor");
            if (anchor == null) {
                View back = decor.findViewWithTag("record-back");
                if (back != null && back.getParent() instanceof View) anchor = (View) back.getParent();
            }
            if (anchor != null && anchor.isShown()) {
                int[] xy = new int[2]; int[] origin = new int[2];
                anchor.getLocationInWindow(xy); decor.getLocationInWindow(origin);
                params.topMargin = Math.max(safe.top, xy[1] - origin[1] + anchor.getHeight()) + DesignUi.dp(activity, 8);
            }
            parent.addView(showing, params);
            showing.show(copy.title, copy.subtitle, copy.celebrate, copy.milestone, () -> {
                if (card == showing) removeCard();
            });
        });
    }

    public void onStop() { revision++; removeCard(); }
    private boolean valid() {
        return !activity.isFinishing() && !activity.isDestroyed() && gateway.hasSession() && session.getAsBoolean()
                && (!(activity instanceof androidx.lifecycle.LifecycleOwner)
                || ((androidx.lifecycle.LifecycleOwner) activity).getLifecycle().getCurrentState()
                .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED));
    }
    private void removeCard() {
        RecordCelebrationView previous = card; card = null;
        if (previous != null) {
            previous.dismiss();
            if (previous.getParent() instanceof ViewGroup) ((ViewGroup) previous.getParent()).removeView(previous);
        }
    }
}
