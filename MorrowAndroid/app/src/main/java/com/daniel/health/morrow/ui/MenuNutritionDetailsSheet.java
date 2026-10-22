package com.daniel.health.morrow.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Detached presentation only. It never reads accounts, records, locations or providers. */
public final class MenuNutritionDetailsSheet {
    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final int PROTEIN = 0xFF247E79, FAT = 0xFFB97845;

    private MenuNutritionDetailsSheet() { }

    public static final class Model {
        public final String menuName, portion, summary, fullEvidence;
        public final List<Row> rows;
        public final List<String> highlights, notes;

        public Model(String menuName, String portion, String summary, List<Row> rows,
                     List<String> highlights, List<String> notes, String fullEvidence) {
            this.menuName = value(menuName); this.portion = value(portion); this.summary = value(summary);
            this.fullEvidence = value(fullEvidence);
            List<Row> copied = new ArrayList<>();
            if (rows != null) for (Row row : rows) if (row != null && copied.size() < 4) copied.add(row);
            this.rows = Collections.unmodifiableList(copied);
            this.highlights = lines(highlights, 2); this.notes = lines(notes, 4);
        }
    }

    /** Unknown is null, including a projected total that cannot be verified from both operands. */
    public static final class Row {
        public final String key, label, unit;
        public final BigDecimal recorded, menu, projected, target, previousDay;

        public Row(String key, String label, String unit, BigDecimal recorded, BigDecimal menu,
                   BigDecimal projected, BigDecimal target, BigDecimal previousDay) {
            this.key = value(key); this.label = value(label); this.unit = value(unit);
            this.recorded = amount(recorded); this.menu = amount(menu);
            BigDecimal suppliedTotal = amount(projected), suppliedTarget = amount(target);
            this.projected = suppliedTotal != null && this.recorded != null && this.menu != null
                    && this.recorded.add(this.menu).compareTo(suppliedTotal) == 0 ? suppliedTotal : null;
            this.target = suppliedTarget != null && suppliedTarget.signum() > 0 ? suppliedTarget : null;
            this.previousDay = amount(previousDay);
        }
    }

    public static BottomSheetDialog show(Context context, Model model) {
        if (context == null || model == null) throw new IllegalArgumentException("A context and detached model are required");
        LinearLayout body = column(context); body.setTag("menu-detail-sheet"); body.setSaveEnabled(false);
        if (!model.portion.isBlank()) {
            TextView portion = copy(context, model.portion, 12, MUTED, false, "menu-detail-portion");
            add(body, portion, 0);
        }
        if (!model.summary.isBlank()) add(body, copy(context, model.summary, 14, INK, false, "menu-detail-summary"), model.portion.isBlank() ? 0 : 8);
        if (model.rows.isEmpty()) {
            add(body, copy(context, "공개된 정보만 참고할 수 있어요.", 12, MUTED, false, "menu-detail-confirmed-info"), 12);
        } else {
            LinearLayout nutrition = column(context); nutrition.setTag("menu-detail-nutrition");
            nutrition.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
            nutrition.setBackground(round(context, BG, 16, 0));
            TextView title = copy(context, "오늘 기록에 더하면", 14, INK, true, "menu-detail-nutrition-title");
            ViewCompat.setAccessibilityHeading(title, true); add(nutrition, title, 0);
            add(nutrition, legend(context), 8);
            for (Row row : model.rows) add(nutrition, nutrient(context, row), 13);
            add(body, nutrition, 14);
        }
        if (!model.highlights.isEmpty()) {
            add(body, copy(context, "함께 살펴본 기록", 12, INK, true, "menu-detail-highlights-title"), 16);
            for (String highlight : model.highlights) add(body, copy(context, "• " + highlight, 12, MUTED, false, "menu-detail-highlight"), 6);
        }
        if (!model.notes.isEmpty()) {
            add(body, copy(context, "참고할 점", 12, INK, true, "menu-detail-notes-title"), 14);
            for (String note : model.notes) add(body, copy(context, "• " + note, 11, MUTED, false, "menu-detail-note"), 5);
        }

        TextView evidence = copy(context, model.fullEvidence, 12, MUTED, false, "menu-detail-evidence-body");
        evidence.setVisibility(View.GONE);
        ActionButton toggle = button(context, "자세한 근거", false, () -> { });
        toggle.setTag("menu-detail-evidence-toggle"); toggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        toggle.setTone(Color.TRANSPARENT, BLUE, 0);
        toggle.setPadding(0, dp(context, 10), 0, dp(context, 10));
        toggle.setVisibility(model.fullEvidence.isBlank() ? View.GONE : View.VISIBLE);
        ViewCompat.setStateDescription(toggle, "접힘");
        toggle.setContentDescription("자세한 근거, 펼치기");
        toggle.setOnClickListener(view -> {
            boolean expanded = evidence.getVisibility() != View.VISIBLE;
            evidence.setVisibility(expanded ? View.VISIBLE : View.GONE);
            toggle.setText(expanded ? "근거 접기" : "자세한 근거"); toggle.setSelected(expanded);
            toggle.setContentDescription(expanded ? "자세한 근거, 접기" : "자세한 근거, 펼치기");
            ViewCompat.setStateDescription(toggle, expanded ? "펼쳐짐" : "접힘");
        });
        add(body, toggle, 10); add(body, evidence, 2);
        BottomSheetDialog[] dialog = new BottomSheetDialog[1];
        ActionButton close = button(context, "닫기", true, () -> { if (dialog[0] != null) dialog[0].dismiss(); });
        close.setId(android.R.id.button1); add(body, close, 16);
        dialog[0] = SheetSupport.open(context, model.menuName.isBlank() ? "메뉴 상세" : model.menuName, null, body);
        return dialog[0];
    }

