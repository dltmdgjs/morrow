package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import java.time.LocalDate;
import java.util.Objects;

import static com.daniel.health.morrow.ui.DesignUi.*;

/** Shared, inset-aware record surface; saving and dismissal remain the editor's responsibility. */
public final class RecordPopupLayout {
    private RecordPopupLayout() { }

    public static Screen create(AppCompatActivity activity, LocalDate date,
                                String accessibleTitle, Runnable close) {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(close, "close");
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);

        PopupRoot root = new PopupRoot(activity);
        root.setTag("record-popup-root");
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setFocusableInTouchMode(true);
        root.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);

        View scrim = new View(activity);
        scrim.setTag("record-popup-scrim");
        scrim.setBackgroundColor(0x660C1428);
        scrim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        scrim.setOnClickListener(ignored -> close.run());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        BoundedSurface surface = new BoundedSurface(activity);
        surface.setTag("record-popup-surface");
        surface.setOrientation(LinearLayout.VERTICAL);
        surface.setBackground(round(activity, BG, 24, 0));
        surface.setClipToOutline(true);
        surface.setElevation(dp(activity, 8));
        // Empty space on the sheet must never dispatch a click to its backdrop.
        surface.setOnClickListener(ignored -> { });
        ViewCompat.setAccessibilityPaneTitle(surface, accessibleTitle);
        FrameLayout.LayoutParams popup = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        popup.leftMargin = popup.rightMargin = popup.bottomMargin = dp(activity, 12);
        root.addView(surface, popup);
        root.bind(scrim, surface);

        LinearLayout header = row(activity);
        header.setTag("record-popup-header");
        header.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
        View balance = new View(activity);
        balance.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(balance, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
        TextView context = text(activity, date.toString(), 16, INK, true);
        context.setTag("record-date-context");
        context.setContentDescription("기록 날짜 " + date);
        context.setGravity(Gravity.CENTER);
        context.setSingleLine(true);
        header.addView(context, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        IconButton dismiss = new IconButton(activity, "close", "기록 팝업 닫기", close);
        dismiss.setTag("record-back");
        header.addView(dismiss, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
        surface.addView(header, new LinearLayout.LayoutParams(-1, dp(activity, 56)));

        ScrollView scroll = new ScrollView(activity);
        scroll.setTag("record-popup-scroll");
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column(activity);
        content.setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        surface.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        activity.setContentView(root);
        WindowCompat.getInsetsController(activity.getWindow(), root).setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(activity.getWindow(), root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            // IME insets already extend from the window edge: do not add the navigation bar twice.
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
        // The editor only opens the keyboard when the user selects an input.
        root.requestFocus();
        return new Screen(root, scroll, content);
    }

    /** The cap follows measured space, including split-screen, rotation and an open keyboard. */
    private static final class PopupRoot extends FrameLayout {
        private View scrim;
        private BoundedSurface surface;

        PopupRoot(Context context) { super(context); }

        void bind(View scrim, BoundedSurface surface) {
            this.scrim = scrim;
            this.surface = surface;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            if (surface != null) {
                int available = Math.max(0, MeasureSpec.getSize(heightMeasureSpec)
                        - getPaddingTop() - getPaddingBottom() - dp(getContext(), 12));
                surface.maximumHeight = Math.min(Math.round(available * .88f),
                        Math.max(0, available - dp(getContext(), 8)));
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            if (scrim != null) {
                scrim.measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
            }
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            // Insets constrain the sheet, not the dimming layer behind it.
            if (scrim != null) scrim.layout(0, 0, right - left, bottom - top);
        }
    }

    private static final class BoundedSurface extends LinearLayout {
        private int maximumHeight = Integer.MAX_VALUE;

        BoundedSurface(Context context) { super(context); }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int cap = maximumHeight;
            if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED)
                cap = Math.min(cap, MeasureSpec.getSize(heightMeasureSpec));
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
        }
    }
}
