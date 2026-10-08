package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.AppCompatTextView;
import com.daniel.health.morrow.R;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Google light outline button, with an unmodified full-color G and a 48dp touch target. */
public final class GoogleSignInButton extends AppCompatTextView {
    public GoogleSignInButton(Context context) { this(context, () -> { }); }

    public GoogleSignInButton(Context context, Runnable action) {
        super(context);
        setText(R.string.google_sign_in); setTextSize(14); setTextColor(0xFF1F1F1F);
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setGravity(Gravity.CENTER); setIncludeFontPadding(false);
        setMinimumHeight(dp(context, 48)); setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        setCompoundDrawablePadding(dp(context, 10));
        Drawable icon = AppCompatResources.getDrawable(context, R.drawable.ic_google_g);
        if (icon != null) { icon.setBounds(0, 0, dp(context, 20), dp(context, 20)); setCompoundDrawablesRelative(icon, null, null, null); }
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x141F1F1F),
                round(context, 0xFFFFFFFF, 24, 0xFF747775), round(context, 0xFFFFFFFF, 24, 0)));
        setClickable(true); setFocusable(true); setElevation(0); setStateListAnimator(null);
        setOnClickListener(ignored -> action.run());
    }
    @Override public void setEnabled(boolean enabled) { super.setEnabled(enabled); setAlpha(enabled ? 1f : .42f); }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
    }
}
