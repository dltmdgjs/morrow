package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.text.method.PasswordTransformationMethod;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Shared visual primitives for the real app; independent of the sample-data preview. */
public final class DesignUi {
    public static final int INK = Color.rgb(25, 42, 64), MUTED = Color.rgb(107, 119, 139);
    public static final int BLUE = Color.rgb(52, 88, 229), SOFT = Color.rgb(233, 238, 255);
    public static final int PEACH = Color.rgb(246, 218, 198), BG = Color.rgb(246, 247, 251);
    public static final int LINE = Color.rgb(219, 226, 238), WHITE = Color.WHITE;
    private DesignUi() { }

    public static final class Screen {
        public final FrameLayout root;
        public final ScrollView scroll;
        public final LinearLayout content;
        Screen(FrameLayout root, ScrollView scroll, LinearLayout content) {
            this.root = root; this.scroll = scroll; this.content = content;
        }
    }

    public static final class Field {
        public final TextInputLayout layout;
        public final TextInputEditText input;
        Field(TextInputLayout layout, TextInputEditText input) {
            this.layout = layout; this.input = input;
        }
        public String value() { return input.getText() == null ? "" : input.getText().toString().trim(); }
        public void error(String message) { layout.setError(message); }
    }

    public static Screen screen(AppCompatActivity activity) {
        WindowCompat.setDecorFitsSystemWindows(activity.getWindow(), false);
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column(activity);
        content.setPadding(dp(activity, 24), dp(activity, 16), dp(activity, 24), dp(activity, 28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        activity.setContentView(root);
        WindowCompat.getInsetsController(activity.getWindow(), root).setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(activity.getWindow(), root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
        return new Screen(root, scroll, content);
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context context, String value, float size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value); view.setTextSize(size); view.setTextColor(color);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(context, size >= 24 ? 4 : 3), 1f);
        return view;
    }

    public static LinearLayout column(Context context) {
        LinearLayout view = new LinearLayout(context); view.setOrientation(LinearLayout.VERTICAL); return view;
    }

    public static LinearLayout row(Context context) {
        LinearLayout view = new LinearLayout(context); view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL); return view;
    }

    public static void add(LinearLayout parent, View child, int marginTopDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(parent.getContext(), marginTopDp); parent.addView(child, params);
    }

