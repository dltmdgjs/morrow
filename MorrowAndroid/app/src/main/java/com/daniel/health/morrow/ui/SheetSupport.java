package com.daniel.health.morrow.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Shared shell only: all visible sheet content is drawn from our own components. */
final class SheetSupport {
    private SheetSupport() { }
    static BottomSheetDialog open(Context context, String title, String subtitle, View body) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout page = column(context);
        WindowInsetsCompat insets = context instanceof Activity
                ? ViewCompat.getRootWindowInsets(((Activity) context).getWindow().getDecorView()) : null;
        int navigationInset = insets == null ? 0 : insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
        // Edge-to-edge dialogs can draw behind gesture navigation. Keep the final choice and
        // its full touch target above that area before measuring the expanded sheet height.
        page.setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 24) + navigationInset);
        page.setBackground(round(context, WHITE, 24, 0));
        View grip = new View(context); grip.setBackground(round(context, LINE, 3, 0));
        LinearLayout.LayoutParams gripParams = new LinearLayout.LayoutParams(dp(context, 32), dp(context, 4));
        gripParams.gravity = Gravity.CENTER_HORIZONTAL; page.addView(grip, gripParams);
        LinearLayout header = row(context);
        TextView heading = text(context, title, 22, INK, true); ViewCompat.setAccessibilityHeading(heading, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        FrameLayout close = new FrameLayout(context);
        close.addView(new IconView(context, "close", MUTED), new FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.CENTER));
        close.setContentDescription("닫기"); close.setFocusable(true); close.setOnClickListener(view -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        add(page, header, 10);
        if (subtitle != null && !subtitle.isEmpty()) add(page, text(context, subtitle, 14, MUTED, false), 4);
        add(page, body, 18);
        ScrollView scroll = new ScrollView(context); scroll.setVerticalScrollBarEnabled(false); scroll.setFillViewport(false);
        scroll.addView(page); dialog.setContentView(scroll);
        dialog.setOnShowListener(ignored -> {
            FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                sheet.setBackgroundColor(Color.TRANSPARENT);
                int maximum = Math.round(context.getResources().getDisplayMetrics().heightPixels * .88f);
                sheet.post(() -> {
                    int height = page.getMeasuredHeight();
                    sheet.getLayoutParams().height = height > 0 ? Math.min(height, maximum) : -2;
                    sheet.requestLayout();
                    dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
                });
            }
            dialog.getBehavior().setSkipCollapsed(true);
            dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        });
        dialog.show(); return dialog;
    }
}
