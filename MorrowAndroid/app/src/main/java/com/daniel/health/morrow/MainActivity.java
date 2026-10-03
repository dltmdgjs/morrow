package com.daniel.health.morrow;

import android.app.DatePickerDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.DemoJournal;
import com.daniel.health.morrow.data.DemoJournal.Entry;
import com.daniel.health.morrow.data.DemoJournal.Type;
import com.daniel.health.morrow.ui.IconView;
import com.daniel.health.morrow.ui.OrbitView;
import com.daniel.health.morrow.ui.TrendView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Independent, interactive design preview — not the production health application.
 * Local sample entries deliberately cannot reach the existing server or old app's storage.
 * The native view shell makes the proposed navigation testable before API migration.
 */
public final class MainActivity extends AppCompatActivity {
    private static final int INK = Color.rgb(23, 38, 60);
    private static final int MUTED = Color.rgb(101, 113, 136);
    private static final int BLUE = Color.rgb(52, 88, 219);
    private static final int SOFT = Color.rgb(230, 236, 255);
    private static final int PEACH = Color.rgb(246, 218, 198);
    private static final int BG = Color.rgb(247, 248, 252);
    private static final int LINE = Color.rgb(220, 227, 241);
    private static final int WHITE = Color.WHITE;
    private static final String PREFS = "morrow_design_preview";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN);
    private PreviewState state;
    private LinearLayout root, nav;
    private FrameLayout host;
    private ScrollView scroll;
    private int introPage = -1;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        root = findViewById(R.id.root);
        host = findViewById(R.id.screenHost);
        nav = findViewById(R.id.bottomNav);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(getWindow(), root).setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            view.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, ime.bottom));
            return windowInsets;
        });
        state = new ViewModelProvider(this).get(PreviewState.class);
        if (savedInstanceState != null) {
            state.tab = savedInstanceState.getInt("tab", 0);
            state.period = savedInstanceState.getInt("period", 7);
            state.intention = savedInstanceState.getString("intention", state.intention);
            state.selectedDay = LocalDate.parse(savedInstanceState.getString("selectedDay", state.today.toString()));
            introPage = savedInstanceState.getInt("introPage", -1);
        } else if (!getPreferences().getBoolean("explored", false)) {
            introPage = 0;
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (introPage == 1) showIntro(0);
                else if (introPage == -1 && state.tab != 0) switchTab(0);
                else finish();
            }
        });
        if (introPage >= 0) showIntro(introPage); else render();
    }

    private android.content.SharedPreferences getPreferences() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private void showIntro(int page) {
        introPage = page;
        nav.setVisibility(View.GONE);
        LinearLayout content = newPage();
        wordmark(content, false);
        if (page == 0) {
            TextView eyebrow = text("A LITTLE, EVERY DAY", 12, BLUE, true);
            eyebrow.setLetterSpacing(.15f);
            add(content, eyebrow, 34);
            add(content, text("나를 돌보는,\n가장 가벼운 시작.", 34, INK, true), 14);
            add(content, text("식사와 움직임을 기록하고\n나에게 맞는 다음 한 걸음을 찾아요.", 16, MUTED, false), 18);
            OrbitView artwork = new OrbitView(this);
            artwork.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            content.addView(artwork, new LinearLayout.LayoutParams(-1, dp(218)));
            add(content, text("기록은 간단하게.\n변화는 나의 속도로.", 20, INK, true), 4);
            add(content, primary("나의 방향 정하기", () -> showIntro(1)), 26);
            add(content, secondary("먼저 둘러보기", this::enterPreview), 8);
            add(content, text("디자인 미리보기 · 계정 없이 예시 데이터로 체험합니다.", 12, MUTED, false), 18);
        } else {
            add(content, text("01 / 01", 12, BLUE, true), 30);
            add(content, text("지금 나에게\n가장 중요한 것은?", 32, INK, true), 12);
            add(content, text("숫자로 시작하지 않아도 괜찮아요.\n방향은 언제든 바꿀 수 있어요.", 16, MUTED, false), 16);
            for (String option : new String[]{"건강한 습관 만들기", "식사 균형 살펴보기", "꾸준히 움직이기"}) {
                boolean selected = option.equals(state.intention);
                LinearLayout choice = row();
                choice.setPadding(dp(20), dp(18), dp(20), dp(18));
                choice.setBackground(round(selected ? SOFT : WHITE, 20, selected ? BLUE : LINE));
                choice.addView(text(option, 17, selected ? BLUE : INK, true), weight());
                choice.addView(new IconView(this, selected ? "check" : "arrow", selected ? BLUE : MUTED), square(24));
                choice.setMinimumHeight(dp(72));
                click(choice, option + (selected ? ", 선택됨" : ""), () -> { state.intention = option; showIntro(1); });
                add(content, choice, 16);
            }
            add(content, primary("이 방향으로 둘러보기", this::enterPreview), 32);
            add(content, text("현재 선택은 이 미리보기에만 적용돼요.\n건강정보 입력과 계정 연결은 아직 하지 않습니다.", 13, MUTED, false), 18);
        }
    }

    private void enterPreview() {
        introPage = -1;
        getPreferences().edit().putBoolean("explored", true).apply();
        state.tab = 0;
        render();
    }

    private void render() {
        introPage = -1;
        nav.setVisibility(View.VISIBLE);
        LinearLayout content = newPage();
        wordmark(content, true);
        if (state.tab == 0) today(content);
        else if (state.tab == 1) flow(content);
        else coach(content);
        buildNavigation();
        int y = state.scroll[state.tab];
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void switchTab(int tab) {
        if (scroll != null && introPage == -1) state.scroll[state.tab] = scroll.getScrollY();
        state.tab = tab;
        render();
    }

    private LinearLayout newPage() {
        host.removeAllViews();
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column();
        content.setPadding(dp(24), dp(14), dp(24), dp(28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        host.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        return content;
    }

    private void wordmark(LinearLayout parent, boolean actions) {
        LinearLayout row = row();
        TextView brand = text("morrow", 27, INK, true);
        brand.setLetterSpacing(-.055f);
        row.addView(brand, weight());
        TextView preview = text("예시 데이터", 11, BLUE, true);
        preview.setPadding(dp(10), dp(6), dp(10), dp(6));
        preview.setBackground(round(SOFT, 18, 0));
        row.addView(preview);
        if (actions) {
            LinearLayout.LayoutParams p = square(48); p.leftMargin = dp(8);
            row.addView(iconButton("user", "프로필 및 미리보기 안내", this::profile), p);
        }
        row.setMinimumHeight(dp(48));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void today(LinearLayout parent) {
        add(parent, text(state.today.format(DAY), 13, MUTED, false), 26);
        add(parent, text("오늘의 좋은 선택,\n하나면 충분해요.", 30, INK, true), 8);
        add(parent, text(state.intention, 14, MUTED, false), 10);

        LinearLayout hero = column();
        hero.setPadding(dp(22), dp(22), dp(22), dp(20));
        hero.setBackground(round(INK, 28, 0));
        LinearLayout heroTop = row();
        heroTop.addView(text("YOUR NEXT STEP", 11, Color.rgb(174, 192, 255), true), weight());
        heroTop.addView(new IconView(this, "sun", PEACH), square(28));
        hero.addView(heroTop);
        add(hero, text("식사 뒤의 산책,\n10분부터 시작해요.", 25, WHITE, true), 20);
        add(hero, text("예시 제안 · 무리하지 않는 작은 실천", 13, Color.rgb(189, 203, 224), false), 12);
        LinearLayout heroAction = row();
        heroAction.setMinimumHeight(dp(48));
        heroAction.addView(text("코치와 계획 살펴보기", 14, WHITE, true), weight());
        heroAction.addView(new IconView(this, "arrow", WHITE), square(22));
        click(heroAction, "산책 계획 살펴보기", () -> switchTab(2));
        add(hero, heroAction, 16);
        add(parent, hero, 24);

        add(parent, primary("＋  오늘 기록하기", () -> recordSheet(state.today)), 18);
        section(parent, "오늘의 기록", "기록 보기", () -> switchTab(1));
        LinearLayout summary = card(WHITE);
        LinearLayout top = row();
        top.addView(text("식사", 14, MUTED, true), weight());
        top.addView(text("예시 목표 2,000 kcal", 11, MUTED, false));
        summary.addView(top);
        LinearLayout number = row();
        number.addView(text(String.format(Locale.KOREA, "%,d", state.journal.getCalories(state.today)), 38, INK, true));
        TextView unit = text("  kcal", 14, MUTED, false);
        number.addView(unit);
        add(summary, number, 6);
        LinearLayout track = row();
        track.setBackground(round(LINE, 4, 0));
        float fraction = Math.max(.001f, Math.min(1f, state.journal.getCalories(state.today) / 2000f));
        View fill = new View(this); fill.setBackground(round(BLUE, 4, 0));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(7), fraction));
        if (fraction < 1) track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(7), 1f - fraction));
        add(summary, track, 14);
        add(summary, text("목표는 경쟁이 아닌, 나를 이해하는 기준이에요.", 12, MUTED, false), 12);
        add(parent, summary, 12);

        LinearLayout stats = row();
        LinearLayout exercise = metric("activity", "활동", state.journal.getActivityMinutes(state.today) + "분", "기록된 시간", () -> recordForm(Type.ACTIVITY, state.today));
        Double weight = state.journal.latestWeight(state.today);
        LinearLayout weightCard = metric("weight", "체중", weight == null ? "아직 없음" : format(weight) + " kg", "최근 기록", () -> recordForm(Type.WEIGHT, state.today));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1); half.rightMargin = dp(6);
        stats.addView(exercise, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, -2, 1); half2.leftMargin = dp(6);
        stats.addView(weightCard, half2);
        add(parent, stats, 12);
        add(parent, text("디자인 체험용 숫자입니다. 실제 건강 기록이 아닙니다.", 11, MUTED, false), 18);
    }

    private void flow(LinearLayout parent) {
        section(parent, "나의 기록", "＋ 기록", () -> recordSheet(state.selectedDay));
        add(parent, text("하루의 숫자보다,\n쌓여가는 방향을 봐요.", 17, MUTED, false), 2);
        LinearLayout periods = row();
        for (int days : new int[]{7, 30}) {
            MaterialButton button = state.period == days ? primary(days + "일", () -> changePeriod(days))
                    : secondary(days + "일", () -> changePeriod(days));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            if (days == 7) p.rightMargin = dp(6); else p.leftMargin = dp(6);
            periods.addView(button, p);
        }
        add(parent, periods, 22);
        LinearLayout trend = card(WHITE);
        trend.addView(text("체중의 변화", 14, MUTED, true));
        Double latest = state.journal.latestWeight(state.today);
        add(trend, text(latest == null ? "아직 기록이 없어요" : format(latest) + " kg", 32, INK, true), 10);
        double[] values = new double[state.period];
        Arrays.fill(values, Double.NaN);
        int recorded = 0;
        for (int i = 0; i < values.length; i++) {
            LocalDate day = state.today.minusDays(values.length - i - 1L);
            for (Entry e : state.journal.entries(day)) if (e.type == Type.WEIGHT) values[i] = e.number;
            if (Double.isFinite(values[i])) recorded++;
        }
        TrendView plot = new TrendView(this);
        plot.setValues(values);
        trend.addView(plot, new LinearLayout.LayoutParams(-1, dp(135)));
        LinearLayout dates = row();
        dates.addView(text(state.today.minusDays(state.period - 1L).format(DateTimeFormatter.ofPattern("M.d")), 11, MUTED, false), weight());
        dates.addView(text("오늘", 11, MUTED, false));
        trend.addView(dates);
        if (recorded > 0) {
            double min = Arrays.stream(values).filter(Double::isFinite).min().orElse(0);
            double max = Arrays.stream(values).filter(Double::isFinite).max().orElse(0);
            add(trend, text("표시 범위 " + format(min) + "–" + format(max) + " kg", 11, MUTED, false), 10);
        }
        add(trend, text("예시 기록 " + recorded + "/" + state.period + "일 · 빈 날짜는 연결하지 않아요.", 12, MUTED, false), 14);
        add(parent, trend, 18);
        section(parent, "하루 돌아보기", "날짜 선택", this::pickDay);
        LinearLayout days = row();
        String[] weekday = {"월", "화", "수", "목", "금", "토", "일"};
        for (int i = 6; i >= 0; i--) {
            LocalDate day = state.today.minusDays(i);
            boolean selected = day.equals(state.selectedDay);
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, dp(9), 0, dp(9));
            cell.setBackground(round(selected ? BLUE : BG, 18, 0));
            TextView weekdayLabel = text(weekday[day.getDayOfWeek().getValue() - 1], 11, selected ? WHITE : MUTED, false);
            weekdayLabel.setGravity(Gravity.CENTER);
            cell.addView(weekdayLabel);
            TextView dayNumber = text(String.valueOf(day.getDayOfMonth()), 16, selected ? WHITE : INK, true);
            dayNumber.setGravity(Gravity.CENTER);
            add(cell, dayNumber, 7);
            cell.setMinimumHeight(dp(64));
            click(cell, day.format(DAY) + (selected ? ", 선택됨" : ""), () -> { state.selectedDay = day; refreshAtCurrentPosition(); });
            days.addView(cell, new LinearLayout.LayoutParams(dp(48), -2, 1));
        }
        HorizontalScrollView dayStrip = new HorizontalScrollView(this);
        dayStrip.setFillViewport(true);
        dayStrip.setHorizontalScrollBarEnabled(false);
        dayStrip.addView(days, new HorizontalScrollView.LayoutParams(-2, -2));
        add(parent, dayStrip, 8);
        add(parent, text(state.selectedDay.format(DAY), 13, MUTED, true), 18);
        List<Entry> entries = state.journal.entries(state.selectedDay);
        if (entries.isEmpty()) {
            LinearLayout empty = card(WHITE);
            empty.addView(text("비어 있는 날도 괜찮아요.", 18, INK, true));
            add(empty, text("기록이 없다는 뜻이지, 아무것도 하지 않았다는 뜻은 아니에요.", 14, MUTED, false), 10);
            add(empty, secondary("이 날의 예시 기록 추가", () -> recordSheet(state.selectedDay)), 14);
            add(parent, empty, 12);
        } else for (Entry e : entries) add(parent, journalRow(e), 10);
    }

    private void coach(LinearLayout parent) {
        section(parent, "나를 이해하는 코치", "＋ 기록", () -> recordSheet(state.today));
        add(parent, text("더 많은 숫자 대신,\n지금 필요한 이야기.", 19, MUTED, false), 4);
        LinearLayout briefing = card(PEACH);
        LinearLayout kicker = row();
        kicker.addView(text("WEEKLY NOTE", 11, INK, true), weight());
        kicker.addView(new IconView(this, "sun", INK), square(24));
        briefing.addView(kicker);
        add(briefing, text("기록하는 만큼,\n나를 더 잘 알게 돼요.", 26, INK, true), 20);
        add(briefing, text("식사와 활동의 연결을 살펴보고\n부담 없는 다음 행동을 골라보세요.", 15, INK, false), 14);
        add(briefing, secondary("예시 리뷰 읽기", () -> coachAnswer(false)), 22);
        add(parent, briefing, 24);
        add(parent, text("어떤 이야기가 필요하세요?", 19, INK, true), 30);
        add(parent, question("meal", "내 식사 기록 살펴보기", "오늘 기록한 식사를 함께 정리해요", () -> coachAnswer(false)), 14);
        add(parent, question("activity", "가벼운 움직임 시작하기", "부담 없는 계획부터 만들어봐요", () -> coachAnswer(true)), 12);
        LinearLayout trust = card(WHITE);
        trust.addView(text("AI의 답변에도 근거가 필요하니까.", 16, INK, true));
        add(trust, text("실제 서비스에서는 참조한 기록 기간과 출처를 함께 표시합니다. 기록이 부족하면 부족하다고 알려드려요.", 14, MUTED, false), 10);
        add(parent, trust, 22);
        add(parent, text("현재는 로컬 예시 답변입니다. AI 호출·진단·상담 기능은 연결되지 않았어요.", 12, MUTED, false), 18);
    }

    private void coachAnswer(boolean activity) {
        LinearLayout content = sheet(activity ? "작게 시작하는 움직임" : "오늘의 기록 노트");
        content.addView(text("로컬 예시 답변 · AI가 생성한 내용이 아닙니다", 12, BLUE, true));
        int calories = state.journal.getCalories(state.today);
        int minutes = state.journal.getActivityMinutes(state.today);
        add(content, text(activity ? "산책도 좋은 시작이에요." : "남겨둔 기록부터 살펴볼게요.", 25, INK, true), 20);
        add(content, text(activity
                ? "편한 시간에 짧게 걸어보는 계획은 어떨까요? 현재 예시 기록에는 활동 " + minutes + "분이 있어요. 쉬는 날을 선택해도 괜찮아요."
                : "오늘 예시 식사 기록의 합계는 " + calories + " kcal예요. 기록하지 않은 식사는 알 수 없으므로, 이것을 하루 전체 섭취량이나 건강 점수로 판단하지 않아요.", 16, INK, false), 16);
        add(content, text("참조 범위  ·  " + state.today.format(DAY) + "\n데이터  ·  이 기기의 미리보기 기록", 13, MUTED, false), 22);
        showSheet(content);
    }

    private LinearLayout journalRow(Entry e) {
        LinearLayout row = row();
        row.setPadding(dp(16), dp(16), dp(16), dp(16));
        row.setBackground(round(WHITE, 20, 0));
        IconView icon = new IconView(this, icon(e.type), BLUE);
        row.addView(icon, square(26));
        LinearLayout copy = column();
        copy.setPadding(dp(14), 0, dp(8), 0);
        copy.addView(text(e.label, 15, INK, true));
        add(copy, text(e.detail, 13, MUTED, false), 5);
        row.addView(copy, weight());
        row.addView(new IconView(this, "arrow", MUTED), square(20));
        click(row, e.label + ", " + e.detail + ", 기록 상세", () -> entryDetails(e));
        return row;
    }

    private void entryDetails(Entry e) {
        new MaterialAlertDialogBuilder(this).setTitle(e.label)
                .setMessage(e.date.format(DAY) + "\n" + e.detail + "\n\n미리보기 전용 기록입니다.")
                .setPositiveButton("확인", null)
                .setNeutralButton("예시 기록 삭제", (dialog, which) -> new MaterialAlertDialogBuilder(this)
                        .setTitle("이 예시 기록을 삭제할까요?")
                        .setMessage("실제 서버에는 영향이 없으며, 미리보기 초기화로 복원할 수 있어요.")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("삭제", (d, w) -> { state.journal.remove(e.id); refreshAtCurrentPosition(); }).show())
                .show();
    }

    private void recordSheet(LocalDate date) {
        LinearLayout content = sheet("무엇을 남길까요?");
        content.addView(text(date.format(DAY) + " · 이 기기에만 임시 반영됩니다", 13, MUTED, false));
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        add(content, question("meal", "식사", "먹은 것과 양을 간단히", () -> { dialog.dismiss(); recordForm(Type.MEAL, date); }), 22);
        add(content, question("activity", "활동", "걸은 시간부터 운동까지", () -> { dialog.dismiss(); recordForm(Type.ACTIVITY, date); }), 12);
        add(content, question("weight", "체중", "나의 속도로 쌓아가는 변화", () -> { dialog.dismiss(); recordForm(Type.WEIGHT, date); }), 12);
        configureSheet(dialog, content);
    }

    private void recordForm(Type type, LocalDate date) {
        LinearLayout form = column();
        form.setPadding(dp(24), dp(8), dp(24), dp(8));
        form.addView(text("디자인 체험용 입력 · 실제 서버에는 저장하지 않아요", 12, BLUE, true));
        add(form, text(date.format(DAY), 14, MUTED, true), 16);
        EditText name = field(type == Type.MEAL ? "음식 이름" : type == Type.ACTIVITY ? "활동 이름" : "기록 이름", false);
        if (type == Type.WEIGHT) name.setText("체중");
        name.setId(View.generateViewId());
        TextView nameLabel = text("이름", 13, INK, true);
        nameLabel.setLabelFor(name.getId());
        add(form, nameLabel, 18);
        add(form, name, 6);
        EditText amount = field(type == Type.MEAL ? "예: 450" : type == Type.ACTIVITY ? "예: 20" : "예: 71.5", true);
        amount.setId(View.generateViewId());
        String unitLabel = type == Type.MEAL ? "칼로리 (kcal)" : type == Type.ACTIVITY ? "활동 시간 (분)" : "체중 (kg)";
        TextView amountLabel = text(unitLabel, 13, INK, true);
        amountLabel.setLabelFor(amount.getId());
        amount.setContentDescription(unitLabel);
        add(form, amountLabel, 18);
        add(form, amount, 6);
        if (type == Type.MEAL) add(form, text("실제 구현에서는 최근 음식·검색·사진 분석 후 분량을 확인하는 흐름으로 바뀝니다.", 12, MUTED, false), 14);
        ScrollView container = new ScrollView(this); container.addView(form);
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(type == Type.MEAL ? "식사 남기기" : type == Type.ACTIVITY ? "활동 남기기" : "체중 남기기")
                .setView(container).setNegativeButton("취소", null).setPositiveButton("예시 기록 추가", null).create();
        dialog.setOnShowListener(unused -> dialog.getButton(-1).setOnClickListener(view -> {
            String label = name.getText().toString().trim();
            if (label.isEmpty()) { name.setError("이름을 입력해주세요."); name.requestFocus(); return; }
            double number;
            try { number = Double.parseDouble(amount.getText().toString()); }
            catch (NumberFormatException failure) { amount.setError("숫자를 입력해주세요."); return; }
            try { state.journal.add(type, label, number, date); }
            catch (IllegalArgumentException failure) { amount.setError(failure.getMessage()); amount.requestFocus(); return; }
            dialog.dismiss();
            state.selectedDay = date;
            refreshAtCurrentPosition();
            Snackbar.make(root, "예시 기록에 반영했어요. 서버에는 저장하지 않았습니다.", Snackbar.LENGTH_LONG).show();
        }));
        dialog.show();
    }

    private void pickDay() {
        LocalDate day = state.selectedDay;
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            state.selectedDay = LocalDate.of(year, month + 1, dayOfMonth); refreshAtCurrentPosition();
        }, day.getYear(), day.getMonthValue() - 1, day.getDayOfMonth());
        picker.getDatePicker().setMaxDate(System.currentTimeMillis());
        picker.show();
    }

    private void profile() {
        LinearLayout content = sheet("나의 공간");
        content.addView(text("morrow · 독립 디자인 미리보기", 16, INK, true));
        add(content, text("기존 앱과 계정, 서버 데이터를 공유하지 않아요.\n예시 입력은 프로세스 종료 시 초기화됩니다.", 14, MUTED, false), 14);
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        add(content, secondary("첫 시작 화면 다시 보기", () -> { dialog.dismiss(); showIntro(0); }), 24);
        add(content, secondary("예시 기록 초기화", () -> {
            dialog.dismiss(); state.journal.resetDemo();
            Arrays.fill(state.scroll, 0); state.selectedDay = state.today; render();
            Snackbar.make(root, "처음의 예시 기록으로 돌아왔어요.", Snackbar.LENGTH_SHORT).show();
        }), 10);
        add(content, secondary("내 계정으로 실제 기록 시작하기", () -> {
            dialog.dismiss(); startActivity(new android.content.Intent(this, AuthActivity.class)); finish();
        }), 18);
        add(content, text("예시 기록은 내 계정으로 옮겨지지 않습니다.\n이름 ‘morrow’는 작업용 가칭입니다.", 13, MUTED, false), 24);
        configureSheet(dialog, content);
    }

    private void changePeriod(int days) { state.period = days; refreshAtCurrentPosition(); }
    private void refreshAtCurrentPosition() { state.scroll[state.tab] = scroll.getScrollY(); render(); }

    private void buildNavigation() {
        nav.removeAllViews();
        String[] labels = {"오늘", "기록", "코치"};
        String[] icons = {"sun", "trend", "chat"};
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            boolean active = state.tab == i;
            LinearLayout item = column(); item.setGravity(Gravity.CENTER);
            item.setPadding(dp(8), dp(7), dp(8), dp(5));
            FrameLayout bubble = new FrameLayout(this);
            bubble.setBackground(round(active ? SOFT : WHITE, 18, 0));
            FrameLayout.LayoutParams iconParams = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER);
            bubble.addView(new IconView(this, icons[i], active ? BLUE : MUTED), iconParams);
            item.addView(bubble, new LinearLayout.LayoutParams(dp(58), dp(32)));
            TextView label = text(labels[i], 12, active ? BLUE : MUTED, active);
            label.setGravity(Gravity.CENTER);
            add(item, label, 4);
            item.setSelected(active);
            click(item, labels[i] + (active ? ", 선택됨" : " 탭"), () -> switchTab(tab));
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private LinearLayout question(String icon, String title, String subtitle, Runnable action) {
        LinearLayout row = row(); row.setPadding(dp(18), dp(18), dp(16), dp(18));
        row.setBackground(round(WHITE, 22, LINE));
        row.addView(new IconView(this, icon, BLUE), square(26));
        LinearLayout copy = column(); copy.setPadding(dp(14), 0, dp(8), 0);
        copy.addView(text(title, 16, INK, true)); add(copy, text(subtitle, 12, MUTED, false), 6);
        row.addView(copy, weight()); row.addView(new IconView(this, "arrow", MUTED), square(20));
        click(row, title + ", " + subtitle, action); return row;
    }

    private LinearLayout metric(String icon, String label, String value, String hint, Runnable action) {
        LinearLayout card = card(WHITE);
        LinearLayout head = row(); head.addView(new IconView(this, icon, BLUE), square(20));
        TextView title = text("  " + label, 13, MUTED, true); head.addView(title);
        card.addView(head); add(card, text(value, 23, INK, true), 12); add(card, text(hint, 11, MUTED, false), 7);
        click(card, label + ", " + value + ", 기록 추가", action); return card;
    }

    private void section(LinearLayout parent, String title, String action, Runnable onClick) {
        LinearLayout row = row(); row.addView(text(title, 22, INK, true), weight());
        TextView link = text(action, 12, BLUE, true); link.setMinHeight(dp(48)); link.setGravity(Gravity.CENTER);
        link.setPadding(dp(8), 0, 0, 0); click(link, action, onClick); row.addView(link);
        add(parent, row, 24);
    }

    private LinearLayout sheet(String title) {
        LinearLayout content = column(); content.setPadding(dp(24), dp(14), dp(24), dp(28));
        content.setBackground(round(BG, 28, 0));
        View handle = new View(this); handle.setBackground(round(LINE, 2, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(36), dp(4)); hp.gravity = Gravity.CENTER; hp.bottomMargin = dp(24);
        content.addView(handle, hp);
        TextView heading = text(title, 26, INK, true); ViewCompat.setAccessibilityHeading(heading, true);
        content.addView(heading); space(content, 16); return content;
    }

    private void showSheet(LinearLayout content) { configureSheet(new BottomSheetDialog(this), content); }
    private void configureSheet(BottomSheetDialog dialog, LinearLayout content) {
        ScrollView body = new ScrollView(this); body.addView(content);
        dialog.setContentView(body);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }

    private EditText field(String hint, boolean numeric) {
        EditText input = new EditText(this);
        input.setHint(hint); input.setTextSize(17); input.setTextColor(INK); input.setHintTextColor(MUTED);
        input.setSingleLine(true); input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(round(WHITE, 12, LINE)); input.setMinimumHeight(dp(54));
        input.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL : InputType.TYPE_CLASS_TEXT);
        input.setContentDescription(hint);
        return input;
    }

    private MaterialButton primary(String title, Runnable action) { return button(title, BLUE, WHITE, 0, action); }
    private MaterialButton secondary(String title, Runnable action) { return button(title, WHITE, INK, LINE, action); }
    private MaterialButton button(String title, int background, int foreground, int stroke, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(title); button.setAllCaps(false); button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(foreground); button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(background));
        button.setCornerRadius(dp(18)); button.setMinimumHeight(dp(54));
        button.setPadding(dp(14), dp(10), dp(14), dp(10)); button.setInsetTop(0); button.setInsetBottom(0);
        button.setElevation(0); button.setStateListAnimator(null);
        if (stroke != 0) { button.setStrokeWidth(dp(1)); button.setStrokeColor(android.content.res.ColorStateList.valueOf(stroke)); }
        button.setOnClickListener(v -> action.run()); return button;
    }

    private View iconButton(String icon, String description, Runnable action) {
        FrameLayout button = new FrameLayout(this); button.setBackground(round(WHITE, 24, LINE));
        button.addView(new IconView(this, icon, INK), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        click(button, description, action); return button;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView text = new TextView(this); text.setText(value); text.setTextColor(color); text.setTextSize(size);
        text.setFontFeatureSettings("tnum");
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        text.setIncludeFontPadding(false); text.setLineSpacing(dp(size >= 24 ? 5 : 3), 1f); return text;
    }
    private LinearLayout column() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view; }
    private LinearLayout row() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.HORIZONTAL); view.setGravity(Gravity.CENTER_VERTICAL); return view; }
    private LinearLayout card(int color) { LinearLayout view = column(); view.setPadding(dp(20), dp(20), dp(20), dp(20)); view.setBackground(round(color, 24, 0)); return view; }
    private GradientDrawable round(int color, int radius, int stroke) { GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); if (stroke != 0) d.setStroke(dp(1), stroke); return d; }
    private void add(LinearLayout parent, View child, int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(top); parent.addView(child, p); }
    private void space(LinearLayout parent, int height) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private LinearLayout.LayoutParams square(int size) { return new LinearLayout.LayoutParams(dp(size), dp(size)); }
    private void click(View view, String description, Runnable action) {
        view.setClickable(true); view.setFocusable(true); view.setContentDescription(description);
        view.setOnClickListener(v -> action.run());
        ViewCompat.setScreenReaderFocusable(view, true);
    }
    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static String format(double value) { return String.format(Locale.KOREA, "%.1f", value); }
    private static String icon(Type type) { return type == Type.MEAL ? "meal" : type == Type.ACTIVITY ? "activity" : "weight"; }

    @Override protected void onSaveInstanceState(@NonNull Bundle stateBundle) {
        stateBundle.putInt("tab", state.tab); stateBundle.putInt("period", state.period);
        stateBundle.putInt("introPage", introPage); stateBundle.putString("intention", state.intention);
        stateBundle.putString("selectedDay", state.selectedDay.toString());
        if (scroll != null && introPage == -1) state.scroll[state.tab] = scroll.getScrollY();
        super.onSaveInstanceState(stateBundle);
    }
}