    public static GradientDrawable round(Context context, int color, int radiusDp, int strokeColor) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color);
        shape.setCornerRadius(dp(context, radiusDp));
        if (strokeColor != 0) shape.setStroke(dp(context, 1), strokeColor);
        return shape;
    }

    public static ActionButton button(Context context, String label, boolean primary, Runnable action) {
        ActionButton view = new ActionButton(context, primary);
        view.setText(label);
        view.setOnClickListener(unused -> action.run());
        return view;
    }

    /** Custom pill: a 40dp secondary surface retains a full 48dp interactive area. */
    public static final class ActionButton extends AppCompatTextView {
        private final boolean primary;
        ActionButton(Context context, boolean primary) {
            super(context); this.primary = primary;
            setTextSize(14); setGravity(Gravity.CENTER); setIncludeFontPadding(false);
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            setMinimumHeight(dp(context, primary ? 52 : 48));
            setPadding(dp(context, 16), dp(context, primary ? 12 : 10), dp(context, 16), dp(context, primary ? 12 : 10));
            setClickable(true); setFocusable(true); setElevation(0); setStateListAnimator(null);
            setTone(primary ? BLUE : WHITE, primary ? WHITE : INK, primary ? 0 : LINE);
        }
        public void setTone(int background, int foreground, int border) {
            setTextColor(foreground);
            int inset = dp(getContext(), primary ? 0 : 4);
            InsetDrawable surface = new InsetDrawable(round(getContext(), background, primary ? 15 : 12, border), 0, inset, 0, inset);
            InsetDrawable mask = new InsetDrawable(round(getContext(), WHITE, primary ? 15 : 12, 0), 0, inset, 0, inset);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x223458E5), surface, mask));
        }
        @Override public void setEnabled(boolean enabled) { super.setEnabled(enabled); setAlpha(enabled ? 1f : .42f); }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
        }
    }

    public static SegmentControl segmented(Context context, String[] labels, int selected, IntConsumer changed) {
        return new SegmentControl(context, labels, selected, changed);
    }

    public static final class SegmentControl extends LinearLayout {
        private final String[] labels;
        private final ActionButton[] options;
        private int selectedIndex = -1;
        SegmentControl(Context context, String[] labels, int selected, IntConsumer changed) {
            super(context); this.labels = labels.clone(); options = new ActionButton[labels.length];
            setOrientation(HORIZONTAL); setPadding(dp(context, 4), 0, dp(context, 4), 0);
            setBackground(round(context, 0xFFEDF0F6, 15, 0));
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                ActionButton option = button(context, labels[i], false, () -> { setSelectedIndex(index); changed.accept(index); });
                option.setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 10));
                options[i] = option; addView(option, new LayoutParams(0, -2, 1));
            }
            setSelectedIndex(selected);
        }
        public void setSelectedIndex(int index) {
            selectedIndex = index;
            for (int i = 0; i < options.length; i++) {
                boolean selected = i == index;
                options[i].setSelected(selected);
                options[i].setTone(selected ? WHITE : Color.TRANSPARENT, selected ? BLUE : MUTED, 0);
                options[i].setContentDescription(labels[i] + (selected ? ", 선택됨" : ""));
            }
        }
        public int getSelectedIndex() { return selectedIndex; }
        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled); if (options != null) for (ActionButton option : options) if (option != null) option.setEnabled(enabled);
        }
    }

    public static ToggleRow toggle(Context context, String label, boolean checked, Consumer<Boolean> changed) {
        return new ToggleRow(context, label, checked, changed);
    }

    public static final class ToggleRow extends LinearLayout {
        private final String label;
        private final FrameLayout mark;
        private final IconView check;
        private boolean checked;
        ToggleRow(Context context, String label, boolean checked, Consumer<Boolean> changed) {
            super(context); this.label = label; setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(context, 52)); setPadding(dp(context, 2), dp(context, 8), dp(context, 2), dp(context, 8));
            mark = new FrameLayout(context); check = new IconView(context, "check", WHITE);
            mark.addView(check, new FrameLayout.LayoutParams(dp(context, 15), dp(context, 15), Gravity.CENTER));
            addView(mark, new LayoutParams(dp(context, 22), dp(context, 22)));
            TextView copy = text(context, label, 14, INK, false); copy.setPadding(dp(context, 12), 0, 0, 0);
            addView(copy, new LayoutParams(0, -2, 1)); setClickable(true); setFocusable(true);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x143458E5), null, round(context, WHITE, 12, 0)));
            setOnClickListener(view -> { setChecked(!this.checked); changed.accept(this.checked); }); setChecked(checked);
        }
        public boolean isChecked() { return checked; }
        public void setChecked(boolean checked) {
            this.checked = checked; setSelected(checked);
            mark.setBackground(round(getContext(), checked ? BLUE : WHITE, 7, checked ? 0 : LINE));
            check.setVisibility(checked ? VISIBLE : INVISIBLE);
            setContentDescription(label + (checked ? ", 선택됨" : ", 선택 안 됨"));
        }
        @Override public void setEnabled(boolean enabled) { super.setEnabled(enabled); setAlpha(enabled ? 1 : .42f); }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info); info.setCheckable(true); info.setChecked(checked); info.setClassName("android.widget.CheckBox");
        }
    }

    public static Field field(Context context, String label, String placeholder, int inputType) {
        TextInputLayout layout = new TextInputLayout(context);
        layout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
        layout.setBoxCornerRadii(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        layout.setBoxBackgroundColor(WHITE); layout.setBoxStrokeColor(BLUE);
        layout.setBoxStrokeWidth(dp(context, 1)); layout.setBoxStrokeWidthFocused(dp(context, 1));
        layout.setBoxStrokeColorStateList(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{android.R.attr.state_focused}, new int[]{}}, new int[]{LINE, BLUE, LINE}));
        layout.setDefaultHintTextColor(ColorStateList.valueOf(MUTED));
        layout.setHint(label); layout.setPlaceholderText(placeholder);
        TextInputEditText input = new TextInputEditText(layout.getContext());
        input.setTextColor(INK); input.setTextSize(15); input.setSingleLine(true);
        input.setInputType(inputType); input.setMinimumHeight(dp(context, 54));
        input.setPadding(dp(context, 14), dp(context, 15), dp(context, 14), dp(context, 15));
        // Form ViewModels retain input during rotation; no password or health data in view-state parcels.
        input.setSaveEnabled(false); layout.setSaveEnabled(false);
        layout.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return new Field(layout, input);
    }

    /** Our own eye glyph, with accessible show/hide labels and no persistent visible-password state. */
    public static void passwordToggle(Field field) {
        field.layout.setEndIconMode(TextInputLayout.END_ICON_CUSTOM);
        field.layout.setEndIconDrawable(new PasswordEye(dp(field.input.getContext(), 24)));
        field.layout.setEndIconContentDescription("비밀번호 표시");
        field.layout.setEndIconOnClickListener(view -> {
            boolean wasHidden = field.input.getTransformationMethod() instanceof PasswordTransformationMethod;
            int selection = field.input.getSelectionEnd();
            field.input.setTransformationMethod(wasHidden ? null : PasswordTransformationMethod.getInstance());
            if (selection >= 0) field.input.setSelection(selection);
            field.layout.setEndIconContentDescription(wasHidden ? "비밀번호 숨기기" : "비밀번호 표시");
        });
    }

    private static final class PasswordEye extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int intrinsicSize;
        PasswordEye(int intrinsicSize) { this.intrinsicSize = intrinsicSize; }
        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(1.6f); paint.setColor(MUTED);
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND);
            path.reset(); path.moveTo(2, 12); path.cubicTo(7, 4, 17, 4, 22, 12);
            path.cubicTo(17, 20, 7, 20, 2, 12); canvas.drawPath(path, paint);
            canvas.drawCircle(12, 12, 3, paint); canvas.restoreToCount(save);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return intrinsicSize; }
        @Override public int getIntrinsicHeight() { return intrinsicSize; }
    }
}
