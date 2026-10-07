package com.daniel.health.morrow.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.DailyCalorieBalance.Summary;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/** Remaining daily app-plan calories, with only recorded exercise burn added back. */
public final class CalorieBalanceView extends LinearLayout {
    public static final String TAG = "home-calorie-balance";
    public static final String TAG_AMOUNT = "home-calorie-balance-value";
    public static final String TAG_EXERCISE = "home-calorie-balance-exercise";
    private static final int OVER = 0xFFB8673B;
    private final TextView amount, exercise;

    public CalorieBalanceView(Context context) { this(context, null); }
    public CalorieBalanceView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public CalorieBalanceView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setTag(TAG);
        setOrientation(VERTICAL);
        amount = DesignUi.text(context, "", 12, DesignUi.INK, true);
        amount.setTag(TAG_AMOUNT);
        amount.setGravity(Gravity.CENTER);
        DesignUi.add(this, amount, 0);
        exercise = DesignUi.text(context, "", 11, DesignUi.MUTED, false);
        exercise.setTag(TAG_EXERCISE);
        exercise.setGravity(Gravity.CENTER);
        DesignUi.add(this, exercise, 4);
        update(null);
    }

    /** No session, API call or inferred exercise belongs to this view. */
    public void update(Summary summary) {
        boolean known = summary != null && summary.available;
        boolean over = known && summary.remaining.signum() < 0;
        String value = summary == null ? "칼로리 기록 미확인" : summary.goal == null ? "목표 미설정"
                : !known ? "칼로리 기록 미확인"
                : String.format(Locale.KOREA, over ? "%s kcal 초과" : "남은 섭취 %s kcal",
                        number(summary.remaining.abs()));
        amount.setText(value);
        amount.setTextColor(over ? OVER : DesignUi.INK);
        amount.setContentDescription(value);

        String detail = "";
        if (summary != null) {
            if (summary.exerciseBurned == null) detail = "운동 소모량 미확인";
            else if (summary.exerciseBurned.signum() > 0) {
                detail = String.format(Locale.KOREA, known ? "운동 소모 %s kcal 반영" : "운동 소모 %s kcal",
                        number(summary.exerciseBurned));
            }
        }
        exercise.setText(detail);
        exercise.setContentDescription(detail.isEmpty() ? null : detail);
        exercise.setVisibility(detail.isEmpty() ? GONE : VISIBLE);
    }

    private static String number(BigDecimal value) {
        // Calorie records are integers; legacy stored goals can retain up to two decimal places.
        return new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.KOREA)).format(value);
    }
}
