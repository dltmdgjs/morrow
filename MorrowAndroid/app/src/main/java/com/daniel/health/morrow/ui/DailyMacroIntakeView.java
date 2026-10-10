package com.daniel.health.morrow.ui;

import android.content.Context;
import android.text.Layout;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.DailyMacroIntake.Summary;
import com.daniel.health.morrow.data.FoodNutritionPreview;
import java.math.BigDecimal;
import java.util.Locale;

/** Today's cumulative macronutrients, compared with the user's saved daily app plan. */
public final class DailyMacroIntakeView extends LinearLayout {
    public static final String TAG = "daily-macro-intake";
    public static final String PLAN_TAG = "daily-macro-plan";
    private static final int TEAL = 0xFF538F88, WARM = 0xFFC88F5B;
    private final Row[] rows = new Row[3];

    public DailyMacroIntakeView(Context context) { this(context, null); }
    public DailyMacroIntakeView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public DailyMacroIntakeView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setTag(TAG);
        setOrientation(VERTICAL);
        rows[0] = new Row("carbohydrate", "탄수화물", DesignUi.BLUE, 0);
        rows[1] = new Row("protein", "단백질", TEAL, 12);
        rows[2] = new Row("fat", "지방", WARM, 12);
        TextView plan = DesignUi.text(context, "하루 목표량 기준 · 탄단지 50·20·30%", 11, DesignUi.MUTED, false);
        plan.setTag(PLAN_TAG);
        DesignUi.add(this, plan, 9);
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
            LinearLayout heading = DesignUi.row(context);
            heading.setTag(tag(key, "heading"));
            TextView name = DesignUi.text(context, label, 14, DesignUi.INK, false);
            name.setTag(tag(key, "label"));
            amount = DesignUi.text(context, "", 16, DesignUi.INK, true);
            amount.setTag(tag(key, "amount"));
            target = DesignUi.text(context, "", 11, DesignUi.MUTED, false);
            target.setTag(tag(key, "target"));
            boolean largeFont = getResources().getConfiguration().fontScale >= 1.3f;
            ValueLine values = new ValueLine(context, amount, target, largeFont);
            values.setTag(tag(key, "values"));
            if (largeFont) {
                heading.setOrientation(VERTICAL);
                heading.setGravity(Gravity.START);
                DesignUi.add(heading, name, 0);
                DesignUi.add(heading, values, 4);
            } else {
                heading.addView(name, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
                LayoutParams valueLayout = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
                valueLayout.leftMargin = DesignUi.dp(context, 8);
                heading.addView(values, valueLayout);
            }
            DesignUi.add(row, heading, 0);
            bar = new NutrientBarView(context);
            bar.setTag(tag(key, "bar"));
            bar.setColor(color);
            LayoutParams barLayout = new LayoutParams(LayoutParams.MATCH_PARENT, DesignUi.dp(context, 6));
            barLayout.topMargin = DesignUi.dp(context, 6);
            row.addView(bar, barLayout);
            DesignUi.add(DailyMacroIntakeView.this, row, margin);
        }

        void update(BigDecimal value, BigDecimal goal) {
            amount.setText(String.format(Locale.KOREA, "%s g", number(value)));
            amount.setContentDescription(label + ", 오늘 섭취 " + (value == null ? "미확인" : amount.getText()));
            boolean hasGoal = goal != null && goal.signum() > 0;
            target.setText(hasGoal ? String.format(Locale.KOREA, "/ %s g", number(goal)) : "/ 목표 미설정");
            target.setContentDescription(label + ", " + (hasGoal ? "하루 목표 " + number(goal) + " g" : "목표 미설정"));
            bar.setPercentage(hasGoal ? FoodNutritionPreview.percentage(value, goal) : null);
        }
    }

    /** Keep the goal next to its amount whenever it fits, otherwise allow both to reflow. */
    private static final class ValueLine extends LinearLayout {
        private final TextView amount, target;
        private final boolean startAligned;
        private int previousOrientation = -1;

        ValueLine(Context context, TextView amount, TextView target, boolean startAligned) {
            super(context);
            this.amount = amount;
            this.target = target;
            this.startAligned = startAligned;
            addView(amount);
            addView(target);
        }

        @Override protected void onMeasure(int width, int height) {
            int available = MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight();
            int needed = (int) Math.ceil(Layout.getDesiredWidth(amount.getText(), amount.getPaint())
                    + Layout.getDesiredWidth(target.getText(), target.getPaint())) + DesignUi.dp(getContext(), 4);
            int orientation = MeasureSpec.getMode(width) != MeasureSpec.UNSPECIFIED && needed > available
                    ? VERTICAL : HORIZONTAL;
            if (orientation != previousOrientation) {
                previousOrientation = orientation;
                setOrientation(orientation);
                setGravity(startAligned ? Gravity.START : Gravity.END);
                int childWidth = orientation == HORIZONTAL ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT;
                amount.setLayoutParams(new LayoutParams(childWidth, LayoutParams.WRAP_CONTENT));
                LayoutParams targetLayout = new LayoutParams(childWidth, LayoutParams.WRAP_CONTENT);
                targetLayout.leftMargin = orientation == HORIZONTAL ? DesignUi.dp(getContext(), 4) : 0;
                targetLayout.topMargin = orientation == VERTICAL ? DesignUi.dp(getContext(), 3) : 0;
                target.setLayoutParams(targetLayout);
            }
            super.onMeasure(width, height);
        }
    }
}
