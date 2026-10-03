package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** A compact 24dp line icon with an accessible 48dp custom touch surface. */
@SuppressLint("ViewConstructor") // Programmatic-only: the icon, accessible label and action are required.
public final class IconButton extends FrameLayout {
    public IconButton(Context context, String icon, String label, Runnable action) {
        super(context);
        setMinimumWidth(dp(context, 48)); setMinimumHeight(dp(context, 48));
        setClickable(true); setFocusable(true); setContentDescription(label);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x223458E5),
                round(context, 0x00000000, 24, 0), round(context, WHITE, 24, 0)));
        IconView image = new IconView(context, icon, INK);
        addView(image, new FrameLayout.LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER));
        setOnClickListener(unused -> action.run());
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled); setAlpha(enabled ? 1f : .38f);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
    }
}
