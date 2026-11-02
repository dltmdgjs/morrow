package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.daniel.health.morrow.R;
import java.util.Objects;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Mission-only confirmation: custom centered surface, with neutral left and completion right. */
public final class MissionCompletionDialog {
    private MissionCompletionDialog() { }

    public static Dialog show(Context context, String missionTitle, Runnable confirm) {
        Objects.requireNonNull(confirm, "confirm");
        Dialog dialog = new Dialog(context, R.style.Theme_Morrow_MissionCompletion);
        dialog.setCanceledOnTouchOutside(false);
        boolean[] resolved = {false};
        Runnable cancel = () -> { resolved[0] = true; dialog.cancel(); };
        CenteredRoot root = new CenteredRoot(context);
        root.setTag("mission-completion-root");
        root.setFocusableInTouchMode(true);
        root.setOnClickListener(view -> cancel.run());

        DialogSurface surface = new DialogSurface(context);
        surface.setTag("mission-completion-dialog");
        surface.setPadding(dp(context, 20), dp(context, 12), dp(context, 20), dp(context, 20));
        surface.setBackground(round(context, WHITE, 24, 0));
        surface.setClipToOutline(true);
        surface.setOnClickListener(view -> { });
        ViewCompat.setAccessibilityPaneTitle(surface, context.getString(R.string.mission_confirm_title));
        root.addView(surface, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.surface = surface;

        LinearLayout header = row(context);
        TextView heading = text(context, context.getString(R.string.mission_confirm_title), 20, INK, true);
        heading.setTag("mission-completion-title"); ViewCompat.setAccessibilityHeading(heading, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        IconButton close = new IconButton(context, "close", "미션 완료 확인 닫기", cancel);
        close.setTag("mission-completion-close");
        header.addView(close, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));

        ScrollView scroll = new ScrollView(context);
        scroll.setTag("mission-completion-scroll"); scroll.setVerticalScrollBarEnabled(false);
        scroll.setNestedScrollingEnabled(false); scroll.setFillViewport(false);
        TextView message = text(context, missionTitle == null ? "" : missionTitle, 15, MUTED, false);
        message.setTag("mission-completion-message");
        message.setPadding(0, dp(context, 8), 0, dp(context, 20));
        scroll.addView(message, new ScrollView.LayoutParams(-1, -2));

        LinearLayout actions = row(context);
        actions.setTag("mission-completion-actions"); actions.setBaselineAligned(false);
        // Use identical custom surfaces/touch bounds; only their tones differ.
        ActionButton negative = button(context, context.getString(R.string.mission_confirm_cancel), true, cancel);
        negative.setId(android.R.id.button2); negative.setTag("mission-completion-cancel");
        negative.setTone(WHITE, INK, LINE);
        ActionButton positive = button(context, context.getString(R.string.mission_confirm_action), true, () -> {
            if (resolved[0] || !dialog.isShowing()) return;
            resolved[0] = true; dialog.dismiss(); confirm.run();
        });
        positive.setId(android.R.id.button1); positive.setTag("mission-completion-confirm");
        for (ActionButton action : new ActionButton[]{negative, positive}) {
            action.setPadding(dp(context, 8), dp(context, 12), dp(context, 8), dp(context, 12));
            action.setMinimumWidth(0);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            if (action == positive) params.leftMargin = dp(context, 12);
            actions.addView(action, params);
        }
        surface.bind(header, scroll, actions);
        dialog.setContentView(root);
        dialog.setOnDismissListener(ignored -> resolved[0] = true);
        Window window = Objects.requireNonNull(dialog.getWindow());
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.45f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        dialog.show();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.setGravity(Gravity.CENTER);
        ViewCompat.requestApplyInsets(root); root.requestFocus();
        return dialog;
    }

    /** Derive bounds on every measure so rotation and resized windows never retain old pixels. */
    private static final class CenteredRoot extends FrameLayout {
        private DialogSurface surface;
        CenteredRoot(Context context) { super(context); }
        @Override protected void onMeasure(int width, int height) {
            int availableWidth = Math.max(0, MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight() - dp(getContext(), 48));
            int availableHeight = Math.max(0, MeasureSpec.getSize(height) - getPaddingTop() - getPaddingBottom() - dp(getContext(), 32));
            surface.getLayoutParams().width = Math.min(dp(getContext(), 400), availableWidth);
            surface.maximumHeight = Math.min(availableHeight, Math.round(availableHeight * .88f));
            super.onMeasure(width, height);
        }
    }

    /** Reserve the fixed header and both actions first; only an overflowing mission name scrolls. */
    private static final class DialogSurface extends ViewGroup {
        private View header, body, actions;
        private int maximumHeight;
        DialogSurface(Context context) { super(context); }
        void bind(View header, View body, View actions) {
            this.header = header; this.body = body; this.actions = actions;
            addView(header, new LayoutParams(-1, -2));
            addView(body, new LayoutParams(-1, -2));
            addView(actions, new LayoutParams(-1, -2));
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int cap = Math.min(maximumHeight, MeasureSpec.getSize(heightSpec));
            int innerWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight());
            int remaining = Math.max(0, cap - getPaddingTop() - getPaddingBottom());
            int exactWidth = MeasureSpec.makeMeasureSpec(innerWidth, MeasureSpec.EXACTLY);
            header.measure(exactWidth, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST));
            remaining = Math.max(0, remaining - header.getMeasuredHeight());
            actions.measure(exactWidth, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST));
            remaining = Math.max(0, remaining - actions.getMeasuredHeight());
            body.measure(exactWidth, MeasureSpec.makeMeasureSpec(remaining, MeasureSpec.AT_MOST));
            setMeasuredDimension(width, getPaddingTop() + header.getMeasuredHeight() + body.getMeasuredHeight()
                    + actions.getMeasuredHeight() + getPaddingBottom());
        }
        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int y = getPaddingTop(), x = getPaddingLeft();
            for (View child : new View[]{header, body, actions}) {
                child.layout(x, y, x + child.getMeasuredWidth(), y + child.getMeasuredHeight());
                y += child.getMeasuredHeight();
            }
        }
    }
}
