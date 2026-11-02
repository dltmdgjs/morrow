package com.daniel.health.morrow;

import android.content.ContentResolver;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.data.FoodCatalogSelection;
import com.daniel.health.morrow.data.FoodPhotoImage;
import com.daniel.health.morrow.data.FoodPhotoReview;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CatalogSearch;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.CalendarSheet;
import com.daniel.health.morrow.ui.CatalogSearchResults;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.daniel.health.morrow.ui.IconButton;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Photo → explicit transmission permission → catalog/portion review → confirmed batch save. */
public final class PhotoMealActivity extends AppCompatActivity {
    private static final String[] MEALS = {"BREAKFAST", "LUNCH", "DINNER", "SNACK"};
    private static final String[] MEAL_LABELS = {"아침", "점심", "저녁", "간식"};
    private Draft state;
    private HealthGateway api;
    private Screen screen;
    private FoodNutritionCard nutrition;
    private ActionButton save;
    private BottomSheetDialog consentDialog, searchDialog, saveDialog, replacementDialog;
    private File replacementCapture;
    private CatalogSearch photoSearch;
    private FoodPhotoReview.Item searchingItem;
    private final ActivityResultLauncher<String> gallery = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (state == null) return;
                state.pickerPending = false;
                if (uri != null) acceptPhoto(uri, null); else state.emit();
            });
    private final ActivityResultLauncher<Uri> camera = registerForActivityResult(
            new ActivityResultContracts.TakePicture(), captured -> {
                if (state == null) return;
                state.pickerPending = false;
                File source = state.capture;
                if (Boolean.TRUE.equals(captured) && source != null) acceptPhoto(Uri.fromFile(source), source);
                else { state.discardCapture(source); state.emit(); }
            });

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = HealthGateway.get(this);
        if (!api.hasSession()) { finish(); return; }
        state = new ViewModelProvider(this).get(Draft.class);
        if (!state.initialized) {
            LocalDate date;
            try { date = LocalDate.parse(getIntent().getStringExtra("date")); }
            catch (Exception invalid) { date = LocalDate.now(); }
            String meal = getIntent().getStringExtra("mealType");
            if (!Arrays.asList(MEALS).contains(meal)) meal = "BREAKFAST";
            state.initialize(api, getCacheDir(), date, meal);
        }
        state.changed.observe(this, ignored -> {
            if (state.done) { setResult(RESULT_OK); finish(); return; }
            render();
        });
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
    }
    @Override protected void onResume() {
        super.onResume();
        if (state != null && !state.validSession()) state.invalidateSession();
    }
    @Override protected void onStop() {
        // Only this activity-scoped catalog read is cancelled; the retained photo draft stays intact.
        dismissSearch();
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (consentDialog != null) consentDialog.dismiss();
        if (saveDialog != null) saveDialog.dismiss();
        if (replacementDialog != null) replacementDialog.dismiss();
        if (state != null) state.discardCapture(replacementCapture);
        dismissSearch();
        super.onDestroy();
    }

    private void render() {
        if (searchDialog != null && (state.busy() || state.invalidSession || state.writeUncertain || !state.contains(searchingItem))) dismissSearch();
        int scroll = screen == null ? 0 : screen.scroll.getScrollY();
        screen = DesignUi.screen(this); nutrition = null; save = null;
        LinearLayout page = screen.content;
        LinearLayout header = row(this);
        IconButton back = new IconButton(this, "back", "사진 입력 나가기", this::back);
        header.addView(back, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        TextView heading = text(this, "사진으로 식사 남기기", 21, INK, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1)); add(page, header, 0);
        add(page, text(this, state.review == null ? "사진 속 음식을 확인하고 먹은 양을 조절해주세요." : "기록할 음식을 한 번에 확인하고 양을 조절해주세요.", 14, MUTED, false), 12);
        if (!state.error.isEmpty()) {
            TextView error = text(this, state.error, 14, BLUE, false); error.setTag("photo-error"); add(page, error, 16);
        }
        if (state.invalidSession) { add(page, button(this, "닫기", false, this::finish), 16); return; }

        if (state.thumbnail != null && !state.thumbnail.isRecycled()) {
            ImageView image = new ImageView(this); image.setImageBitmap(state.thumbnail);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setContentDescription("선택한 식사 사진");
            image.setTag("photo-thumbnail"); image.setBackground(round(this, SOFT, 20, 0)); image.setClipToOutline(true);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(this, state.review == null ? 210 : 104));
            layout.topMargin = dp(this, state.review == null ? 20 : 12); page.addView(image, layout);
        }
        LinearLayout sources = row(this);
        ActionButton select = button(this, state.prepared == null ? "사진 선택" : "사진 바꾸기", false, this::openGallery);
        select.setTag("photo-source-gallery"); select.setEnabled(!state.busy() && !state.writeUncertain);
        ActionButton take = button(this, "촬영", false, this::takePhoto);
        take.setTag("photo-source-camera"); take.setEnabled(!state.busy() && !state.writeUncertain);
        sources.addView(select, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1); right.leftMargin = dp(this, 8);
        sources.addView(take, right);
        ActionButton analyze = button(this, state.analyzing ? "음식 확인 중…" : state.review == null ? "사진 속 음식 찾기" : "다시 분석", state.review == null, this::confirmAnalysis);
        analyze.setTag("photo-analyze"); analyze.setEnabled(state.prepared != null && !state.busy() && !state.writeUncertain);
        if (state.review != null) {
            select.setTextSize(12); select.setPadding(dp(this, 6), dp(this, 8), dp(this, 6), dp(this, 8));
            take.setTextSize(12); take.setPadding(dp(this, 6), dp(this, 8), dp(this, 6), dp(this, 8));
            analyze.setTextSize(12); analyze.setPadding(dp(this, 6), dp(this, 8), dp(this, 6), dp(this, 8));
            LinearLayout.LayoutParams last = new LinearLayout.LayoutParams(0, -2, 1); last.leftMargin = dp(this, 8);
            sources.addView(analyze, last);
        }
        add(page, sources, state.review == null ? 16 : 8);
        if (state.preparing) add(page, text(this, "사진을 준비하고 있어요…", 14, MUTED, false), 12);
        if (state.review == null) {
            add(page, analyze, 10);
            add(page, text(this, "사진만으로 음식과 양을 정확히 알 수는 없어요. 분석 후 확인한 항목만 기록됩니다.", 12, MUTED, false), 10);
        }

        ActionButton date = button(this, state.date.format(DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN)) + " · 날짜 변경", false,
                () -> CalendarSheet.show(this, state.date, value -> { if (!state.busy() && !state.writeUncertain) { state.date = value; state.dirty = true; state.emit(); } }));
        date.setTag("photo-date"); date.setEnabled(!state.busy() && !state.writeUncertain); add(page, date, 20);
        SegmentControl meal = segmented(this, MEAL_LABELS, Arrays.asList(MEALS).indexOf(state.meal), index -> {
            if (!state.busy() && !state.writeUncertain) { state.meal = MEALS[index]; state.dirty = true; }
        });
        meal.setContentDescription("사진 기록 식사 시간"); meal.setEnabled(!state.busy() && !state.writeUncertain); add(page, meal, 8);
        if (state.review == null) {
            add(page, text(this, "아직 저장된 음식은 없습니다.", 12, MUTED, false), 16);
        } else {
            renderReview(page);
            nutrition = new FoodNutritionCard(this); nutrition.setTag("photo-nutrition-preview"); add(page, nutrition, 22); updateNutrition();
            TextView missing = text(this, "표시된 음식을 확인하면 영양정보가 보여요. 선택이 필요한 음식은 눌러주세요.", 12, MUTED, false);
            missing.setTag("photo-review-incomplete"); missing.setVisibility(state.review.items.isEmpty() || state.review.ready() ? View.GONE : View.VISIBLE); add(page, missing, 10);
        }
        save = button(this, state.saving ? "기록 저장 중…" : "확인한 음식 기록 저장", true, this::confirmSave);
        save.setTag("photo-save"); save.setEnabled(state.canSave()); add(page, save, 22);
        if (state.writeUncertain) {
            ActionButton check = button(this, "기록에서 확인하기", false, this::closeForRecordCheck);
            check.setTag("photo-check-records"); add(page, check, 8);
        }
        screen.scroll.post(() -> screen.scroll.scrollTo(0, scroll));
    }

    private void renderReview(LinearLayout page) {
        LinearLayout card = column(this); card.setTag("photo-review-card");
        card.setPadding(dp(this, 16), dp(this, 8), dp(this, 8), dp(this, 14));
        card.setBackground(round(this, WHITE, 20, LINE));
        LinearLayout header = row(this);
        header.addView(text(this, "기록할 음식 · " + state.review.items.size() + "개", 17, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        ActionButton addFood = button(this, "+ 추가", false, () -> {
            if (!state.validSession() || state.busy() || state.writeUncertain || state.review == null) return;
            try {
                FoodPhotoReview.Item item = state.review.addManual(); state.expandedItem = item; state.dirty = true;
                state.emit(); showSearch(item);
            } catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
        });
        addFood.setTag("photo-add-food"); addFood.setTone(WHITE, BLUE, 0); addFood.setTextSize(12);
        addFood.setMinimumWidth(dp(this, 48));
        addFood.setPadding(dp(this, 8), 0, dp(this, 8), 0);
        addFood.setEnabled(!state.busy() && !state.writeUncertain && state.review.items.size() < FoodPhotoReview.MAX_ITEMS);
        header.addView(addFood, new LinearLayout.LayoutParams(-2, dp(this, 48))); add(card, header, 0);
        if (state.review.items.isEmpty()) {
            TextView empty = text(this, "연결할 수 있는 음식을 찾지 못했어요. 다른 사진을 선택해주세요.", 13, MUTED, false);
            empty.setTag("photo-review-empty"); add(card, empty, 8);
        }
        for (int index = 0; index < state.review.items.size(); index++) {
            if (index > 0) {
                View divider = new View(this); divider.setBackgroundColor(LINE);
                card.addView(divider, new LinearLayout.LayoutParams(-1, dp(this, 1)));
            }
            renderItem(card, state.review.items.get(index), index);
        }
        int quickCount = state.review.quickConfirmCount();
        if (quickCount > 0) {
            ActionButton confirm = button(this, quickCount + "개 음식 한 번에 확인", false, () -> {
                if (!state.validSession() || state.busy() || state.writeUncertain || state.review == null) return;
                try {
                    if (state.review.confirmQuickCandidates() > 0) {
                        hideReviewKeyboard(); state.expandedItem = null; state.dirty = true; state.error = ""; state.emit();
                    }
                } catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
            });
            confirm.setTag("photo-review-confirm-all"); confirm.setTone(SOFT, BLUE, 0);
            confirm.setEnabled(!state.busy() && !state.writeUncertain); add(card, confirm, 8);
        }
        if (!state.review.excludedNames.isEmpty()) {
            List<String> labels = new ArrayList<>();
            for (String name : state.review.excludedNames.subList(0, Math.min(2, state.review.excludedNames.size()))) {
                int length = name.codePointCount(0, name.length());
                labels.add(length > 14 ? name.substring(0, name.offsetByCodePoints(0, 14)) + "…" : name);
            }
            String names = String.join(", ", labels);
            if (state.review.excludedNames.size() > 2) names += " 외";
            TextView excluded = text(this, "연결할 수 없는 음식 " + state.review.excludedNames.size() + "개 제외 · " + names
                    + "\n계산은 표시된 항목 기준입니다.", 11, MUTED, false);
            excluded.setContentDescription("연결할 수 없어 제외된 음식: " + String.join(", ", state.review.excludedNames)
                    + ". 계산은 표시된 항목 기준입니다.");
            excluded.setTag("photo-review-excluded"); add(card, excluded, 10);
        }
        add(page, card, 20);
    }

    private void renderItem(LinearLayout card, FoodPhotoReview.Item item, int index) {
        LinearLayout itemView = column(this); itemView.setTag("photo-review-item-" + index);
        itemView.setPadding(0, dp(this, 6), 0, dp(this, 6));
        LinearLayout line = row(this); line.setMinimumHeight(dp(this, 52));
        boolean confirmed = item.isConfirmed();
        JsonObject proposal = item.quickCandidate();
        boolean enabled = !state.busy() && !state.writeUncertain;
        LinearLayout details = column(this); details.setGravity(Gravity.CENTER_VERTICAL); details.setMinimumHeight(dp(this, 48));
        details.setTag("photo-review-choose-" + index); details.setClickable(true); details.setFocusable(true);
        details.setEnabled(enabled); details.setOnClickListener(ignored -> chooseFood(item));
        String visibleName = confirmed ? str(item.selected, "name") : proposal != null ? str(proposal, "name") : item.detectedName;
        TextView name = text(this, visibleName, 15, INK, true); name.setTag("photo-review-name-" + index);
        name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END); add(details, name, 0);
        TextView status = text(this, itemStatus(item, proposal), 11, confirmed && item.ready() ? MUTED : BLUE, false);
        add(details, status, 3);
        details.setContentDescription(visibleName + ", " + status.getText() + ", 눌러 음식 또는 먹은 양 변경");
        line.addView(details, new LinearLayout.LayoutParams(0, -2, 1));

        TextView quantity = text(this, itemQuantity(item, proposal), 12, confirmed ? BLUE : MUTED, true);
        quantity.setTag("photo-review-quantity-" + index); quantity.setGravity(Gravity.CENTER);
        quantity.setMinimumHeight(dp(this, 48)); quantity.setMinimumWidth(dp(this, 48)); quantity.setMaxWidth(dp(this, 100)); quantity.setMaxLines(2);
        quantity.setPadding(dp(this, 8), dp(this, 4), dp(this, 8), dp(this, 4));
        quantity.setBackground(round(this, confirmed ? SOFT : BG, 10, 0));
        quantity.setClickable(true); quantity.setFocusable(true); quantity.setEnabled(enabled);
        quantity.setContentDescription(visibleName + ", " + quantity.getText() + (confirmed ? ", 먹은 양 조절" : ", 음식 확인"));
        quantity.setOnClickListener(ignored -> chooseFood(item));
        LinearLayout.LayoutParams quantityLayout = new LinearLayout.LayoutParams(-2, -2); quantityLayout.leftMargin = dp(this, 8);
        line.addView(quantity, quantityLayout);
        IconButton remove = new IconButton(this, "close", visibleName + " 삭제", () -> {
            if (!state.validSession() || !state.contains(item) || state.busy() || state.writeUncertain) return;
            dismissSearch(); hideReviewKeyboard();
            if (state.expandedItem == item) state.expandedItem = null;
            state.review.items.remove(item); state.dirty = true; state.emit();
        });
        remove.setTag("photo-review-remove-" + index); remove.setEnabled(enabled);
        line.addView(remove, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48))); add(itemView, line, 0);
        if (state.expandedItem == item) renderItemEditor(itemView, item, index, quantity, status);
        add(card, itemView, 0);
    }

    private void renderItemEditor(LinearLayout parent, FoodPhotoReview.Item item, int index, TextView quantity, TextView status) {
        boolean confirmed = item.isConfirmed();
        boolean enabled = !state.busy() && !state.writeUncertain;
        if (item.preparationRequired && !confirmed) {
            TextView preparation = text(this, "삶은 계란 · 프라이 등 먹은 조리 방법을 선택해주세요.", 12, MUTED, false);
            preparation.setTag("photo-review-preparation-" + index); add(parent, preparation, 6);
        }
        if (confirmed) {
            Field amount = field(this, "먹은 양 (" + FoodCatalogSelection.unit(item.selected) + ")", "기본 중량을 먹은 양에 맞게 조절",
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            amount.input.setTag("photo-review-amount-" + index); amount.input.setText(item.amount);
            amount.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)}); amount.input.setEnabled(enabled);
            amount.input.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
                public void onTextChanged(CharSequence value, int start, int before, int count) {
                    if (!state.validSession() || !state.contains(item) || state.busy() || state.writeUncertain) return;
                    item.amount = value.toString(); state.dirty = true;
                    quantity.setText(itemQuantity(item, null)); status.setText(itemStatus(item, null));
                    quantity.setContentDescription(str(item.selected, "name") + ", " + quantity.getText() + ", 먹은 양 조절");
                    status.setTextColor(item.ready() ? MUTED : BLUE);
                    amount.error(item.ready() ? null : "먹은 양을 확인해주세요."); updateNutrition();
                    if (save != null) save.setEnabled(state.canSave());
                    View incomplete = screen.root.findViewWithTag("photo-review-incomplete");
                    if (incomplete != null) incomplete.setVisibility(state.review.ready() ? View.GONE : View.VISIBLE);
                }
                public void afterTextChanged(Editable value) { }
            }); add(parent, amount.layout, 8);
        }
        LinearLayout candidates = null;
        for (int candidateIndex = 0; candidateIndex < item.candidates.size(); candidateIndex++) {
            if (candidateIndex % 2 == 0) { candidates = row(this); add(parent, candidates, 6); }
            JsonObject candidate = item.candidates.get(candidateIndex).deepCopy();
            ActionButton choice = button(this, str(candidate, "name") + "\n기본 " + FoodCatalogSelection.defaultAmount(candidate)
                    + " " + FoodCatalogSelection.unit(candidate) + "\n" + FoodCatalogSelection.basis(candidate)
                    + "\n" + FoodCatalogSelection.nutrients(candidate), false,
                    () -> select(item, candidate));
            choice.setTag("photo-review-candidate-" + index + "-" + candidateIndex); choice.setTextSize(12);
            choice.setPadding(dp(this, 8), dp(this, 8), dp(this, 8), dp(this, 8));
            choice.setContentDescription(choice.getText());
            boolean selected = confirmed && FoodPhotoReview.masterId(item.selected) == FoodPhotoReview.masterId(candidate);
            choice.setTone(selected ? SOFT : BG, selected ? BLUE : INK, 0); choice.setSelected(selected); choice.setEnabled(enabled);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
            if (candidateIndex % 2 == 1) layout.leftMargin = dp(this, 6);
            candidates.addView(choice, layout);
            if (candidateIndex % 2 == 0 && candidateIndex == item.candidates.size() - 1)
                candidates.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
        ActionButton search = button(this, "다른 음식 찾기", false, () -> showSearch(item));
        search.setTag("photo-review-search-" + index); search.setTone(WHITE, MUTED, 0); search.setTextSize(12); search.setEnabled(enabled);
        search.setPadding(dp(this, 6), 0, dp(this, 6), 0); add(parent, search, 4);
    }

    private static String itemStatus(FoodPhotoReview.Item item, JsonObject proposal) {
        if (item.isConfirmed()) return item.ready() ? "확인됨 · 양 조절" : "먹은 양 확인";
        if (item.preparationRequired) return "조리 방법 선택";
        return proposal == null ? "음식 선택" : "확인 전";
    }
    private static String itemQuantity(FoodPhotoReview.Item item, JsonObject proposal) {
        if (item.isConfirmed()) return item.amount.trim().isEmpty() ? "양 입력" : item.amount.trim() + " " + FoodCatalogSelection.unit(item.selected);
        return proposal == null ? "선택" : "기본\n" + FoodCatalogSelection.defaultAmount(proposal) + " " + FoodCatalogSelection.unit(proposal);
    }
    private void hideReviewKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }
    private void updateNutrition() {
        if (nutrition != null && state.review != null && state.validSession()) {
            nutrition.update(state.review.preview(state.member));
            if (!state.review.excludedNames.isEmpty()) {
                TextView title = nutrition.findViewWithTag(FoodNutritionCard.TITLE_TAG);
                TextView comparison = nutrition.findViewWithTag(FoodNutritionCard.COMPARISON_TAG);
                if (title != null) title.setText("기록할 음식의 영양");
                if (comparison != null) comparison.setText("하루 목표 대비 · 기록할 음식만");
                for (String nutrient : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
                    for (String element : new String[]{"amount", "comparison"}) {
                        View value = nutrition.findViewWithTag(FoodNutritionCard.tag(nutrient, element));
                        if (value != null && value.getContentDescription() != null)
                            value.setContentDescription(value.getContentDescription().toString().replace("이번 식사", "기록할 음식"));
                    }
                }
            }
            // Never imply a partial/automatic match is this meal's nutrition.
            nutrition.setVisibility(state.review.ready() ? View.VISIBLE : View.GONE);
        }
    }
    private void acceptPhoto(Uri uri, File cameraSource) {
        if (state == null || !state.validSession() || state.busy() || state.writeUncertain) { if (state != null) state.discardCapture(cameraSource); return; }
        Runnable accept = () -> { replacementCapture = null; state.prepare(getApplicationContext().getContentResolver(), uri, cameraSource); };
        if (state.review != null && !state.review.items.isEmpty()) {
            replacementCapture = cameraSource;
            replacementDialog = ConfirmSheet.show(this, "사진을 바꿀까요?", "확인 중인 음식과 먹은 양은 초기화됩니다.", "사진 바꾸기", "유지", false, accept,
                    () -> { state.discardCapture(cameraSource); replacementCapture = null; });
            replacementDialog.setOnCancelListener(ignored -> { state.discardCapture(cameraSource); replacementCapture = null; });
        }
        else accept.run();
    }
    private void openGallery() {
        if (state.busy() || state.writeUncertain || !state.validSession()) return;
        state.pickerPending = true; state.emit();
        try { gallery.launch("image/*"); }
        catch (Exception unavailable) { state.pickerPending = false; state.error = "사진 선택을 열지 못했어요. 촬영을 이용해주세요."; state.emit(); }
    }
    private void takePhoto() {
        if (state.busy() || state.writeUncertain || !state.validSession()) return;
        try {
            state.discardCapture(state.capture); state.capture = FoodPhotoImage.createCapture(state.cache);
            state.pickerPending = true; state.emit();
            camera.launch(FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".mealphotos", state.capture));
        } catch (Exception unavailable) {
            state.pickerPending = false; state.discardCapture(state.capture); state.error = "카메라를 열지 못했어요. 사진 선택을 이용해주세요."; state.emit();
        }
    }
    private void confirmAnalysis() {
        if (state.busy() || state.prepared == null || state.writeUncertain || !state.validSession()) return;
        if (consentDialog != null && consentDialog.isShowing()) return;
        final int generation = state.generation;
        consentDialog = ConfirmSheet.show(this, "이 사진을 분석할까요?",
                "선택한 사진을 우리 서버와 OpenAI로 보내 음식 이름을 찾습니다. 건강 목표와 기존 기록은 함께 보내지 않아요.\n\n사람이나 개인정보가 보이는 사진은 다른 사진으로 바꿔주세요. 사진에서 찾은 음식은 확인 후에만 기록됩니다.",
                "동의하고 분석", "취소", false, () -> { if (generation == state.generation) state.analyze(api); });
    }
    private void chooseFood(FoodPhotoReview.Item item) {
        if (!state.validSession() || state.busy() || state.writeUncertain || !state.contains(item)) return;
        dismissSearch(); hideReviewKeyboard();
        state.expandedItem = state.expandedItem == item ? null : item; state.emit();
    }
    private void select(FoodPhotoReview.Item item, JsonObject chosen) {
        if (!state.contains(item) || !state.validSession() || state.busy() || state.writeUncertain) return;
        try {
            // Choosing the already-confirmed candidate must not reset a user's edited portion.
            if (!item.isConfirmed() || !item.selected.equals(FoodPhotoReview.validatedCandidate(chosen))) item.select(chosen);
            hideReviewKeyboard(); state.expandedItem = null; state.dirty = true; state.error = ""; state.emit();
        }
        catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
    }
    private void showSearch(FoodPhotoReview.Item item) {
        if (!state.contains(item) || !state.validSession() || state.busy() || state.writeUncertain) return;
        dismissSearch();
        LinearLayout body = column(this); body.setPadding(dp(this, 24), dp(this, 20), dp(this, 24), dp(this, 36));
        body.setBackground(round(this, WHITE, 24, 0)); add(body, text(this, "음식 검색", 22, INK, true), 0);
        if (item.preparationRequired) add(body, text(this, "조리 방법까지 확인해주세요. 실제 먹은 음식과 같은 항목을 선택해야 해요.", 13, MUTED, false), 10);
        Field query = field(this, "음식 이름", "먹은 음식 검색", InputType.TYPE_CLASS_TEXT);
        query.input.setTag("photo-search-query"); query.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        if (!"직접 추가".equals(item.detectedName)) query.input.setText(item.detectedName);
        add(body, query.layout, 20);
        final int generation = state.generation;
        BooleanSupplier active = () -> !isFinishing() && !isDestroyed() && state.generation == generation
                && state.validSession() && state.contains(item) && !state.busy() && !state.writeUncertain;
        CatalogSearchResults results = new CatalogSearchResults(this, "photo-search", true, chosen -> {
            if (!active.getAsBoolean()) return;
            JsonObject clean = FoodPhotoReview.validatedCandidate(chosen);
            if (clean == null) return;
            dismissSearch(); select(item, clean);
        }, () -> { if (photoSearch != null) photoSearch.retry(); });
        add(body, results, 12);
        add(body, text(this, "영양정보가 확인된 음식을 선택해주세요.", 12, MUTED, false), 10);
        ScrollView wrapper = new ScrollView(this); wrapper.addView(body); wrapper.setVerticalScrollBarEnabled(false);
        BottomSheetDialog dialog = new BottomSheetDialog(this); dialog.setContentView(wrapper);
        searchDialog = dialog; searchingItem = item;
        photoSearch = new CatalogSearch((task, delay) -> {
            state.main.postDelayed(task, delay); return () -> state.main.removeCallbacks(task);
        }, (keyword, callback) -> {
            Call<?> call = api.searchFoods(keyword, new HealthGateway.Callback<JsonArray>() {
                public void onSuccess(JsonArray response) {
                    if (response == null || response.size() > 100) { callback.onSuccess(null); return; }
                    for (JsonElement value : response) {
                        if (value == null || !value.isJsonObject()) { callback.onSuccess(null); return; }
                    }
                    JsonArray complete = new JsonArray();
                    for (JsonElement value : response) {
                        if (complete.size() >= 30) break;
                        JsonObject clean = value.isJsonObject() ? FoodPhotoReview.validatedCandidate(value.getAsJsonObject()) : null;
                        if (clean != null) complete.add(clean);
                    }
                    callback.onSuccess(complete);
                }
                public void onError(ApiError failure) { callback.onError(failure); }
            });
            return () -> { if (call != null) call.cancel(); };
        }, state::validSession, snapshot -> {
            if (searchDialog != dialog) return;
            if (snapshot.unauthorized || !state.validSession()) { state.invalidateSession(); dismissSearch(); return; }
            if (!active.getAsBoolean()) { dismissSearch(); return; }
            results.update(snapshot, active.getAsBoolean());
        });
        query.input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (searchDialog == dialog && photoSearch != null) photoSearch.update(value.toString());
            }
            public void afterTextChanged(Editable value) { }
        });
        dialog.setOnDismissListener(ignored -> { if (searchDialog == dialog) dismissSearch(); });
        dialog.setOnShowListener(ignored -> {
            dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED); dialog.getBehavior().setSkipCollapsed(true);
        });
        dialog.show();
        // Opening a search is explicit; its detected-name prefill can now query without a second button.
        photoSearch.update(query.value());
    }
    private void dismissSearch() {
        CatalogSearch controller = photoSearch; photoSearch = null; searchingItem = null;
        if (controller != null) controller.close();
        BottomSheetDialog dialog = searchDialog; searchDialog = null;
        if (dialog != null) { dialog.setOnDismissListener(null); dialog.dismiss(); }
    }
    private void confirmSave() {
        if (!state.canSave()) return;
        if (saveDialog != null && saveDialog.isShowing()) return;
        try { state.review.buildPayload(state.date, state.meal); }
        catch (IllegalArgumentException invalid) { state.error = invalid.getMessage(); state.emit(); return; }
        saveDialog = ConfirmSheet.show(this, "확인한 음식을 기록할까요?",
                state.date + " · " + MEAL_LABELS[Arrays.asList(MEALS).indexOf(state.meal)] + "에 " + state.review.items.size() + "개 음식을 추가합니다.\n기존 기록은 변경하지 않아요.",
                "기록 저장", "계속 확인", false, () -> state.save(api));
    }
    private void back() {
        if (state == null) { finish(); return; }
        if (state.saving) { Toast.makeText(this, "저장 결과를 기다려주세요.", Toast.LENGTH_SHORT).show(); return; }
        if (state.writeUncertain) { closeForRecordCheck(); return; }
        if (state.invalidSession) { finish(); return; }
        if (state.dirty || state.preparing || state.analyzing) ConfirmSheet.show(this, "사진 입력을 그만둘까요?", "확인 중인 음식과 사진은 저장되지 않습니다.", "나가기", "계속 확인", false, this::finish);
        else finish();
    }
    private void closeForRecordCheck() {
        // RESULT_OK asks the existing parent to reload, not to claim this ambiguous write succeeded.
        setResult(RESULT_OK, new Intent().putExtra("photoSaveUncertain", true)
                .putExtra("photoRecordDate", state.date.toString())); finish();
    }

    /** Account-scoped transient draft only. Nothing sensitive is written to saved-state bundles. */
    public static final class Draft extends ViewModel {
        final MutableLiveData<Integer> changed = new MutableLiveData<>(0);
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Handler main = new Handler(Looper.getMainLooper());
        boolean initialized, preparing, analyzing, saving, pickerPending, done, invalidSession, writeUncertain, dirty, cleared;
        int generation;
        LocalDate date; String meal, error = "";
        File cache, capture;
        FoodPhotoImage.Prepared prepared;
        Bitmap thumbnail;
        FoodPhotoReview review;
        FoodPhotoReview.Item expandedItem;
        JsonObject member;
        BooleanSupplier session;
        Call<?> analyzeCall, saveCall;
        void initialize(HealthGateway gateway, File cache, LocalDate date, String meal) {
            this.cache = cache; this.date = date; this.meal = meal; session = gateway.sessionValidity();
            JsonObject cached = gateway.currentMember(); member = cached == null ? null : cached.deepCopy(); initialized = true;
        }
        boolean validSession() { try { return !cleared && !invalidSession && session != null && session.getAsBoolean(); } catch (RuntimeException invalid) { return false; } }
        boolean busy() { return preparing || analyzing || saving || pickerPending; }
        boolean contains(FoodPhotoReview.Item item) { return item != null && review != null && review.items.contains(item); }
        boolean canSave() { return validSession() && !busy() && !writeUncertain && review != null && review.ready(); }
        void emit() { if (!cleared) changed.setValue(changed.getValue() == null ? 0 : changed.getValue() + 1); }
        boolean active(int token) { if (cleared || token != generation) return false; if (!validSession()) { invalidateSession(); return false; } return true; }
        void invalidateSession() {
            if (cleared || invalidSession) return;
            invalidSession = true; generation++; cancelCalls(); disposePhoto(); review = null; expandedItem = null; member = null;
            preparing = analyzing = saving = pickerPending = false; error = "로그인 상태가 바뀌었어요. 사진 입력을 다시 시작해주세요."; emit();
        }
        void discardCapture(File owned) {
            if (owned != null) FoodPhotoImage.dispose(cache, owned);
            if (capture == owned) capture = null;
        }
        void disposePhoto() {
            if (prepared != null) prepared.delete(); prepared = null;
            if (thumbnail != null) thumbnail.recycle(); thumbnail = null;
            discardCapture(capture);
        }
        void prepare(ContentResolver resolver, Uri uri, File cameraSource) {
            if (busy() || writeUncertain || !validSession()) { discardCapture(cameraSource); return; }
            generation++;
            // The just-captured source must survive until the background decoder has read it.
            if (capture == cameraSource) capture = null;
            disposePhoto(); capture = cameraSource; review = null; expandedItem = null;
            int token = generation; preparing = true; dirty = true; error = ""; emit();
            worker.execute(() -> {
                FoodPhotoImage.Prepared fresh = null; Bitmap preview = null; String failure = "";
                try {
                    fresh = FoodPhotoImage.prepare(resolver, uri, cache);
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = Math.max(1, (Math.max(fresh.width, fresh.height) + 799) / 800);
                    preview = BitmapFactory.decodeFile(fresh.file.getAbsolutePath(), options);
                    if (preview == null) throw new IllegalArgumentException();
                } catch (Exception invalid) { failure = "사진을 준비하지 못했어요. 다른 사진을 선택해주세요."; }
                FoodPhotoImage.Prepared result = fresh; Bitmap image = preview; String message = failure;
                main.post(() -> {
                    discardCapture(cameraSource);
                    if (!active(token) || !message.isEmpty()) {
                        if (result != null) result.delete(); if (image != null) image.recycle();
                        if (active(token)) { preparing = false; error = message; emit(); } return;
                    }
                    prepared = result; thumbnail = image; preparing = false; emit();
                });
            });
        }
        void analyze(HealthGateway gateway) {
            if (busy() || writeUncertain || prepared == null || !validSession()) return;
            int token = ++generation; analyzing = true; error = ""; emit();
            Call<?> issued = gateway.analyzeFoodPhoto(prepared.file, new HealthGateway.Callback<JsonObject>() {
                public void onSuccess(JsonObject response) {
                    if (!active(token)) return;
                    analyzing = false; analyzeCall = null;
                    try { review = FoodPhotoReview.parse(response); expandedItem = null; dirty = true; }
                    catch (FoodPhotoReview.Invalid invalid) { error = invalid.getMessage(); }
                    emit();
                }
                public void onError(ApiError failure) {
                    if (!active(token)) return;
                    analyzing = false; analyzeCall = null; error = failure.message; emit();
                }
            });
            if (active(token) && analyzing) analyzeCall = issued; else if (issued != null) issued.cancel();
        }
        void save(HealthGateway gateway) {
            if (!canSave()) return;
            JsonObject payload;
            try { payload = review.buildPayload(date, meal); }
            catch (IllegalArgumentException invalid) { error = invalid.getMessage(); emit(); return; }
            int token = ++generation; int expected = review.items.size(); saving = true; error = ""; emit();
            Call<?> issued = gateway.createFoodsFromMasterBatch(payload, new HealthGateway.Callback<JsonArray>() {
                public void onSuccess(JsonArray result) {
                    if (!active(token)) return;
                    saving = false; saveCall = null;
                    boolean confirmed = result != null && result.size() == expected;
                    if (confirmed) for (JsonElement value : result) {
                        try {
                            JsonObject record = value.getAsJsonObject();
                            confirmed &= FoodPhotoReview.masterId(record) > 0
                                    && date.toString().equals(str(record, "date")) && meal.equals(str(record, "mealType"));
                        } catch (RuntimeException invalid) { confirmed = false; }
                    }
                    if (confirmed) done = true; else uncertainWrite(); emit();
                }
                public void onError(ApiError failure) {
                    if (!active(token)) return;
                    saving = false; saveCall = null;
                    if (failure.status == 400 || failure.status == 422) error = "기록할 음식과 먹은 양을 다시 확인해주세요.";
                    else uncertainWrite(); emit();
                }
            });
            if (active(token) && saving) saveCall = issued; else if (issued != null) issued.cancel();
        }
        private void uncertainWrite() {
            writeUncertain = true; error = "저장 결과를 확인하지 못했어요. 다시 저장하지 말고 기록 화면에서 저장 여부를 확인해주세요.";
        }
        private void cancelCalls() {
            if (analyzeCall != null) analyzeCall.cancel(); if (saveCall != null) saveCall.cancel(); analyzeCall = saveCall = null;
        }
        @Override protected void onCleared() {
            cleared = true; generation++; cancelCalls(); worker.shutdownNow(); disposePhoto(); review = null; expandedItem = null; member = null;
        }
    }
}
