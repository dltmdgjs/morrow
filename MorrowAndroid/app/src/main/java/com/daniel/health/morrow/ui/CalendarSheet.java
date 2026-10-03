package com.daniel.health.morrow.ui;

import android.content.Context;
import android.view.Gravity;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Past-only calendar with our own month grid, typography, navigation and selection. */
public final class CalendarSheet {
    private final Context context;
    private final LocalDate today = LocalDate.now();
    private LocalDate selected;
    private YearMonth month;
    private final LinearLayout body;
    private final Consumer<LocalDate> changed;
    private BottomSheetDialog dialog;

    private CalendarSheet(Context context, LocalDate selected, Consumer<LocalDate> changed) {
        this.context = context; this.selected = selected == null || selected.isAfter(today) ? today : selected;
        this.month = YearMonth.from(this.selected); this.changed = changed; body = column(context);
    }
    public static BottomSheetDialog show(Context context, LocalDate selected, Consumer<LocalDate> changed) {
        CalendarSheet picker = new CalendarSheet(context, selected, changed); picker.render();
        picker.dialog = SheetSupport.open(context, "날짜 선택", "기록을 확인하거나 남길 날짜를 선택하세요.", picker.body);
        return picker.dialog;
    }
    private void render() {
        body.removeAllViews();
        LinearLayout navigation = row(context);
        ActionButton previous = button(context, "‹", false, () -> { month = month.minusMonths(1); render(); });
        previous.setTextSize(25); previous.setContentDescription("이전 달");
        navigation.addView(previous, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        TextView title = text(context, month.format(DateTimeFormatter.ofPattern("yyyy년 M월", Locale.KOREAN)), 18, INK, true);
        title.setGravity(Gravity.CENTER); navigation.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        ActionButton next = button(context, "›", false, () -> { month = month.plusMonths(1); render(); });
        next.setTextSize(25); next.setContentDescription("다음 달"); next.setEnabled(month.isBefore(YearMonth.from(today)));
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
                    row.addView(new android.view.View(context), new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48), 1)); continue;
                }
                LocalDate date = month.atDay(number);
                ActionButton cell = button(context, String.valueOf(number), false, () -> { selected = date; render(); });
                cell.setPadding(0, dp(context, 8), 0, dp(context, 8));
                boolean active = date.equals(selected);
                cell.setTone(active ? BLUE : android.graphics.Color.TRANSPARENT, active ? WHITE : INK, date.equals(today) && !active ? LINE : 0);
                cell.setEnabled(!date.isAfter(today)); cell.setSelected(active);
                cell.setContentDescription(date.format(DateTimeFormatter.ofPattern("yyyy년 M월 d일 EEEE", Locale.KOREAN)) + (active ? ", 선택됨" : ""));
                row.addView(cell, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48), 1));
            }
            calendar.addView(row);
        }
        HorizontalScrollView grid = new HorizontalScrollView(context); grid.setHorizontalScrollBarEnabled(false); grid.setFillViewport(true); grid.addView(calendar);
        add(body, grid, 10);
        ActionButton confirm = button(context, selected.format(DateTimeFormatter.ofPattern("M월 d일 선택", Locale.KOREAN)), true, () -> { dialog.dismiss(); changed.accept(selected); });
        confirm.setContentDescription("선택한 날짜 적용"); add(body, confirm, 18);
    }
}
