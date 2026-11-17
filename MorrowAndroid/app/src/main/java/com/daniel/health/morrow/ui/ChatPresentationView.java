package com.daniel.health.morrow.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.data.ChatPresentation.Block;
import com.daniel.health.morrow.data.ChatPresentation.AnalysisOption;
import com.daniel.health.morrow.data.ChatPresentation.Meal;
import com.daniel.health.morrow.data.ChatPresentation.Nutrition;
import com.daniel.health.morrow.data.ChatPresentation.Point;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Compact, native-drawn cards backed solely by the persisted numeric presentation. */
// A programmatic message component: data and explicit record callbacks are mandatory inputs.
@SuppressLint("ViewConstructor")
public final class ChatPresentationView extends LinearLayout {
    public static final String TAG = "chat-presentation";
    private static final String[] MACROS = {"탄수화물", "단백질", "지방"};
    private static final int[] COLORS = {BLUE, 0xFF538F88, 0xFFC88F5B};
    private final List<View> analysisChoices = new ArrayList<>();
    private final List<View> workoutActions = new ArrayList<>();
    private boolean analysisEnabled;
    private LinearLayout insightDetails;
    private ActionButton insightDetailsToggle;
    private Consumer<Boolean> insightDetailsListener;
    public ChatPresentationView(Context context, ChatPresentation presentation, Consumer<Meal> recordMeal) {
        this(context, presentation, recordMeal, null);
    }
    public ChatPresentationView(Context context, ChatPresentation presentation, Consumer<Meal> recordMeal,
                                Consumer<AnalysisOption> analyzeRecords) {
        this(context, presentation, recordMeal, analyzeRecords, null);
    }
    public ChatPresentationView(Context context, ChatPresentation presentation, Consumer<Meal> recordMeal,
                                Consumer<AnalysisOption> analyzeRecords, Consumer<Block> createWorkout) {
        super(context); setTag(TAG); setOrientation(VERTICAL);
        analysisEnabled = analyzeRecords != null;
        if (presentation == null) return;
        boolean conciseAnalysis = presentation.hasRecordInsight();
        LinearLayout analysisDetails = column(context);
        analysisDetails.setTag("chat-insight-details"); analysisDetails.setVisibility(GONE);
        ChatPresentation.RecordInsight insight = null;
        if (conciseAnalysis) for (Block block : presentation.blocks) if (block.type == ChatPresentation.Type.RECORD_INSIGHT) {
            insight = block.insight; add(this, insight(context, block), 0); break;
        }
        for (Block block : presentation.blocks) {
            if (block.type == ChatPresentation.Type.RECORD_INSIGHT) continue;
            LinearLayout card = column(context);
            card.setTag("chat-block-" + block.type.name());
            card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
            card.setBackground(round(context, WHITE, 18, LINE));
            String title = block.title.isEmpty() ? block.type == ChatPresentation.Type.MEAL_OPTIONS ? "다음 식사 후보"
                    : block.type == ChatPresentation.Type.ENERGY_TREND ? "기록 비교"
                    : block.type == ChatPresentation.Type.WORKOUT_OPTIONS ? "추천 운동"
                    : block.type == ChatPresentation.Type.RECORD_ANALYSIS_OPTIONS ? "분석할 기간을 선택하세요" : "섭취 기록" : block.title;
            add(card, text(context, title, 15, INK, true), 0);
            if (block.type != ChatPresentation.Type.RECORD_ANALYSIS_OPTIONS) add(card, text(context, dates(block), 11, MUTED, false), 6);
            if (block.type == ChatPresentation.Type.NUTRIENT_PROGRESS) daily(card, block);
            else if (block.type == ChatPresentation.Type.ENERGY_TREND) trend(card, block);
            else if (block.type == ChatPresentation.Type.MEAL_OPTIONS) meals(card, block, recordMeal);
            else if (block.type == ChatPresentation.Type.WORKOUT_OPTIONS) workouts(card, block, createWorkout);
            else analysis(card, block, analyzeRecords);
            boolean numeric = block.type == ChatPresentation.Type.NUTRIENT_PROGRESS || block.type == ChatPresentation.Type.ENERGY_TREND;
            LinearLayout destination = conciseAnalysis && numeric ? analysisDetails : this;
            add(destination, card, destination.getChildCount() == 0 ? 0 : 10);
        }
        if (insight != null) {
            for (int index = 0; index < insight.detailNotes.size(); index++) {
                TextView note = text(context, "• " + insight.detailNotes.get(index), 11, MUTED, false);
                note.setTag("chat-insight-note-" + index); add(analysisDetails, note, 8);
            }
            if (analysisDetails.getChildCount() > 0) {
                ActionButton toggle = button(context, "수치·계산 보기", false, () -> {});
                toggle.setTag("chat-insight-details-toggle");
                insightDetails = analysisDetails; insightDetailsToggle = toggle;
                ViewCompat.setStateDescription(toggle, "접힘");
                toggle.setOnClickListener(unused -> {
                    boolean expanded = analysisDetails.getVisibility() != VISIBLE;
                    setInsightDetailsExpanded(expanded);
                    if (insightDetailsListener != null) insightDetailsListener.accept(expanded);
                });
                add(this, toggle, 6); add(this, analysisDetails, 6);
            }
        }
    }
    private LinearLayout insight(Context context, Block block) {
        ChatPresentation.RecordInsight value = block.insight;
        LinearLayout card = column(context); card.setTag("chat-block-RECORD_INSIGHT");
        card.setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14));
        card.setBackground(round(context, WHITE, 18, LINE));
        TextView label = text(context, block.title.isEmpty() ? "이번 기록의 핵심" : block.title, 12, MUTED, true);
        add(card, label, 0);
        add(card, text(context, dates(block), 10, MUTED, false), 5);
        TextView headline = text(context, value.headline, 18, INK, true); headline.setTag("chat-insight-headline");
        ViewCompat.setAccessibilityHeading(headline, true); add(card, headline, 10);
        TextView meaning = text(context, value.meaning, 13, INK, false); meaning.setTag("chat-insight-meaning"); add(card, meaning, 9);
        TextView coverage = text(context, "식사 " + value.foodRecordedDays + "/" + value.totalDays + "일 · 운동 "
                + value.exerciseRecordedDays + "/" + value.totalDays + "일", 10, MUTED, false);
        coverage.setTag("chat-insight-coverage");
        coverage.setContentDescription(dates(block) + ", 앱 기록 범위, " + coverage.getText()); add(card, coverage, 9);
        TextView evidenceLabel = text(context, "내 기록에서 확인한 근거", 11, MUTED, true); add(card, evidenceLabel, 16);
        LinearLayout evidence = column(context); evidence.setTag("chat-insight-evidence");
        if (!block.evidenceCards.isEmpty()) {
            for (int index = 0; index < block.evidenceCards.size(); index++)
                add(evidence, evidenceCard(context, block.evidenceCards.get(index), index), 8);
        } else {
            // Existing conversations keep their exact evidence without reinterpreting prose as data.
            for (String item : value.evidence) {
                TextView fact = text(context, item, 12, INK, false);
                fact.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
                fact.setBackground(round(context, BG, 12, 0)); add(evidence, fact, 8);
            }
        }
        add(card, evidence, 0);
        LinearLayout next = column(context); next.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        next.setBackground(round(context, 0xFFF0F3FF, 12, 0));
        add(next, text(context, "다음 행동", 11, BLUE, true), 0);
        TextView action = text(context, value.nextStep, 13, INK, true); action.setTag("chat-insight-next-step"); add(next, action, 6);
        add(card, next, 16); return card;
    }
    private LinearLayout evidenceCard(Context context, ChatPresentation.EvidenceCard value, int index) {
        String tag = "chat-insight-evidence-card-" + index;
        LinearLayout card = column(context); card.setTag(tag);
        card.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        card.setBackground(round(context, BG, 12, 0));
        TextView title = text(context, value.title, 11, MUTED, true); title.setTag(tag + "-title");
        ViewCompat.setAccessibilityHeading(title, true); add(card, title, 0);
        boolean metric = !"RECORD".equals(value.category);
        TextView fact = text(context, value.value, metric ? 18 : 12, INK, metric);
        fact.setTag(tag + "-value"); add(card, fact, 6);
        for (int detail = 0; detail < value.details.size(); detail++) {
            TextView line = text(context, value.details.get(detail), 11, MUTED, false);
            line.setTag(tag + "-detail-" + detail); add(card, line, detail == 0 ? 8 : 4);
        }
        return card;
    }
    /** Restore per-message UI state without treating restoration as another user action. */
    public void setInsightDetailsExpanded(boolean expanded) {
        if (insightDetails == null || insightDetailsToggle == null) return;
        insightDetails.setVisibility(expanded ? VISIBLE : GONE);
        insightDetailsToggle.setText(expanded ? "수치·계산 접기" : "수치·계산 보기");
        ViewCompat.setStateDescription(insightDetailsToggle, expanded ? "펼쳐짐" : "접힘");
    }
    public boolean isInsightDetailsExpanded() { return insightDetails != null && insightDetails.getVisibility() == VISIBLE; }
    public void setInsightDetailsListener(Consumer<Boolean> listener) { insightDetailsListener = listener; }
    /** The owner synchronizes these controls with its current room's sending/pending state. */
    public void setAnalysisEnabled(boolean enabled) {
        analysisEnabled = enabled;
        for (View choice : analysisChoices) { choice.setEnabled(enabled); choice.setAlpha(enabled ? 1 : .42f); }
    }
    public void setWorkoutEnabled(boolean enabled, boolean alreadySaved) {
        for (View action : workoutActions) {
            action.setEnabled(enabled && !alreadySaved); action.setAlpha(enabled && !alreadySaved ? 1 : .55f);
            if (action instanceof TextView) ((TextView) action).setText(alreadySaved ? "오늘의 운동에 추가됨" : "운동 계획 만들기");
        }
    }
    private void workouts(LinearLayout card, Block block, Consumer<Block> callback) {
        Context context = getContext(); int minutes = 0;
        for (ChatPresentation.Workout workout : block.workouts) {
            minutes += workout.durationMinutes;
            LinearLayout line = row(context); line.setPadding(0, dp(context, 8), 0, dp(context, 8));
            LinearLayout words = column(context);
            add(words, text(context, workout.name, 14, INK, true), 0);
            if (!workout.reason.isEmpty()) add(words, text(context, workout.reason, 11, MUTED, false), 5);
            line.addView(words, new LayoutParams(0, -2, 1));
            TextView time = text(context, workout.durationMinutes + "분", 12, BLUE, true);
            LayoutParams timeParams = new LayoutParams(-2, -2); timeParams.leftMargin = dp(context, 10); line.addView(time, timeParams);
            add(card, line, 8);
        }
        add(card, text(context, "총 " + minutes + "분", 12, INK, true), 12);
        if (callback != null) {
            ActionButton action = button(context, "운동 계획 만들기", true, () -> {});
            action.setOnClickListener(ignored -> { if (action.isEnabled()) callback.accept(block); });
            action.setTag("chat-create-workout-plan"); workoutActions.add(action); add(card, action, 10);
        }
    }
    private void analysis(LinearLayout card, Block block, Consumer<AnalysisOption> callback) {
        for (AnalysisOption option : block.analysisOptions) {
            LinearLayout button = row(getContext()); button.setTag("chat-analysis-" + option.period.name());
            button.setPadding(dp(getContext(), 12), dp(getContext(), 12), dp(getContext(), 12), dp(getContext(), 12));
            button.setMinimumHeight(dp(getContext(), 70)); button.setBackground(round(getContext(), BG, 13, 0));
            LinearLayout labels = column(getContext());
            add(labels, text(getContext(), option.label, 14, INK, true), 0);
            String range = option.startDate.equals(option.endDate) ? option.startDate.toString()
                    : String.format(Locale.KOREA, "%s – %s", option.startDate, option.endDate);
            add(labels, text(getContext(), range, 10, MUTED, false), 6);
            button.addView(labels, new LayoutParams(0, -2, 1));
            IconView arrow = new IconView(getContext(), "arrow", BLUE);
            arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams icon = new LayoutParams(dp(getContext(), 16), dp(getContext(), 16)); icon.leftMargin = dp(getContext(), 8);
            button.addView(arrow, icon);
            button.setContentDescription(option.label + ", " + range);
            button.setClickable(true); button.setFocusable(true); button.setEnabled(callback != null);
            button.setOnClickListener(unused -> {
                if (!analysisEnabled || !button.isEnabled() || callback == null) return;
                setAnalysisEnabled(false); // One selection per pending send, including stale detached controls.
                callback.accept(option);
            });
            analysisChoices.add(button); add(card, button, 10);
        }
    }
    private void daily(LinearLayout card, Block block) {
        calorie(card, block.consumed.calories, block.targets.calories, "섭취", null, null, false);
        add(card, macros(block.consumed, block.targets, null), 18);
        add(card, text(getContext(), "하루 목표 대비 · 답변 시점의 기록", 10, MUTED, false), 13);
    }
    private void calorie(LinearLayout card, BigDecimal amount, BigDecimal target, String label,
                         BigDecimal actual, BigDecimal added, boolean projected) {
        TextView value = text(getContext(), number(amount) + " kcal", 24, INK, true);
        value.setTag("chat-calories");
        TextView goal = text(getContext(), positive(target) ? "/ " + number(target) + " kcal" : "목표 미설정", 10, MUTED, false);
        goal.setTag("chat-calorie-target");
        LinearLayout line = new ValueLine(getContext(), value, goal, 8);
        add(card, line, 16);
        SegmentedBar bar = new SegmentedBar(getContext(), BLUE, projected ? actual : amount, projected ? added : null, target);
        bar.setTag("chat-calorie-bar"); add(card, bar, 8);
        add(card, text(getContext(), label + (positive(target) && amount != null ? " · 목표의 " + percentage(amount, target) + "%" : ""), 11, MUTED, false), 7);
    }
    private LinearLayout macros(Nutrition amount, Nutrition targets, Nutrition actual) {
        LinearLayout macros = row(getContext()); macros.setTag("chat-macros"); macros.setBaselineAligned(false);
        for (int i = 0; i < 3; i++) {
            BigDecimal portion = amount.at(i + 1), goal = targets.at(i + 1);
            BigDecimal existing = actual == null ? null : actual.at(i + 1);
            BigDecimal combined = actual == null ? null : addKnown(existing, portion);
            BigDecimal value = actual == null ? portion : combined != null ? combined : existing == null ? portion : null;
            LinearLayout cell = column(getContext()); cell.setTag("chat-macro-" + i);
            add(cell, text(getContext(), MACROS[i], 10, MUTED, false), 0);
            TextView current = text(getContext(), number(value), 13, INK, true);
            String description = MACROS[i] + " " + (value == null ? "미확인" : number(value) + " g");
            if (actual != null) description += ", 기록된 섭취 "
                    + (existing == null ? "미확인" : number(existing) + " g") + ", 이 식사 "
                    + (portion == null ? "미확인" : number(portion) + " g") + ", 식사 후 "
                    + (combined == null ? "미확인" : number(combined) + " g");
            current.setContentDescription(description);
            TextView denominator = text(getContext(), positive(goal) ? " / " + number(goal) + " g" : " g", 9, MUTED, false);
            add(cell, new ValueLine(getContext(), current, denominator, 1), 5);
            SegmentedBar bar = new SegmentedBar(getContext(), COLORS[i], actual == null ? value : existing,
                    actual == null ? null : portion, goal);
            bar.setTag("chat-macro-bar-" + i); add(cell, bar, 8);
            if (actual != null) add(cell, text(getContext(), portion == null ? "이 식사 미확인"
                    : combined != null ? "이 식사 " + number(portion) + " g" : "이 식사만", 9, MUTED, false), 5);
            LayoutParams layout = new LayoutParams(0, -2, 1); layout.leftMargin = i == 0 ? 0 : dp(getContext(), 9);
            macros.addView(cell, layout);
        }
        return macros;
    }
    private void meals(LinearLayout card, Block block, Consumer<Meal> recordMeal) {
        Context context = getContext();
        SwipeCardDeck deck = new SwipeCardDeck(context); deck.setTag("chat-meal-deck");
        LinearLayout controls = row(context); TextView count = text(context, String.format(Locale.KOREA, "%d / %d", 1, block.meals.size()), 11, MUTED, false);
        count.setTag("chat-meal-count"); controls.addView(count, new LayoutParams(0, -2, 1));
        ActionButton previous = button(context, "‹", false, () -> deck.select(deck.selectedIndex() - 1, true));
        ActionButton next = button(context, "›", false, () -> deck.select(deck.selectedIndex() + 1, true));
        previous.setContentDescription("이전 식사 후보"); next.setContentDescription("다음 식사 후보");
        previous.setTag("chat-meal-previous"); next.setTag("chat-meal-next");
        controls.addView(previous, new LayoutParams(dp(context, 48), -2));
        controls.addView(next, new LayoutParams(dp(context, 48), -2));
        previous.setEnabled(false); next.setEnabled(block.meals.size() > 1);
        add(card, controls, 9);
        deck.bind(block.meals.size(), 0, index -> meal(block, block.meals.get(index), recordMeal), view -> {}, index -> {
            count.setText(String.format(Locale.KOREA, "%d / %d", index + 1, block.meals.size()));
            previous.setEnabled(index > 0); next.setEnabled(index + 1 < block.meals.size());
        });
        add(card, deck, 6);
        add(card, text(context, "진한 막대: 기록된 섭취 · 옅은 막대: 선택한 식사", 10, MUTED, false), 12);
        if (block.consumed.calories == null || block.consumed.carbohydrate == null
                || block.consumed.protein == null || block.consumed.fat == null)
            add(card, text(context, "기존 섭취가 미확인인 항목은 이 식사만 표시합니다.", 10, MUTED, false), 5);
    }
    private View meal(Block block, Meal meal, Consumer<Meal> recordMeal) {
        Context context = getContext(); LinearLayout content = column(context);
        content.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));
        content.setBackground(round(context, BG, 14, 0));
        add(content, text(context, meal.name, 18, INK, true), 0);
        add(content, text(context, number(meal.amount) + " " + meal.unit + " · 이 식사 "
                + (meal.nutrition.calories == null ? "열량 미확인" : number(meal.nutrition.calories) + " kcal"), 11, MUTED, false), 6);
        BigDecimal total = addKnown(block.consumed.calories, meal.nutrition.calories);
        BigDecimal shown = total != null ? total : block.consumed.calories == null ? meal.nutrition.calories : null;
        calorie(content, shown, block.targets.calories, total != null ? "식사 후 예상" : block.consumed.calories == null ? "이 식사만" : "식사 후 예상 미확인",
                block.consumed.calories, meal.nutrition.calories, true);
        add(content, macros(meal.nutrition, block.targets, block.consumed), 15);
        if (total == null) add(content, text(context, "식사 후 총 섭취량 미확인", 11, MUTED, false), 12);
        if (!meal.reason.isEmpty()) add(content, text(context, meal.reason, 12, INK, false), 12);
        if (!meal.sourceLabel.isEmpty()) add(content, text(context, meal.sourceLabel, 10, MUTED, false), 10);
        if (recordMeal != null) {
            ActionButton button = button(context, "섭취량 확인하고 기록", false, () -> recordMeal.accept(meal));
            button.setTag("chat-record-meal"); add(content, button, 12);
        }
        return content;
    }
    private void trend(LinearLayout card, Block block) {
        Context context = getContext(); TextView details = text(context, "", 11, INK, false);
        TextView legend = text(context, "파랑: 섭취 · 초록: 운동 소모 · 점선: 하루 목표", 10, MUTED, false);
        details.setTag("chat-trend-details"); final ChatTrendChartView[] chart = new ChatTrendChartView[1];
        chart[0] = new ChatTrendChartView(context, block, day -> details.setText(dayDetails(block.points.get(day), chart[0].nutrient())));
        SegmentControl selector = segmented(context, new String[]{"열량", "탄수", "단백질", "지방"}, 0, nutrient -> {
            chart[0].setNutrient(nutrient); details.setText(dayDetails(block.points.get(chart[0].selectedDay()), nutrient));
            legend.setText(nutrient == 0 ? "파랑: 섭취 · 초록: 운동 소모 · 점선: 하루 목표"
                    : "막대: " + MACROS[nutrient - 1] + " 섭취 · 점선: 하루 목표");
        });
        selector.setTag("chat-trend-selector"); add(card, selector, 12); add(card, chart[0], 8);
        details.setText(dayDetails(block.points.get(chart[0].selectedDay()), 0)); add(card, details, 9);
        add(card, legend, 9);
        add(card, text(context, "기록이 없거나 확인되지 않은 값은 빈칸으로 표시합니다.", 10, MUTED, false), 5);
    }
    private static String dayDetails(Point point, int nutrient) {
        String intake = !point.foodRecorded ? "식사 미확인" : number(point.at(nutrient)) + (nutrient == 0 ? " kcal" : " g");
        return point.date.getMonthValue() + "/" + point.date.getDayOfMonth() + " · " + intake
                + (nutrient == 0 ? " · 운동 " + (!point.exerciseRecorded ? "미확인" : number(point.burnedCalories) + " kcal") : "");
    }
    private static String dates(Block block) {
        String start = block.startDate.getYear() + "년 " + block.startDate.getMonthValue() + "월 " + block.startDate.getDayOfMonth() + "일";
        return block.startDate.equals(block.endDate) ? start : start + " – "
                + (block.startDate.getYear() == block.endDate.getYear() ? "" : block.endDate.getYear() + "년 ")
                + block.endDate.getMonthValue() + "월 " + block.endDate.getDayOfMonth() + "일";
    }
    private static String number(BigDecimal value) {
        return value == null ? "—" : String.format(Locale.KOREA, value.stripTrailingZeros().scale() > 0 ? "%,.1f" : "%,.0f", value);
    }
    private static boolean positive(BigDecimal value) { return value != null && value.signum() > 0; }
    private static BigDecimal addKnown(BigDecimal first, BigDecimal second) { return first == null || second == null ? null : first.add(second); }
    private static String percentage(BigDecimal value, BigDecimal target) {
        return value.multiply(BigDecimal.valueOf(100)).divide(target, 0, RoundingMode.HALF_UP).toPlainString();
    }
    /** Keep nutrients horizontal, but allow each value/goal pair to reflow at large font sizes. */
    private static final class ValueLine extends LinearLayout {
        private final TextView value, target;
        private final int gap;
        private int previousOrientation = -1;
        ValueLine(Context context, TextView value, TextView target, int gap) {
            super(context); this.value = value; this.target = target; this.gap = gap;
            addView(value); addView(target);
        }
        @Override protected void onMeasure(int width, int height) {
            int available = MeasureSpec.getSize(width);
            int wanted = (int)Math.ceil(Layout.getDesiredWidth(value.getText(), value.getPaint())
                    + Layout.getDesiredWidth(target.getText(), target.getPaint())) + dp(getContext(), gap);
            int orientation = MeasureSpec.getMode(width) != MeasureSpec.UNSPECIFIED && wanted > available ? VERTICAL : HORIZONTAL;
            if (orientation != previousOrientation) {
                previousOrientation = orientation; setOrientation(orientation);
                int childWidth = orientation == HORIZONTAL ? LayoutParams.WRAP_CONTENT : LayoutParams.MATCH_PARENT;
                value.setLayoutParams(new LayoutParams(childWidth, -2));
                LayoutParams second = new LayoutParams(childWidth, -2);
                second.leftMargin = orientation == HORIZONTAL ? dp(getContext(), gap) : 0;
                second.topMargin = orientation == VERTICAL ? dp(getContext(), 3) : 0;
                target.setLayoutParams(second);
            }
            super.onMeasure(width, height);
        }
    }
    /** Decoration only: adjacent labels carry the full, unclamped accessible values. */
    private static final class SegmentedBar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final int color;
        private final float consumed, projected;
        SegmentedBar(Context context, int color, BigDecimal actual, BigDecimal added, BigDecimal goal) {
            super(context); this.color = color;
            consumed = fraction(actual, goal);
            projected = added == null ? consumed : Math.max(consumed, fraction(actual == null ? added : actual.add(added), goal));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onMeasure(int width, int height) {
            setMeasuredDimension(resolveSize(dp(getContext(), 120), width), resolveSize(dp(getContext(), 7), height));
        }
        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(NutrientBarView.TRACK_COLOR); bounds.set(0, 0, getWidth(), getHeight());
            canvas.drawRoundRect(bounds, getHeight() / 2f, getHeight() / 2f, paint);
            if (projected > consumed) {
                paint.setColor((color & 0x00FFFFFF) | 0x55000000); bounds.right = getWidth() * projected;
                canvas.drawRoundRect(bounds, getHeight() / 2f, getHeight() / 2f, paint);
            }
            if (consumed > 0) {
                paint.setColor(color); bounds.right = getWidth() * consumed;
                canvas.drawRoundRect(bounds, getHeight() / 2f, getHeight() / 2f, paint);
            }
        }
        private static float fraction(BigDecimal amount, BigDecimal goal) {
            return amount == null || !positive(goal) ? 0
                    : Math.max(0, Math.min(1, amount.divide(goal, 6, RoundingMode.HALF_UP).floatValue()));
        }
    }
}
