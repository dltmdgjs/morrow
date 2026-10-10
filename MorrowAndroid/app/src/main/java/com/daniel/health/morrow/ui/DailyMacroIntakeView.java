package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.text.LineBreaker;
import android.os.Build;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.DailyMacroIntake.Summary;
import com.daniel.health.morrow.data.FoodNutritionPreview;
import java.math.BigDecimal;
import java.util.Locale;

/** Three compact, side-by-side daily macronutrients compared with the user's saved plan. */
public final class DailyMacroIntakeView extends LinearLayout {
    public static final String TAG = "daily-macro-intake";
    private static final int TEAL = 0xFF538F88, WARM = 0xFFC88F5B;
    private final Row[] rows = new Row[3];

    public DailyMacroIntakeView(Context context) { this(context, null); }
    public DailyMacroIntakeView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public DailyMacroIntakeView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setTag(TAG);
        setOrientation(HORIZONTAL);
        setBaselineAligned(false);
        rows[0] = new Row("carbohydrate", "탄수화물", DesignUi.BLUE, 0);
        rows[1] = new Row("protein", "단백질", TEAL, 8);
        rows[2] = new Row("fat", "지방", WARM, 8);
        update(null);
    }

    /** Stable tags for callers and isolated UI fixtures. The view never reads a session or API. */
    public static String tag(String nutrient, String element) { return "daily-macro-" + nutrient + "-" + element; }

    public void update(Summary summary) {
        BigDecimal[] amounts = summary == null ? new BigDecimal[3]
                : new BigDecimal[]{summary.carbohydrate, summary.protein, summary.fat};
        BigDecimal[] targets = summary == null || summary.targets == null || !summary.targets.available
                ? new BigDecimal[3]
                : new BigDecimal[]{summary.targets.carbohydrate, summary.targets.protein, summary.targets.fat};
        for (int i = 0; i < rows.length; i++) rows[i].update(amounts[i], targets[i]);
    }

    private static String number(BigDecimal value) {
        return value == null ? "—" : value.stripTrailingZeros().toPlainString();
    }

    private final class Row {
        final String label;
        final TextView amount, target;
        final NutrientBarView bar;

        Row(String key, String label, int color, int margin) {
            this.label = label;
            Context context = getContext();
            LinearLayout row = DesignUi.column(context);
            row.setTag(tag(key, "row"));
            LinearLayout heading = DesignUi.column(context);
            heading.setTag(tag(key, "heading"));
            TextView name = DesignUi.text(context, label, 11, DesignUi.MUTED, false);
            name.setTag(tag(key, "label"));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                name.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED);
            }
            amount = DesignUi.text(context, "", 14, DesignUi.INK, true);
            amount.setTag(tag(key, "amount"));
            target = DesignUi.text(context, "", 10, DesignUi.MUTED, false);
            target.setTag(tag(key, "target"));
            ValueLine values = new ValueLine(context, amount, target);
            values.setTag(tag(key, "values"));
            DesignUi.add(heading, name, 0);
            DesignUi.add(heading, values, 5);
            // Equal-height cells keep all three bars on the same baseline when one value wraps.
            row.addView(heading, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
            bar = new NutrientBarView(context);
            bar.setTag(tag(key, "bar"));
            bar.setColor(color);
            LayoutParams barLayout = new LayoutParams(LayoutParams.MATCH_PARENT, DesignUi.dp(context, 6));
            barLayout.topMargin = DesignUi.dp(context, 8);
            row.addView(bar, barLayout);
            LayoutParams cellLayout = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1);
            cellLayout.leftMargin = DesignUi.dp(context, margin);
            DailyMacroIntakeView.this.addView(row, cellLayout);
        }

        void update(BigDecimal value, BigDecimal goal) {
            boolean hasGoal = goal != null && goal.signum() > 0;
            // With a goal, its trailing g is shared by both numbers (e.g. 125 / 250 g).
            // Without one, keep the unit on the actual value rather than leaving it unitless.
            amount.setText(hasGoal ? number(value) : String.format(Locale.KOREA, "%s g", number(value)));
            amount.setContentDescription(label + ", 오늘 섭취 " + (value == null ? "미확인" : number(value) + " g"));
            target.setText(hasGoal ? String.format(Locale.KOREA, "/ %s g", number(goal)) : "목표 미설정");
            target.setContentDescription(label + ", " + (hasGoal ? "하루 목표 " + number(goal) + " g" : "목표 미설정"));
            bar.setPercentage(hasGoal ? FoodNutritionPreview.percentage(value, goal) : null);
        }
    }

    /** Reflow within a cell only; the three nutrient cells always stay side by side. */
    private static final class ValueLine extends LinearLayout {
        private final TextView amount, target;
        private int previousOrientation = -1;

        ValueLine(Context context, TextView amount, TextView target) {
            super(context);
            this.amount = amount;
            this.target = target;
            addView(amount);
            addView(target);
        }

        @Override protected void onMeasure(int width, int height) {
            int available = MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight();
            int needed = (int) Math.ceil(Layout.getDesiredWidth(amount.getText(), amount.getPaint())
                    + Layout.getDesiredWidth(target.getText(), target.getPaint())) + DesignUi.dp(getContext(), 3);
            int orientation = MeasureSpec.getMode(width) != MeasureSpec.UNSPECIFIED && needed > available
                    ? VERTICAL : HORIZONTAL;
            if (orientation != previousOrientation) {
                previousOrientation = orientation;
                setOrientation(orientation);
                setGravity(Gravity.START);
                int childWidth = orientation == HORIZONTAL ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT;
                amount.setLayoutParams(new LayoutParams(childWidth, LayoutParams.WRAP_CONTENT));
                LayoutParams targetLayout = new LayoutParams(childWidth, LayoutParams.WRAP_CONTENT);
                targetLayout.leftMargin = orientation == HORIZONTAL ? DesignUi.dp(getContext(), 3) : 0;
                targetLayout.topMargin = orientation == VERTICAL ? DesignUi.dp(getContext(), 3) : 0;
                target.setLayoutParams(targetLayout);
            }
            super.onMeasure(width, height);
        }
    }
}
