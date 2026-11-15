package com.daniel.health.morrow.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.FoodNutritionPreview;
import com.daniel.health.morrow.data.FoodNutritionPreview.Preview;
import com.daniel.health.morrow.data.FoodNutritionPreview.Source;
import java.math.BigDecimal;
import java.util.Locale;

/** Live preview of this meal only, compared with the user's daily app plan. */
public final class FoodNutritionCard extends LinearLayout {
    public static final String TAG = "food-nutrition-card";
    public static final String TITLE_TAG = "food-nutrition-title";
    public static final String COMPARISON_TAG = "food-nutrition-comparison";
    public static final String SOURCE_TAG = "food-nutrition-source";
    public static final String PLAN_TAG = "food-nutrition-plan";
    private static final int TEAL = 0xFF247E79, WARM = 0xFFB97845;
    private final Row[] rows = new Row[4];
    private final TextView source;

    public FoodNutritionCard(Context context) { this(context, null); }
    public FoodNutritionCard(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public FoodNutritionCard(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setTag(TAG); setOrientation(VERTICAL);
        int padding = DesignUi.dp(context, 16);
        setPadding(padding, padding, padding, padding);
        setBackground(DesignUi.round(context, DesignUi.WHITE, 20, DesignUi.LINE));
        LinearLayout heading = DesignUi.row(context);
        TextView title = text("이번 식사의 영양", 18, DesignUi.INK, true, TITLE_TAG);
        ViewCompat.setAccessibilityHeading(title, true);
        heading.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        TextView basis = text("계산 기준", 11, DesignUi.BLUE, false, PLAN_TAG);
        basis.setMinHeight(DesignUi.dp(context, 48)); basis.setGravity(Gravity.CENTER_VERTICAL);
        basis.setPadding(DesignUi.dp(context, 8), 0, 0, 0); basis.setFocusable(true);
        basis.setOnClickListener(ignored -> ConfirmSheet.info(getContext(), "계산 기준",
                "탄단지 목표는 하루 앱 목표 칼로리의 50·20·30% 기준", "닫기"));
        heading.addView(basis); DesignUi.add(this, heading, 0);
        DesignUi.add(this, text("하루 목표 대비 · 이번 식사만", 13, DesignUi.MUTED, false, COMPARISON_TAG), 6);
        rows[0] = new Row("calories", "칼로리", "kcal", DesignUi.BLUE);
        rows[1] = new Row("carbohydrate", "탄수화물", "g", DesignUi.BLUE);
        rows[2] = new Row("protein", "단백질", "g", TEAL);
        rows[3] = new Row("fat", "지방", "g", WARM);
        source = text("", 12, DesignUi.MUTED, false, SOURCE_TAG);
        DesignUi.add(this, source, 10);
        update(null);
    }

    /** Stable tags for callers and isolated UI fixtures; no data or session belongs to this view. */
    public static String tag(String nutrient, String element) { return "food-nutrition-" + nutrient + "-" + element; }

    public void update(Preview preview) {
        BigDecimal[] amounts = preview == null ? new BigDecimal[4]
                : new BigDecimal[]{preview.calories, preview.carbohydrate, preview.protein, preview.fat};
        BigDecimal[] goals = preview == null || !preview.hasGoals ? new BigDecimal[4]
                : new BigDecimal[]{preview.calorieGoal, preview.carbohydrateGoal, preview.proteinGoal, preview.fatGoal};
        for (int i = 0; i < rows.length; i++) rows[i].update(amounts[i], goals[i]);
        Source origin = preview == null ? Source.NONE : preview.source;
        String explanation = origin == Source.SAVED_RECORD ? "기존 기록의 영양 기준"
                : origin == Source.MANUAL ? "직접 입력한 영양정보" : "";
        source.setText(explanation);
        source.setVisibility(explanation.isEmpty() ? GONE : VISIBLE);
    }

    private TextView text(String value, int size, int color, boolean bold, String tag) {
        TextView text = DesignUi.text(getContext(), value, size, color, bold);
        text.setTag(tag);
        return text;
    }

    private static String number(BigDecimal value) {
        return value == null ? "—" : value.stripTrailingZeros().toPlainString();
    }

    private final class Row {
        final String label, unit;
        final TextView amount, comparison;
        final NutrientBarView bar;

        Row(String key, String label, String unit, int color) {
            this.label = label; this.unit = unit;
            LinearLayout row = DesignUi.column(getContext());
            row.setTag(tag(key, "row"));
            LinearLayout heading = DesignUi.row(getContext());
            TextView name = text(label, 14, DesignUi.INK, true, tag(key, "label"));
            amount = text("", 18, color, true, tag(key, "amount"));
            if (getResources().getConfiguration().fontScale >= 1.3f) {
                heading.setOrientation(VERTICAL);
                DesignUi.add(heading, name, 0);
                DesignUi.add(heading, amount, 3);
            } else {
                heading.addView(name, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
                amount.setGravity(Gravity.END);
                amount.setPadding(DesignUi.dp(getContext(), 8), 0, 0, 0);
                heading.addView(amount, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            }
            DesignUi.add(row, heading, 0);
            comparison = text("", 12, DesignUi.MUTED, false, tag(key, "comparison"));
            DesignUi.add(row, comparison, 2);
            bar = new NutrientBarView(getContext());
            bar.setTag(tag(key, "bar")); bar.setColor(color);
            LayoutParams barLayout = new LayoutParams(LayoutParams.MATCH_PARENT, DesignUi.dp(getContext(), 6));
            barLayout.topMargin = DesignUi.dp(getContext(), 4);
            row.addView(bar, barLayout);
            DesignUi.add(FoodNutritionCard.this, row, 8);
        }

        void update(BigDecimal value, BigDecimal target) {
            amount.setText(String.format(Locale.KOREA, "%s %s", number(value), unit));
            amount.setContentDescription(label + ", " + (value == null ? "미확인" : amount.getText()) + ", 이번 식사");
            boolean hasTarget = target != null && target.signum() > 0;
            BigDecimal ratio = hasTarget ? FoodNutritionPreview.percentage(value, target) : null;
            String summary = hasTarget ? String.format(Locale.KOREA, "하루 목표 %s %s · 목표 대비 %s%s",
                    number(target), unit, number(ratio), ratio == null ? "" : "%") : "목표 미설정";
            comparison.setText(summary);
            comparison.setContentDescription(summary.replace("—", "미확인") + ", 이번 식사만 비교");
            bar.setPercentage(ratio);
        }
    }
}
