package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.MealRecordGroups;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Shared, read-only presentation of a day's food records. Editing is delegated to the host. */
public final class MealRecordsView extends LinearLayout {
    public interface Listener {
        void onAdd(String mealType);
        void onEdit(JsonObject record);
    }

    public MealRecordsView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setTag("meal-record-groups");
        setSaveEnabled(false);
    }

    /** The record tab includes compact empty meals; home shows only meals with saved records. */
    public void update(JsonArray foods, boolean showEmpty, Listener listener) {
        removeAllViews();
        int position = 0;
        for (MealRecordGroups.Group group : MealRecordGroups.group(foods)) {
            if (!showEmpty && group.records.isEmpty()) continue;
            LinearLayout card = column(getContext());
            card.setTag("meal-group-" + group.mealType);
            card.setBackground(round(getContext(), WHITE, 22, 0));
            card.setPadding(dp(getContext(), 16), dp(getContext(), 4), dp(getContext(), 12),
                    dp(getContext(), group.records.isEmpty() ? 4 : 8));
            card.addView(header(group, listener), new LayoutParams(-1, -2));
            int rowIndex = 0;
            for (JsonObject record : group.records) {
                if (rowIndex > 0) {
                    View divider = new View(getContext()); divider.setBackgroundColor(LINE);
                    LayoutParams line = new LayoutParams(-1, dp(getContext(), 1));
                    line.rightMargin = dp(getContext(), 4); card.addView(divider, line);
                }
                card.addView(recordRow(record, group.mealType, rowIndex++, listener), new LayoutParams(-1, -2));
            }
            LayoutParams cardParams = new LayoutParams(-1, -2);
            if (position++ > 0) cardParams.topMargin = dp(getContext(), 12);
            addView(card, cardParams);
        }
    }

    private View header(MealRecordGroups.Group group, Listener listener) {
        LinearLayout header = row(getContext()); header.setMinimumHeight(dp(getContext(), 48));
        TextView label = text(getContext(), group.label, 15, INK, true);
        ViewCompat.setAccessibilityHeading(label, true);
        LayoutParams titleParams = new LayoutParams(0, -2, 1);
        titleParams.rightMargin = dp(getContext(), 8); header.addView(label, titleParams);
        String total = group.records.isEmpty() ? "미기록"
                : (group.totalCalories == null ? "—" : Long.toString(group.totalCalories)) + " kcal";
        TextView calories = text(getContext(), total, 13,
                group.records.isEmpty() ? MUTED : INK, !group.records.isEmpty());
        calories.setTag("meal-total-" + group.mealType);
        calories.setContentDescription(group.label + " " + total);
        calories.setGravity(Gravity.END); header.addView(calories, new LayoutParams(-2, -2));
        if (group.canAdd()) {
            IconButton add = new IconButton(getContext(), "plus", group.label + " 식사 기록 추가",
                    () -> { if (listener != null) listener.onAdd(group.mealType); });
            add.setTag("meal-add-" + group.mealType);
            if (listener == null) add.setEnabled(false);
            LayoutParams actionParams = new LayoutParams(dp(getContext(), 48), dp(getContext(), 48));
            actionParams.leftMargin = dp(getContext(), 4); header.addView(add, actionParams);
        } else {
            // A malformed legacy meal stays visible and editable, but must not create more unclassified records.
            calories.setPadding(0, 0, dp(getContext(), 4), 0);
        }
        return header;
    }

    private View recordRow(JsonObject source, String mealType, int index, Listener listener) {
        final JsonObject record = source.deepCopy();
        String id = identifier(record, mealType + "-" + index);
        String name = string(record, "foodName", "이름 없는 음식");
        String amount = quantity(record);
        Long calorieValue = MealRecordGroups.calories(record);
        String calories = (calorieValue == null ? "—" : Long.toString(calorieValue)) + " kcal";
        RecordRow row = new RecordRow(getContext());
        row.setTag("meal-record-" + id);
        row.setOrientation(HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(getContext(), 56));
        row.setPadding(0, dp(getContext(), 10), dp(getContext(), 4), dp(getContext(), 10));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x143458E5), null,
                round(getContext(), WHITE, 12, 0)));
        LinearLayout copy = column(getContext());
        TextView title = text(getContext(), name, 14, INK, true);
        title.setTag("meal-record-name-" + id); copy.addView(title, new LayoutParams(-1, -2));
        TextView quantity = text(getContext(), amount, 11, MUTED, false);
        quantity.setTag("meal-record-amount-" + id); add(copy, quantity, 5);
        LayoutParams copyParams = new LayoutParams(0, -2, 1);
        copyParams.rightMargin = dp(getContext(), 12); row.addView(copy, copyParams);
        TextView energy = text(getContext(), calories, 13, INK, false);
        energy.setTag("meal-record-calories-" + id); energy.setGravity(Gravity.END);
        row.addView(energy, new LayoutParams(-2, -2));
        IconView arrow = new IconView(getContext(), "arrow", MUTED);
        LayoutParams arrowParams = new LayoutParams(dp(getContext(), 14), dp(getContext(), 14));
        arrowParams.leftMargin = dp(getContext(), 8); row.addView(arrow, arrowParams);
        row.setContentDescription(name + ", " + amount + " · " + calories + ", 수정 또는 삭제");
        row.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        copy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        energy.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (listener != null) row.setOnClickListener(unused -> listener.onEdit(record.deepCopy()));
        row.setClickable(listener != null); row.setFocusable(listener != null);
        return row;
    }

    private static String quantity(JsonObject record) {
        BigDecimal amount = nonNegativeNumber(record, "amount");
        if (amount == null) return "섭취량 미확인";
        String unit = string(record, "amountUnit", "g");
        return amount.stripTrailingZeros().toPlainString() + " " + unit;
    }

    private static BigDecimal nonNegativeNumber(JsonObject record, String key) {
        try {
            JsonElement element = record.get(key);
            if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
            String text = element.getAsString(); if (text.length() > 64) return null;
            BigDecimal value = new BigDecimal(text);
            // Display data must not expand untrusted exponents into unbounded strings or widths.
            if (value.signum() < 0 || value.precision() > 24 || Math.abs((long) value.scale()) > 12
                    || (long) value.precision() - value.scale() > 24) return null;
            return value;
        } catch (RuntimeException invalid) { return null; }
    }

    private static String string(JsonObject record, String key, String fallback) {
        try {
            JsonElement value = record.get(key);
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) return fallback;
            String text = value.getAsString().trim(); return text.isEmpty() ? fallback : text;
        } catch (RuntimeException invalid) { return fallback; }
    }

    private static String identifier(JsonObject record, String fallback) {
        BigDecimal id = nonNegativeNumber(record, "id");
        if (id == null || id.signum() == 0) return fallback;
        try { return id.toBigIntegerExact().toString(); }
        catch (ArithmeticException invalid) { return fallback; }
    }

    private static final class RecordRow extends LinearLayout {
        RecordRow(Context context) { super(context); }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
        }
    }
}
