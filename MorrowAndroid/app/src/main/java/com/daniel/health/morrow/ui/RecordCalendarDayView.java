package com.daniel.health.morrow.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.CalendarRecordSummary.Day;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Date number and a small non-interactive record row share one accessible touch target. */
public final class RecordCalendarDayView extends LinearLayout {
    private final TextView dateText;
    private final RecordDotsView dots;

    public RecordCalendarDayView(Context context) { this(context, null); }
    public RecordCalendarDayView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public RecordCalendarDayView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setOrientation(VERTICAL); setGravity(Gravity.CENTER);
        setMinimumWidth(dp(context, 48)); setMinimumHeight(dp(context, 56));
        setPadding(dp(context, 2), dp(context, 7), dp(context, 2), dp(context, 7));
        setClickable(true); setFocusable(true);
        dateText = text(context, "", 13, INK, false); dateText.setGravity(Gravity.CENTER);
        dateText.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(dateText, new LayoutParams(-1, -2));
        dots = new RecordDotsView(context);
        LayoutParams dotParams = new LayoutParams(dp(context, 28), dp(context, 10));
        dotParams.topMargin = dp(context, 3); addView(dots, dotParams);
    }

    public void update(LocalDate date, String label, boolean active, boolean today, boolean enabled,
                       Day records, String unknownStatus, Runnable action) {
        setTag("record-calendar-day-" + date);
        dateText.setTag("record-calendar-date-text-" + date);
        dots.setTag("record-calendar-dots-" + date);
        dateText.setText(label); dateText.setTextColor(active ? WHITE : INK);
        setSelected(active); setEnabled(enabled); setAlpha(enabled ? 1 : .35f);
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x223458E5),
                round(getContext(), active ? BLUE : Color.TRANSPARENT, 12, today && !active ? LINE : 0),
                round(getContext(), WHITE, 12, 0)));
        // Future dates are disabled and never advertise even an erroneous server record.
        dots.update(enabled ? records : null, active);
        String description = date.format(DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN));
        if (!enabled) description += ", 미래 날짜";
        else if (records == null) description += ", " + unknownStatus;
        else {
            if (records.hasFood) description += ", 식사 기록";
            if (records.hasExercise) description += ", 운동 기록";
            if (records.hasWeight) description += ", 체중 기록";
            if (!records.hasFood && !records.hasExercise && !records.hasWeight) description += ", 기록 없음";
        }
        if (active) description += ", 선택됨";
        setContentDescription(description);
        setOnClickListener(view -> { if (isEnabled()) action.run(); });
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info); info.setClassName("android.widget.Button");
    }
}