    private static LinearLayout nutrient(Context context, Row row) {
        LinearLayout section = column(context); section.setTag("menu-detail-row-" + row.key); section.setSaveEnabled(false);
        int color = color(row.key);
        TextView label = copy(context, row.label, 13, INK, true, "menu-detail-" + row.key + "-label");
        BigDecimal percentage = percentage(row.projected, row.target);
        TextView ratio = copy(context, percentage == null ? "" : "목표의 " + number(percentage) + "%", 11,
                percentage != null && percentage.compareTo(HUNDRED) > 0 ? FAT : MUTED, false, "menu-detail-" + row.key + "-percentage");
        ratio.setVisibility(percentage == null ? View.GONE : View.VISIBLE);
        ratio.setContentDescription(row.label + ", " + ratio.getText());
        add(section, new AdaptiveLine(context, label, ratio), 0);
        TextView projected = copy(context, row.projected == null ? "합계 미확인" : quantity(row.projected, row.unit), 19, color, true,
                "menu-detail-" + row.key + "-projected");
        projected.setContentDescription(row.label + ", 이 메뉴를 더한 기록 합계 " + (row.projected == null ? "미확인" : quantity(row.projected, row.unit)));
        TextView target = copy(context, row.target == null ? "목표 미확인" : "/ 목표 " + quantity(row.target, row.unit), 11, MUTED, false,
                "menu-detail-" + row.key + "-target");
        target.setContentDescription(row.label + ", 하루 목표 " + (row.target == null ? "미확인" : quantity(row.target, row.unit)));
        add(section, new AdaptiveLine(context, projected, target), 5);

        ProjectionBar bar = new ProjectionBar(context, row, color);
        bar.setTag("menu-detail-gauge-" + row.key);
        LinearLayout.LayoutParams barLayout = new LinearLayout.LayoutParams(-1, dp(context, 7));
        barLayout.topMargin = dp(context, 7); section.addView(bar, barLayout);
        TextView recorded = copy(context, "오늘 " + (row.recorded == null ? "미확인" : quantity(row.recorded, row.unit)), 11, MUTED, false,
                "menu-detail-" + row.key + "-recorded");
        recorded.setContentDescription(row.label + ", 오늘 기록 " + (row.recorded == null ? "미확인" : quantity(row.recorded, row.unit)));
        TextView menu = copy(context, "이 메뉴 " + (row.menu == null ? "미공개" : "+" + quantity(row.menu, row.unit)), 11, MUTED, false,
                "menu-detail-" + row.key + "-menu");
        menu.setContentDescription(row.label + ", 이 메뉴 " + (row.menu == null ? "미공개" : quantity(row.menu, row.unit)));
        add(section, new AdaptiveLine(context, recorded, menu), 5);
        TextView previous = copy(context, row.previousDay == null ? "" : "어제 기록 " + quantity(row.previousDay, row.unit), 11, MUTED, false,
                "menu-detail-" + row.key + "-previous");
        previous.setContentDescription(row.label + ", 어제 기록 " + (row.previousDay == null ? "미확인" : quantity(row.previousDay, row.unit))
                + ", 오늘 합계에 더하지 않음");
        previous.setPadding(dp(context, 8), dp(context, 5), dp(context, 8), dp(context, 5));
        previous.setBackground(round(context, WHITE, 8, 0));
        previous.setVisibility(row.previousDay == null ? View.GONE : View.VISIBLE); add(section, previous, 6);
        return section;
    }

    private static LinearLayout legend(Context context) {
        LinearLayout legend = row(context); legend.setTag("menu-detail-legend");
        legend.setContentDescription("게이지의 진한색은 오늘 기록, 연한색은 이 메뉴");
        legend.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        addLegend(context, legend, BLUE, "오늘 기록", 0); addLegend(context, legend, lighter(BLUE), "이 메뉴", 14);
        return legend;
    }

