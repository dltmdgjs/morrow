package com.daniel.health.morrow;

import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import com.daniel.health.morrow.ui.LoadingDotsView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.IconView;
import com.daniel.health.morrow.ui.ChoiceSheet;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.time.LocalDate;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Creates or edits the authenticated member's actual server profile. */
public final class ProfileActivity extends AppCompatActivity {
    public static final String EXTRA_EDIT_MODE = "edit_mode";
    private static final String[] GENDERS = {"MALE", "FEMALE", "OTHER"};
    private static final String[] GENDER_LABELS = {"남성", "여성", "기타"};
    private static final String[] ACTIVITIES = {"", "SEDENTARY", "LIGHT", "MODERATE", "ACTIVE", "VERY_ACTIVE"};
    private static final String[] ACTIVITY_LABELS = {"활동 수준을 선택해주세요", "적음 · 주로 앉아서 생활", "가벼움 · 가벼운 활동 위주", "보통 · 규칙적인 활동", "활동적 · 활동량이 많은 편", "매우 활동적 · 높은 활동량"};
    private static final String[] FIELD_KEYS = {"name", "age", "height", "currentWeight", "goalWeight", "dailyCalorieGoal"};
    private ProfileState state;
    private DesignUi.Screen screen;
    private final DesignUi.Field[] fields = new DesignUi.Field[6];
    private SegmentControl gender, professionalGuidance;
    private ActionButton activity;
    private ToggleRow updateWeight;
    private TextView weightNotice;
    private TextView genderError, activityError, guidanceError, error, progressLabel;
    private LoadingDotsView progress;
    private ActionButton save, retry, revise, manualEntry;
    private boolean editMode, navigating, syncing, builtReview, builtManual;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        editMode = getIntent().getBooleanExtra(EXTRA_EDIT_MODE, false);
        state = new ViewModelProvider(this).get(ProfileState.class);
        build();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
        state.changes.observe(this, ignored -> render());
        state.start();
        if (savedInstanceState != null) {
            int scrollY = savedInstanceState.getInt("scrollY");
            screen.scroll.post(() -> screen.scroll.scrollTo(0, scrollY));
        }
    }

    private void build() {
        builtReview = !editMode && state.review;
        builtManual = !editMode && state.manualGoals;
        screen = screen(this);
        LinearLayout content = screen.content;
        LinearLayout header = row(this);
        LinearLayout back = row(this); back.setGravity(Gravity.CENTER);
        back.addView(new IconView(this, "back", INK), new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));
        back.setContentDescription(builtReview ? "입력 정보 수정" : editMode ? "수정 화면 나가기" : "건강 프로필 설정 나가기");
        back.setFocusable(true); back.setOnClickListener(view -> leave());
        header.addView(back, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        TextView brand = text(this, "morrow", 24, INK, true);
        brand.setLetterSpacing(-.055f); header.addView(brand);
        content.addView(header);
        add(content, text(this, editMode ? "건강 정보" : builtReview ? "2/2 · 목표 확인" : builtManual ? "전문가 목표 · 직접 입력" : "1/2 · 정보 입력", 11, BLUE, true), 20);
        if (builtReview) { buildReview(content); return; }
        buildForm(content);
    }

    private void buildForm(LinearLayout content) {
        TextView heading = text(this, editMode ? "건강 정보 수정" : builtManual ? "전문가와 정한 목표 입력" : "건강 정보", 28, INK, true);
        ViewCompat.setAccessibilityHeading(heading, true); add(content, heading, 12);
        add(content, text(this, editMode
                ? "목표와 기록 관리에 사용할 정보를 입력하세요.\n저장 후에도 수정할 수 있습니다."
                : builtManual
                ? "자동 계산 결과가 아닙니다. 의료진 또는 영양 전문가와 정한 하루 목표 칼로리를 입력하세요."
                : "입력한 정보로 하루 열량과 영양소 목표를 계산합니다.\n계산 결과를 확인한 뒤 저장할 수 있어요.", 14, MUTED, false), 10);

        fields[0] = field(this, "이름", "사용할 이름", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        fields[0].input.setAutofillHints(View.AUTOFILL_HINT_NAME);
        add(content, fields[0].layout, 28);
        TextView genderLabel = text(this, "성별", 14, INK, true); add(content, genderLabel, 24);
        gender = segmented(this, GENDER_LABELS, Arrays.asList(GENDERS).indexOf(state.gender), selected -> {
            if (syncing) return;
            state.gender = GENDERS[selected]; state.inputChanged(); state.fieldErrors.remove("gender"); genderError.setVisibility(View.GONE);
        });
        gender.setId(View.generateViewId()); genderLabel.setLabelFor(gender.getId());
        add(content, gender, 10);
        genderError = errorText(); add(content, genderError, 6);

        fields[1] = field(this, "나이 (세)", "1~150", InputType.TYPE_CLASS_NUMBER);
        fields[2] = field(this, "키 (cm)", "예: 170", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fields[3] = field(this, "현재 체중 (kg)", "예: 65.5", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fields[4] = field(this, "목표 체중 (kg)", "직접 정한 목표", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        fields[5] = field(this, "하루 목표 칼로리 (kcal)", "직접 정한 목표", InputType.TYPE_CLASS_NUMBER);
        for (int i = 1; i < fields.length; i++) {
            if (i == 3) {
                updateWeight = toggle(this, "오늘 체중도 함께 기록하기", state.updateWeight, checked -> { state.updateWeight = checked; render(); });
                add(content, updateWeight, 18);
            }
            add(content, fields[i].layout, 18);
        }
        for (int i = 0; i < fields.length; i++) {
            final int index = i;
            fields[i].input.setText(state.values[i]);
            AuthActivity.watch(fields[i], value -> {
                if (syncing) return;
                state.values[index] = value; state.inputChanged(); state.fieldErrors.remove(FIELD_KEYS[index]);
            });
        }

        TextView activityLabel = text(this, "평소 활동 수준", 14, INK, true); add(content, activityLabel, 24);
        activity = button(this, ACTIVITY_LABELS[0], false, () -> ChoiceSheet.show(this, "평소 활동 수준", "가장 가까운 항목을 선택하세요.",
                Arrays.copyOfRange(ACTIVITY_LABELS, 1, ACTIVITY_LABELS.length), Arrays.asList(ACTIVITIES).indexOf(state.activity) - 1, selected -> {
                    state.activity = ACTIVITIES[selected + 1]; state.inputChanged(); state.fieldErrors.remove("activityLevel"); activityError.setVisibility(View.GONE); render();
                }));
        activity.setId(View.generateViewId()); activityLabel.setLabelFor(activity.getId()); activity.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        add(content, activity, 10);
        activityError = errorText(); add(content, activityError, 6);

        if (!editMode) {
            TextView guidanceLabel = text(this, "임신·수유 중이거나 별도의 식사 관리가 필요한가요?", 14, INK, true);
            add(content, guidanceLabel, 24);
            add(content, text(this, "의료진이 정한 치료식·섭식장애 치료·원인 불명의 급격한 체중 변화 등", 12, MUTED, false), 8);
            professionalGuidance = segmented(this, new String[]{"해당 없음", "해당함"},
                    state.professionalGuidanceRequired == null ? -1 : state.professionalGuidanceRequired ? 1 : 0, selected -> {
                if (syncing) return;
                state.professionalGuidanceRequired = selected == 1; state.inputChanged();
                state.fieldErrors.remove("professionalGuidanceRequired"); guidanceError.setVisibility(View.GONE);
            });
            professionalGuidance.setId(View.generateViewId()); guidanceLabel.setLabelFor(professionalGuidance.getId());
            add(content, professionalGuidance, 10);
            guidanceError = errorText(); add(content, guidanceError, 6);
            add(content, text(this, "자동 계산 대상이 아니면 전문가와 정한 목표를 안내합니다.", 12, MUTED, false), 10);
        }
        weightNotice = text(this, "", 13, INK, false);
        weightNotice.setPadding(dp(this, 18), dp(this, 18), dp(this, 18), dp(this, 18));
        weightNotice.setBackground(round(this, SOFT, 18, 0)); add(content, weightNotice, 24);
        addFeedback(content);
        save = button(this, editMode ? "수정 내용 저장" : builtManual ? "입력한 목표로 시작하기" : "목표 확인", true, this::saveProfile);
        add(content, save, 18);
        retry = button(this, "프로필 다시 불러오기", false, () -> {
            if (state.loaded) saveProfile(); else state.load();
        }); add(content, retry, 10);
        if (builtManual) add(content, button(this, "자동 목표로 돌아가기", false, () -> state.editInformation(false)), 8);
        add(content, text(this, "목표는 건강 상태와 실제 기록에 따라 조정이 필요할 수 있어요.\n이 앱은 진단·치료를 대신하지 않습니다.", 12, MUTED, false), 18);
    }

    private void addFeedback(LinearLayout content) {
        error = errorText(); add(content, error, 18);
        LinearLayout loading = row(this);
        progress = new LoadingDotsView(this); loading.addView(progress, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));
        progressLabel = text(this, "", 14, MUTED, false); progressLabel.setPadding(dp(this, 12), 0, 0, 0);
        loading.addView(progressLabel); add(content, loading, 8);
    }

    private void buildReview(LinearLayout content) {
        JsonObject preview = state.preview;
        boolean eligible = ProfileState.eligible(preview) && ProfileState.validGoals(preview);
        TextView heading = text(this, eligible ? "하루 목표" : "목표 계산 안내", 28, INK, true);
        ViewCompat.setAccessibilityHeading(heading, true); add(content, heading, 12);
        if (eligible) {
            String mode = ProfileState.value(preview, "mode");
            add(content, text(this, "LOSE".equals(mode) ? "감량 목표" : "GAIN".equals(mode) ? "증량 목표" : "체중 유지 목표", 14, MUTED, false), 10);
            LinearLayout calories = column(this);
            calories.setPadding(dp(this, 20), dp(this, 20), dp(this, 20), dp(this, 20));
            calories.setBackground(round(this, SOFT, 18, 0));
            String calorieText = String.format(Locale.KOREA, "%,.0f", ProfileState.number(preview, "dailyCalorieGoal"));
            TextView amount = text(this, calorieText, 36, BLUE, true);
            amount.setContentDescription("하루 목표 " + calorieText + " kcal");
            calories.addView(amount); add(calories, text(this, "kcal / 하루", 14, BLUE, false), 4);
            add(content, calories, 22);
            LinearLayout nutrients = row(this);
            nutrient(nutrients, "탄수화물", ProfileState.number(preview, "dailyCarbohydrateGoalGrams"), false);
            nutrient(nutrients, "단백질", ProfileState.number(preview, "dailyProteinGoalGrams"), true);
            nutrient(nutrients, "지방", ProfileState.number(preview, "dailyFatGoalGrams"), true);
            add(content, nutrients, 12);
            LinearLayout target = column(this);
            target.setPadding(dp(this, 18), dp(this, 18), dp(this, 18), dp(this, 18));
            target.setBackground(round(this, WHITE, 18, LINE));
            target.addView(text(this, "목표 체중", 13, MUTED, false));
            add(target, text(this, decimal(ProfileState.number(state.previewProfile, "goalWeight")) + " kg", 24, INK, true), 6);
            add(target, text(this, "예상 기간", 13, MUTED, false), 18);
            add(target, text(this, periodText(preview), 18, INK, true), 6);
            String periodNote = "MAINTAIN".equals(mode) || "MAINTAIN".equals(ProfileState.value(preview, "periodStatus"))
                    ? "체중 유지에는 도달 기간을 정하지 않습니다."
                    : "ESTIMATED".equals(ProfileState.value(preview, "periodStatus"))
                    ? "두 계산 가정으로 추정한 계획용 범위입니다. 실제 기간은 달라질 수 있습니다."
                    : "현재 계획으로는 기간을 계산하기 어렵습니다. 기록을 쌓은 뒤 목표를 다시 확인하세요.";
            add(target, text(this, periodNote, 12, MUTED, false), 8);
            add(content, target, 16);
            add(content, text(this, "2~4주간 기록한 뒤 목표를 다시 확인하세요.", 13, MUTED, false), 16);
        } else {
            LinearLayout notice = column(this);
            notice.setPadding(dp(this, 18), dp(this, 18), dp(this, 18), dp(this, 18));
            notice.setBackground(round(this, SOFT, 18, 0));
            String message = ProfileState.value(preview, "message");
            notice.addView(text(this, message.isEmpty() ? "입력한 정보로는 자동 목표를 제공할 수 없어요. 전문가와 상의해 목표를 정해주세요." : message, 15, INK, false));
            add(content, notice, 22);
            add(content, text(this, "자동 계산 숫자는 표시하거나 저장하지 않습니다.\n의료진 또는 영양 전문가와 목표를 정한 뒤 직접 입력할 수 있어요.", 13, MUTED, false), 14);
        }
        add(content, button(this, "계산 기준 자세히", false, this::showCalculationDetails), 12);
        addFeedback(content);
        save = button(this, "이 목표로 시작하기", true, state::saveAutomatic);
        save.setVisibility(eligible ? View.VISIBLE : View.GONE); add(content, save, 18);
        manualEntry = button(this, "전문가와 정한 목표 입력", true, state::useManualGoals);
        manualEntry.setVisibility(eligible ? View.GONE : View.VISIBLE); add(content, manualEntry, eligible ? 0 : 18);
        revise = button(this, "정보 수정", false, () -> state.editInformation(false)); add(content, revise, 8);
    }

    private void nutrient(LinearLayout parent, String label, double grams, boolean margin) {
        LinearLayout card = column(this);
        card.setPadding(dp(this, 12), dp(this, 16), dp(this, 12), dp(this, 16));
        card.setBackground(round(this, WHITE, 16, LINE));
        card.addView(text(this, label, 12, MUTED, false));
        add(card, text(this, decimal(grams), 21, INK, true), 8);
        add(card, text(this, "g / 하루", 11, MUTED, false), 4);
        card.setContentDescription(label + " 하루 목표 " + decimal(grams) + " g");
        ViewCompat.setScreenReaderFocusable(card, true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        if (margin) params.leftMargin = dp(this, 8);
        parent.addView(card, params);
    }

    private void showCalculationDetails() {
        StringBuilder details = new StringBuilder("입력한 성별·나이·키·체중·활동 수준과 목표 체중을 바탕으로 서버에서 계산합니다. 개인의 대사량이나 질환에 따른 처방이 아니며, 결과는 추정치입니다.\n\n자동 목표는 성인 남성·여성을 대상으로 합니다. 미성년자, 기타 성별, 임신·수유 또는 별도의 식사 관리가 필요한 경우에는 전문가와 정한 목표를 사용하세요.");
        double maintenance = ProfileState.number(state.preview, "maintenanceCalories");
        if (ProfileState.eligible(state.preview) && ProfileState.validGoals(state.preview) && Double.isFinite(maintenance) && maintenance > 0)
            details.append("\n\n추정 유지 열량: ").append(String.format(Locale.KOREA, "%,.0f kcal / 하루", maintenance));
        JsonElement notes = state.preview == null ? null : state.preview.get("notes");
        if (notes != null && notes.isJsonArray()) for (JsonElement note : notes.getAsJsonArray()) {
            if (note.isJsonPrimitive() && note.getAsJsonPrimitive().isString() && !note.getAsString().trim().isEmpty())
                details.append("\n\n• ").append(note.getAsString().trim());
        }
        ConfirmSheet.info(this, "계산 기준과 참고사항", details.toString(), "확인");
    }

    private static String decimal(double value) {
        return value == Math.rint(value) ? String.format(Locale.KOREA, "%,.0f", value) : String.format(Locale.KOREA, "%,.1f", value);
    }

    static String periodText(JsonObject preview) {
        String mode = ProfileState.value(preview, "mode");
        if ("MAINTAIN".equals(mode)) return "체중 유지";
        double min = ProfileState.number(preview, "estimatedWeeksMin"), max = ProfileState.number(preview, "estimatedWeeksMax");
        if ("ESTIMATED".equals(ProfileState.value(preview, "periodStatus"))
                && Double.isFinite(min) && Double.isFinite(max) && min >= 1 && max >= min
                && min == Math.rint(min) && max == Math.rint(max)) {
            return min == max ? String.format(Locale.KOREA, "약 %.0f주", min) : String.format(Locale.KOREA, "약 %.0f~%.0f주", min, max);
        }
        return "기록 후 다시 확인";
    }

    private TextView errorText() {
        TextView view = text(this, "", 13, 0xFFAC3131, false);
        ViewCompat.setAccessibilityLiveRegion(view, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        view.setVisibility(View.GONE); return view;
    }

    private void render() {
        if (navigating) return;
        if (state.authRequired) {
            navigating = true;
            Intent intent = new Intent(this, AuthActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent); finish(); return;
        } else if (state.saved) {
            navigating = true; state.saved = false;
            Toast.makeText(this, "건강 프로필을 저장했어요.", Toast.LENGTH_SHORT).show();
            if (editMode) { setResult(RESULT_OK); finish(); }
            else { startActivity(new Intent(this, LiveActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)); finish(); }
            return;
        }
        if (builtReview != (!editMode && state.review) || builtManual != (!editMode && state.manualGoals)) build();
        boolean busy = state.loading || state.saving || state.previewing;
        boolean editable = state.loaded && !busy;
        if (builtReview) {
            save.setEnabled(editable && ProfileState.eligible(state.preview) && ProfileState.validGoals(state.preview));
            revise.setEnabled(!busy); manualEntry.setEnabled(!busy && state.preview != null && !ProfileState.eligible(state.preview));
        } else {
            boolean weightOptional = editMode && state.profileCompleted;
            syncing = true;
            for (int i = 0; i < fields.length; i++) {
                String current = fields[i].input.getText() == null ? "" : fields[i].input.getText().toString();
                if (!current.equals(state.values[i])) fields[i].input.setText(state.values[i]);
                fields[i].layout.setEnabled(editable);
                if (state.fieldErrors.containsKey(FIELD_KEYS[i])) fields[i].error(state.fieldErrors.get(FIELD_KEYS[i]));
            }
            fields[5].layout.setVisibility(editMode || builtManual ? View.VISIBLE : View.GONE);
            updateWeight.setVisibility(weightOptional ? View.VISIBLE : View.GONE);
            updateWeight.setEnabled(editable);
            if (updateWeight.isChecked() != state.updateWeight) updateWeight.setChecked(state.updateWeight);
            fields[3].layout.setEnabled(editable && (!weightOptional || state.updateWeight));
            fields[3].layout.setHint(weightOptional ? "오늘 체중 (kg) · 선택" : "현재 체중 (kg)");
            weightNotice.setText(weightOptional
                    ? "이름과 목표만 수정하면 체중 기록은 바뀌지 않아요. ‘오늘 체중도 함께 기록하기’를 선택한 경우에만 " + LocalDate.now() + " 체중을 저장하거나 수정합니다."
                    : "시작하기를 누르면 현재 체중이 " + LocalDate.now() + " 체중 기록으로 함께 저장돼요. ‘목표 확인’만으로는 입력한 정보가 저장되지 않습니다.");
            gender.setSelectedIndex(Arrays.asList(GENDERS).indexOf(state.gender)); gender.setEnabled(editable);
            int activityIndex = Math.max(0, Arrays.asList(ACTIVITIES).indexOf(state.activity));
            activity.setText(ACTIVITY_LABELS[activityIndex]);
            activity.setContentDescription("평소 활동 수준, " + ACTIVITY_LABELS[activityIndex]);
            activity.setEnabled(editable);
            if (!editMode) {
                professionalGuidance.setSelectedIndex(state.professionalGuidanceRequired == null ? -1 : state.professionalGuidanceRequired ? 1 : 0);
                professionalGuidance.setEnabled(editable);
                showFieldError(guidanceError, "professionalGuidanceRequired");
            }
            syncing = false;
            showFieldError(genderError, "gender"); showFieldError(activityError, "activityLevel");
            save.setEnabled(editable);
            retry.setEnabled(!busy);
            retry.setText(state.loaded ? "목표 다시 확인" : "프로필 다시 불러오기");
            retry.setVisibility(state.error != null && (!state.loaded || state.previewFailed) ? View.VISIBLE : View.GONE);
        }
        error.setText(state.error == null ? "" : state.error); error.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        progressLabel.setText(state.saving ? "프로필을 저장하고 있어요" : state.previewing ? "하루 목표를 계산하고 있어요" : "내 정보를 불러오고 있어요");
        progressLabel.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void showFieldError(TextView label, String key) {
        String message = state.fieldErrors.get(key);
        label.setText(message == null ? "" : message); label.setVisibility(message == null ? View.GONE : View.VISIBLE);
    }

    private void saveProfile() {
        if (!state.loaded || state.saving || state.loading || state.previewing) return;
        boolean manual = editMode || state.manualGoals;
        state.fieldErrors.clear();
        String[] errors = {
                AuthActivity.nameError(fields[0].value()),
                integerInRange(fields[1].value(), 1, 150) ? null : "나이는 1~150세의 정수로 입력해주세요.",
                decimalAtLeast(fields[2].value(), 1, true) ? null : "키는 1cm 이상의 숫자로 입력해주세요.",
                editMode && state.profileCompleted && !state.updateWeight || decimalAtLeast(fields[3].value(), 0, false) ? null : "현재 체중은 0보다 큰 숫자로 입력해주세요.",
                decimalAtLeast(fields[4].value(), 1, true) ? null : "목표 체중은 1kg 이상의 숫자로 입력해주세요.",
                !manual || integerInRange(fields[5].value(), 1, Integer.MAX_VALUE) ? null : "목표 칼로리는 0보다 큰 정수로 입력해주세요."
        };
        View firstInvalid = null;
        for (int i = 0; i < fields.length; i++) {
            fields[i].error(errors[i]);
            if (errors[i] != null) state.fieldErrors.put(FIELD_KEYS[i], errors[i]);
            if (errors[i] != null && firstInvalid == null) firstInvalid = fields[i].input;
        }
        boolean genderValid = Arrays.asList(GENDERS).contains(state.gender);
        genderError.setText("성별을 선택해주세요."); genderError.setVisibility(genderValid ? View.GONE : View.VISIBLE);
        if (!genderValid) state.fieldErrors.put("gender", "성별을 선택해주세요.");
        boolean activityValid = Arrays.asList(ACTIVITIES).indexOf(state.activity) > 0;
        activityError.setText("평소 활동 수준을 선택해주세요."); activityError.setVisibility(activityValid ? View.GONE : View.VISIBLE);
        if (!activityValid) state.fieldErrors.put("activityLevel", "평소 활동 수준을 선택해주세요.");
        if (firstInvalid == null && !genderValid) firstInvalid = gender.getChildAt(0);
        if (firstInvalid == null && !activityValid) firstInvalid = activity;
        if (!editMode && state.professionalGuidanceRequired == null) {
            state.fieldErrors.put("professionalGuidanceRequired", "해당 여부를 선택해주세요.");
            showFieldError(guidanceError, "professionalGuidanceRequired");
            if (firstInvalid == null) firstInvalid = professionalGuidance.getChildAt(0);
        }
        if (firstInvalid != null) {
            firstInvalid.requestFocus();
            firstInvalid.requestRectangleOnScreen(new android.graphics.Rect(0, 0, firstInvalid.getWidth(), firstInvalid.getHeight()), true);
            return;
        }
        View focused = getCurrentFocus();
        if (focused != null) focused.clearFocus();
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(screen.root.getWindowToken(), 0);
        screen.root.setFocusableInTouchMode(true); screen.root.requestFocus();
        JsonObject profile = new JsonObject();
        profile.addProperty("name", fields[0].value()); profile.addProperty("gender", state.gender);
        profile.addProperty("age", Integer.parseInt(fields[1].value()));
        profile.addProperty("height", Double.parseDouble(fields[2].value()));
        if (!editMode || !state.profileCompleted || state.updateWeight) profile.addProperty("currentWeight", Double.parseDouble(fields[3].value()));
        profile.addProperty("goalWeight", Double.parseDouble(fields[4].value()));
        profile.addProperty("activityLevel", state.activity);
        if (!editMode) profile.addProperty("professionalGuidanceRequired", state.professionalGuidanceRequired);
        if (manual) {
            profile.addProperty("dailyCalorieGoal", Integer.parseInt(fields[5].value()));
            if (!editMode) profile.addProperty("automaticGoals", false);
            state.save(profile);
        } else state.previewGoals(profile);
    }

    static boolean integerInRange(String value, int min, int max) {
        if (!value.matches("[0-9]+")) return false;
        try { long number = Long.parseLong(value); return number >= min && number <= max; }
        catch (NumberFormatException invalid) { return false; }
    }

    static boolean decimalAtLeast(String value, double min, boolean inclusive) {
        if (!value.matches("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")) return false;
        try { double number = Double.parseDouble(value); return Double.isFinite(number) && (inclusive ? number >= min : number > min); }
        catch (NumberFormatException invalid) { return false; }
    }

    private void leave() {
        if (state.saving) { Toast.makeText(this, "저장 중이에요. 잠시만 기다려주세요.", Toast.LENGTH_SHORT).show(); return; }
        if (state.previewing) { Toast.makeText(this, "목표를 계산 중이에요. 잠시만 기다려주세요.", Toast.LENGTH_SHORT).show(); return; }
        if (!editMode && state.review) { state.editInformation(false); return; }
        if (state.dirty()) {
            ConfirmSheet.show(this, "작성을 그만할까요?", "아직 저장하지 않은 내용은 사라집니다.", "나가기", "계속 작성", false, this::finish);
        } else finish();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle bundle) {
        bundle.putInt("scrollY", screen.scroll.getScrollY());
        // Health form drafts are retained in memory across rotation, not persisted in saved-state bundles.
        super.onSaveInstanceState(bundle);
    }

    public static final class ProfileState extends AndroidViewModel {
        final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
        final String[] values = {"", "", "", "", "", ""};
        final Map<String, String> fieldErrors = new LinkedHashMap<>();
        private final HealthGateway gateway;
        private Call<?> pending;
        private String baseline, previewSnapshot;
        private boolean closed;
        private int previewGeneration;
        boolean started, loading, saving, loaded, saved, authRequired, profileCompleted, updateWeight;
        boolean previewing, previewFailed, review, manualGoals;
        Boolean professionalGuidanceRequired;
        JsonObject preview, previewProfile;
        String gender = "", activity = "", error;
        public ProfileState(@NonNull Application application) { super(application); gateway = HealthGateway.get(application); }
        void start() {
            if (started) return; started = true;
            if (!gateway.hasSession()) { authRequired = true; emit(); }
            else load();
        }
        void load() {
            if (loading || saving || previewing) return;
            loading = true; error = null; emit();
            pending = gateway.member(new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject member) {
                    if (closed) return;
                    loading = false; loaded = true;
                    profileCompleted = member != null && member.has("profileCompleted") && member.get("profileCompleted").getAsBoolean();
                    for (int i = 0; i < FIELD_KEYS.length; i++) values[i] = value(member, FIELD_KEYS[i]);
                    // A historical latest weight is not a measurement taken today.
                    if (profileCompleted) values[3] = "";
                    gender = value(member, "gender"); activity = value(member, "activityLevel");
                    baseline = snapshot(); emit();
                }
                @Override public void onError(ApiError failure) { failed(failure); }
            });
        }
        void inputChanged() {
            // Any changed input invalidates the entire preview, including a queued callback.
            previewGeneration++;
            if (previewing && pending != null) pending.cancel();
            previewing = false; previewFailed = false; review = false;
            preview = null; previewProfile = null; previewSnapshot = null;
        }
        void editInformation(boolean manual) {
            if (saving || loading || previewing) return;
            inputChanged(); manualGoals = manual; error = null; emit();
        }
        void useManualGoals() {
            if (saving || loading || previewing || !review || preview == null || eligible(preview)) return;
            // This is the only entry to initial manual goals: an explicit, ineligible server result.
            inputChanged(); manualGoals = true; error = null; values[5] = ""; emit();
        }
        void previewGoals(JsonObject profile) {
            if (loading || saving || previewing || !loaded || manualGoals) return;
            final int epoch = ++previewGeneration;
            final String inputSnapshot = snapshot();
            final JsonObject fixedProfile = profile.deepCopy();
            JsonObject request = fixedProfile.deepCopy();
            request.remove("name"); request.remove("dailyCalorieGoal"); request.remove("automaticGoals");
            previewing = true; previewFailed = false; error = null; fieldErrors.clear();
            preview = null; previewProfile = null; previewSnapshot = null; emit();
            pending = gateway.previewGoals(request, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject response) {
                    if (closed || epoch != previewGeneration) return;
                    previewing = false;
                    if (!inputSnapshot.equals(snapshot())) {
                        previewFailed = true; error = "입력값이 바뀌었어요. 목표를 다시 확인해주세요."; emit(); return;
                    }
                    if (!validPreview(response)) {
                        previewFailed = true;
                        error = "목표 계산 응답의 형식을 확인하지 못했어요. 목표를 다시 계산해주세요.";
                        emit(); return;
                    }
                    preview = response.deepCopy(); previewProfile = fixedProfile;
                    previewSnapshot = inputSnapshot; review = true; emit();
                }
                @Override public void onError(ApiError failure) {
                    if (closed || epoch != previewGeneration) return;
                    previewing = false; previewFailed = true;
                    error = failure.message == null || failure.message.trim().isEmpty()
                            ? "목표를 계산하지 못했어요. 연결을 확인한 뒤 다시 시도해주세요." : failure.message;
                    fieldErrors.clear(); fieldErrors.putAll(failure.fieldErrors);
                    authRequired = failure.isUnauthorized(); emit();
                }
            });
        }
        void saveAutomatic() {
            if (loading || saving || previewing || !review || manualGoals || previewProfile == null
                    || !eligible(preview) || !validGoals(preview)) return;
            if (previewSnapshot == null || !previewSnapshot.equals(snapshot())) {
                inputChanged(); error = "입력값이 바뀌었어요. 목표를 다시 확인해주세요."; emit(); return;
            }
            JsonObject profile = previewProfile.deepCopy();
            profile.addProperty("automaticGoals", true);
            profile.addProperty("dailyCalorieGoal", (int) number(preview, "dailyCalorieGoal"));
            save(profile);
        }
        void save(JsonObject profile) {
            if (saving || loading || previewing || !loaded) return;
            saving = true; error = null; fieldErrors.clear(); emit();
            pending = gateway.updateProfile(profile, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject member) {
                    if (closed) return;
                    saving = false;
                    saved = member != null && member.has("profileCompleted") && member.get("profileCompleted").getAsBoolean();
                    if (!saved) error = "서버에서 프로필 완료를 확인하지 못했어요. 내용을 확인한 뒤 다시 저장해주세요.";
                    else baseline = snapshot();
                    emit();
                }
                @Override public void onError(ApiError failure) { failed(failure); }
            });
        }
        private void failed(ApiError failure) {
            if (closed) return;
            loading = false; saving = false; error = failure.message;
            fieldErrors.clear(); fieldErrors.putAll(failure.fieldErrors);
            authRequired = failure.isUnauthorized(); emit();
        }
        private String snapshot() { return Arrays.toString(values) + "|" + gender + "|" + activity + "|" + updateWeight + "|" + professionalGuidanceRequired + "|" + manualGoals; }
        boolean dirty() { return loaded && baseline != null && !baseline.equals(snapshot()); }
        static boolean eligible(JsonObject object) {
            JsonElement value = object == null ? null : object.get("eligible");
            return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
        }
        static boolean validPreview(JsonObject object) {
            JsonElement value = object == null ? null : object.get("eligible");
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) return false;
            return !value.getAsBoolean() || validGoals(object);
        }
        static boolean validGoals(JsonObject object) {
            double calories = number(object, "dailyCalorieGoal");
            if (!Double.isFinite(calories) || calories <= 0 || calories > Integer.MAX_VALUE || calories != Math.rint(calories)) return false;
            for (String key : new String[]{"dailyCarbohydrateGoalGrams", "dailyProteinGoalGrams", "dailyFatGoalGrams"}) {
                double value = number(object, key); if (!Double.isFinite(value) || value <= 0) return false;
            }
            double macroCalories = 4 * number(object, "dailyCarbohydrateGoalGrams")
                    + 4 * number(object, "dailyProteinGoalGrams") + 9 * number(object, "dailyFatGoalGrams");
            if (!Double.isFinite(macroCalories) || Math.abs(macroCalories - calories) > 2) return false;
            return Arrays.asList("LOSE", "GAIN", "MAINTAIN").contains(value(object, "mode"));
        }
        static double number(JsonObject object, String key) {
            JsonElement value = object == null ? null : object.get(key);
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return Double.NaN;
            try { return value.getAsDouble(); } catch (RuntimeException invalid) { return Double.NaN; }
        }
        private static String value(JsonObject object, String key) {
            JsonElement value = object == null ? null : object.get(key);
            return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
        }
        private void emit() { changes.setValue(changes.getValue() == null ? 1 : changes.getValue() + 1); }
        @Override protected void onCleared() { closed = true; previewGeneration++; if (pending != null) pending.cancel(); }
    }
}
