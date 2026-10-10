package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.daniel.health.morrow.data.CalendarRecordSummary.Day;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Fixed food/exercise/weight slots; an absent record never shifts another type's dot. */
public final class RecordDotsView extends View {
    public static final int FOOD = 0xFFB7773E, EXERCISE = 0xFF407C74, WEIGHT = BLUE;
    public static final int SELECTED_FOOD = 0xFFFFD5A5, SELECTED_EXERCISE = 0xFFADEBDD, SELECTED_WEIGHT = WHITE;
    private static final int[] NORMAL_COLORS = {FOOD, EXERCISE, WEIGHT};
    private static final int[] SELECTED_COLORS = {SELECTED_FOOD, SELECTED_EXERCISE, SELECTED_WEIGHT};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Day day;
    private boolean selectedDay;

    public RecordDotsView(Context context) { this(context, null); }
    public RecordDotsView(Context context, AttributeSet attributes) { this(context, attributes, 0); }
    public RecordDotsView(Context context, AttributeSet attributes, int style) {
        super(context, attributes, style);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setMinimumWidth(dp(context, 28)); setMinimumHeight(dp(context, 10));
    }

    public void update(Day records, boolean selected) { day = records; selectedDay = selected; invalidate(); }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (day == null) return;
        int[] colors = selectedDay ? SELECTED_COLORS : NORMAL_COLORS;
        float spacing = dp(getContext(), 8), radius = dp(getContext(), 2.5f);
        for (int slot = 0; slot < 3; slot++) {
            boolean present = slot == 0 ? day.hasFood : slot == 1 ? day.hasExercise : day.hasWeight;
            if (present) {
                paint.setColor(colors[slot]);
                canvas.drawCircle(getWidth() / 2f + (slot - 1) * spacing, getHeight() / 2f, radius, paint);
            }
        }
    }

    public static LinearLayout legend(Context context) {
        LinearLayout legend = row(context); legend.setTag("record-calendar-legend");
        String[] names = {"식사", "운동", "체중"}; int[] colors = {FOOD, EXERCISE, WEIGHT};
        for (int i = 0; i < names.length; i++) {
            LinearLayout item = row(context);
            View dot = new View(context); dot.setBackground(round(context, colors[i], 3, 0));
            dot.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(dot, new LinearLayout.LayoutParams(dp(context, 5), dp(context, 5)));
            TextView label = text(context, names[i], 11, MUTED, false);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
            labelParams.leftMargin = dp(context, 5); item.addView(label, labelParams);
            LinearLayout.LayoutParams itemParams = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) itemParams.leftMargin = dp(context, 16); legend.addView(item, itemParams);
        }
        return legend;
    }
}
