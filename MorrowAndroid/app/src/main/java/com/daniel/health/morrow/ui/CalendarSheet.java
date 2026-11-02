package com.daniel.health.morrow.ui;

import android.content.Context;
import android.view.View;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.daniel.health.morrow.data.CalendarRecordState;
import com.daniel.health.morrow.data.CalendarRecordSummary;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Past-only calendar with our own month grid, typography, navigation and selection. */
public final class CalendarSheet {
    private final Context context;
    private final LocalDate today;
    private LocalDate selected;
    private YearMonth month;
    private final LinearLayout body;
    private final Consumer<LocalDate> changed;
    private final CalendarRecordState records;
    private BottomSheetDialog dialog;

    private CalendarSheet(Context context, LocalDate selected, LocalDate today, CalendarRecordState records, Consumer<LocalDate> changed) {
        this.context = context; this.today = today; this.selected = selected == null || selected.isAfter(today) ? today : selected;
        this.month = YearMonth.from(this.selected); this.changed = changed; this.records = records; body = column(context);
    }
    public static BottomSheetDialog show(Context context, LocalDate selected, Consumer<LocalDate> changed) {
        return show(context, selected, null, changed);
    }
    public static BottomSheetDialog show(Context context, LocalDate selected, CalendarRecordState records, Consumer<LocalDate> changed) {
        return show(context, selected, LocalDate.now(), records, changed);
    }
    /** The account home supplies the same Seoul day used by its records and future-date guard. */
    public static BottomSheetDialog show(Context context, LocalDate selected, LocalDate today, CalendarRecordState records, Consumer<LocalDate> changed) {
        CalendarSheet picker = new CalendarSheet(context, selected, java.util.Objects.requireNonNull(today), records, changed); picker.render();
        picker.dialog = SheetSupport.open(context, "날짜 선택", "기록을 확인하거나 남길 날짜를 선택하세요.", picker.body);
        if (records != null) {
            picker.dialog.setOnDismissListener(ignored -> records.close());
            records.setListener(picker::render);
            records.open(picker.month);
        }
        return picker.dialog;
    }
    private void moveMonth(int offset) {
        month = month.plusMonths(offset); render();
        if (records != null) records.showMonth(month);
    }
    private void render() {
        body.removeAllViews();
        LinearLayout navigation = row(context);
        View previous = navigation("arrow-left", "이전 달", "record-calendar-month-previous", () -> moveMonth(-1));
        navigation.addView(previous, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        TextView title = text(context, month.format(DateTimeFormatter.ofPattern("yyyy년 M월", Locale.KOREAN)), 18, INK, true);
        title.setTag("record-calendar-month-title");
        title.setGravity(Gravity.CENTER); navigation.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        View next = navigation("arrow", "다음 달", "record-calendar-month-next", () -> moveMonth(1));
        next.setEnabled(month.isBefore(YearMonth.from(today))); next.setAlpha(next.isEnabled() ? 1 : .3f);
        navigation.addView(next, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))); body.addView(navigation);
        LinearLayout calendar = column(context); calendar.setMinimumWidth(dp(context, 336));
        LinearLayout weekdays = row(context);
        for (String name : new String[]{"월", "화", "수", "목", "금", "토", "일"}) {
            TextView day = text(context, name, 12, MUTED, false); day.setGravity(Gravity.CENTER);
            weekdays.addView(day, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 32), 1));
        }
        calendar.addView(weekdays);
        int offset = month.atDay(1).getDayOfWeek().getValue() - 1;
        int rows = (offset + month.lengthOfMonth() + 6) / 7;
        for (int week = 0; week < rows; week++) {
            LinearLayout row = row(context);
            for (int day = 0; day < 7; day++) {
                int number = week * 7 + day - offset + 1;
                if (number < 1 || number > month.lengthOfMonth()) {
                    row.addView(new View(context), new LinearLayout.LayoutParams(dp(context, 48), dp(context, 56), 1)); continue;
                }
                LocalDate date = month.atDay(number);
                CalendarRecordSummary.Day marks = records != null && records.status == CalendarRecordState.Status.READY
                        && records.summary != null ? records.summary.day(date) : null;
                RecordCalendarDayView cell = new RecordCalendarDayView(context);
                cell.update(date, String.valueOf(number), date.equals(selected), date.equals(today), !date.isAfter(today),
                        marks, records == null ? "날짜 선택" : records.status == CalendarRecordState.Status.ERROR
                                ? "기록 표시 미확인" : "기록 확인 중", () -> { selected = date; render(); });
                row.addView(cell, new LinearLayout.LayoutParams(dp(context, 48), -2, 1));
            }
            calendar.addView(row);
        }
        HorizontalScrollView grid = new HorizontalScrollView(context); grid.setHorizontalScrollBarEnabled(false); grid.setFillViewport(true); grid.addView(calendar);
        add(body, grid, 10);
        if (records != null) {
            add(body, RecordDotsView.legend(context), 12);
            LinearLayout stateRow = row(context);
            String message = records.status == CalendarRecordState.Status.ERROR
                    ? "기록 표시를 불러오지 못했어요." : "기록 표시를 확인하고 있어요.";
            TextView status = text(context, message, 12, MUTED, false); status.setTag("record-calendar-status");
            stateRow.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
            if (records.status == CalendarRecordState.Status.ERROR) {
                View retry = navigation("refresh", "기록 표시 다시 확인", "record-calendar-retry", records::retry);
                stateRow.addView(retry, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
            }
            stateRow.setVisibility(records.status == CalendarRecordState.Status.READY ? View.GONE : View.VISIBLE);
            add(body, stateRow, 8);
        }
        ActionButton confirm = button(context, selected.format(DateTimeFormatter.ofPattern("M월 d일 선택", Locale.KOREAN)), true, () -> { dialog.dismiss(); changed.accept(selected); });
        confirm.setContentDescription("선택한 날짜 적용"); confirm.setTag("record-calendar-confirm"); add(body, confirm, 18);
    }
    private View navigation(String icon, String description, String tag, Runnable action) {
        FrameLayout control = new FrameLayout(context); control.setTag(tag);
        control.setBackground(round(context, WHITE, 12, LINE));
        control.addView(new IconView(context, icon, INK), new FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.CENTER));
        control.setContentDescription(description); control.setFocusable(true);
        control.setOnClickListener(view -> { if (control.isEnabled()) action.run(); }); return control;
    }
}