    private static void addLegend(Context context, LinearLayout parent, int color, String label, int margin) {
        LinearLayout item = row(context); item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        View dot = new View(context); dot.setBackground(round(context, color, 3, 0));
        item.addView(dot, new LinearLayout.LayoutParams(dp(context, 8), dp(context, 8)));
        TextView text = text(context, label, 11, MUTED, false);
        LinearLayout.LayoutParams caption = new LinearLayout.LayoutParams(-2, -2); caption.leftMargin = dp(context, 5); item.addView(text, caption);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2); params.leftMargin = dp(context, margin); parent.addView(item, params);
    }

    /** Reflow text values rather than squeezing or ellipsizing them on small screens/large fonts. */
    private static final class AdaptiveLine extends LinearLayout {
        private final TextView first, second;
        private int previousOrientation = -1;
        AdaptiveLine(Context context, TextView first, TextView second) {
            super(context); this.first = first; this.second = second; setBaselineAligned(false); addView(first); addView(second);
        }
        @Override protected void onMeasure(int width, int height) {
            int available = MeasureSpec.getSize(width) - getPaddingLeft() - getPaddingRight();
            double needed = Layout.getDesiredWidth(first.getText(), first.getPaint())
                    + (second.getVisibility() == View.GONE ? 0 : Layout.getDesiredWidth(second.getText(), second.getPaint()) + dp(getContext(), 8));
            int orientation = MeasureSpec.getMode(width) != MeasureSpec.UNSPECIFIED && needed > available ? VERTICAL : HORIZONTAL;
            if (orientation != previousOrientation) {
                previousOrientation = orientation; setOrientation(orientation);
                first.setLayoutParams(new LayoutParams(orientation == VERTICAL ? -1 : -2, -2));
                LayoutParams right = new LayoutParams(orientation == VERTICAL ? -1 : 0, -2, orientation == VERTICAL ? 0 : 1);
                right.leftMargin = orientation == VERTICAL ? 0 : dp(getContext(), 8); right.topMargin = orientation == VERTICAL ? dp(getContext(), 3) : 0;
                second.setLayoutParams(right); second.setGravity(orientation == VERTICAL ? Gravity.START : Gravity.END);
            }
            super.onMeasure(width, height);
        }
    }

    /** Decorative, clipped geometry. The adjacent text retains actual values and ratios above 100%. */
    private static final class ProjectionBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final int baseColor, additionColor;
        private final float recorded, added;
        ProjectionBar(Context context, Row row, int color) {
            super(context); baseColor = color; additionColor = lighter(color);
            boolean known = row.recorded != null && row.menu != null && row.projected != null && row.target != null;
            float current = known ? fraction(row.recorded, row.target) : 0f;
            recorded = Math.min(1f, current);
            added = known ? Math.min(1f - recorded, fraction(row.menu, row.target)) : 0f;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            bounds.set(0, 0, getWidth(), getHeight());
            if (bounds.width() <= 0 || bounds.height() <= 0) return;
            float radius = bounds.height() / 2f; paint.setColor(NutrientBarView.TRACK_COLOR); canvas.drawRoundRect(bounds, radius, radius, paint);
            int saved = canvas.save();
            android.graphics.Path track = new android.graphics.Path(); track.addRoundRect(bounds, radius, radius, android.graphics.Path.Direction.CW); canvas.clipPath(track);
            if (recorded > 0) { paint.setColor(baseColor); canvas.drawRect(0, 0, getWidth() * recorded, getHeight(), paint); }
            if (added > 0) { paint.setColor(additionColor); canvas.drawRect(getWidth() * recorded, 0, getWidth() * (recorded + added), getHeight(), paint); }
            canvas.restoreToCount(saved);
        }
    }

    private static TextView copy(Context context, String value, int size, int color, boolean bold, String tag) {
        TextView text = text(context, value, size, color, bold); text.setTag(tag); text.setSaveEnabled(false); return text;
    }
    private static String value(String value) { return value == null ? "" : value; }
    private static String quantity(BigDecimal value, String unit) { return number(value) + (unit.isEmpty() ? "" : " " + unit); }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
    private static List<String> lines(List<String> values, int maximum) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (values != null) for (String line : values) if (line != null && !line.isBlank() && result.size() < maximum) result.add(line.trim());
        return Collections.unmodifiableList(new ArrayList<>(result));
    }
    private static BigDecimal amount(BigDecimal value) {
        return value != null && value.signum() >= 0 && value.precision() <= 36 && value.scale() >= -18 && value.scale() <= 18
                && (long) value.precision() - value.scale() <= 18 ? value : null;
    }
    private static BigDecimal percentage(BigDecimal value, BigDecimal target) {
        return value == null || target == null ? null : value.multiply(HUNDRED).divide(target, 1, RoundingMode.HALF_UP);
    }
    private static float fraction(BigDecimal value, BigDecimal target) { return value.divide(target, 8, RoundingMode.HALF_UP).min(BigDecimal.ONE).floatValue(); }
    private static int color(String key) { return "protein".equals(key) ? PROTEIN : "fat".equals(key) ? FAT : BLUE; }
    private static int lighter(int color) {
        return Color.rgb(Math.round(Color.red(color) * .28f + 255 * .72f), Math.round(Color.green(color) * .28f + 255 * .72f),
                Math.round(Color.blue(color) * .28f + 255 * .72f));
    }
}
