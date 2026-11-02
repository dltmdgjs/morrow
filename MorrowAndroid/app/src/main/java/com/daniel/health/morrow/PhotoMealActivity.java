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
import android.view.Gravity;
import android.view.View;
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
import com.daniel.health.morrow.ui.ChoiceSheet;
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
        add(page, text(this, "사진 속 음식을 확인하고 먹은 양을 조절해주세요.", 14, MUTED, false), 12);
        if (!state.error.isEmpty()) {
            TextView error = text(this, state.error, 14, BLUE, false); error.setTag("photo-error"); add(page, error, 16);
        }
        if (state.invalidSession) { add(page, button(this, "닫기", false, this::finish), 16); return; }

        if (state.thumbnail != null && !state.thumbnail.isRecycled()) {
            ImageView image = new ImageView(this); image.setImageBitmap(state.thumbnail);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setContentDescription("선택한 식사 사진");
            image.setTag("photo-thumbnail"); image.setBackground(round(this, SOFT, 20, 0)); image.setClipToOutline(true);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(this, state.review == null ? 210 : 140));
            layout.topMargin = dp(this, 20); page.addView(image, layout);
        }
        LinearLayout sources = row(this);
        ActionButton select = button(this, state.prepared == null ? "사진 선택" : "사진 바꾸기", false, this::openGallery);
        select.setTag("photo-source-gallery"); select.setEnabled(!state.busy() && !state.writeUncertain);
        ActionButton take = button(this, "촬영", false, this::takePhoto);
        take.setTag("photo-source-camera"); take.setEnabled(!state.busy() && !state.writeUncertain);
        sources.addView(select, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1); right.leftMargin = dp(this, 8);
        sources.addView(take, right); add(page, sources, 16);
        if (state.preparing) add(page, text(this, "사진을 준비하고 있어요…", 14, MUTED, false), 12);
        ActionButton analyze = button(this, state.analyzing ? "음식을 확인하고 있어요…" : state.review == null ? "사진 속 음식 찾기" : "사진 다시 분석", true, this::confirmAnalysis);
        analyze.setTag("photo-analyze"); analyze.setEnabled(state.prepared != null && !state.busy() && !state.writeUncertain); add(page, analyze, 10);
        add(page, text(this, "사진만으로 음식과 양을 정확히 알 수는 없어요. 분석 후 확인한 항목만 기록됩니다.", 12, MUTED, false), 10);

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
            LinearLayout reviewHeader = row(this);
            reviewHeader.addView(text(this, "음식 확인", 20, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
            reviewHeader.addView(text(this, state.review.items.size() + " / 10", 13, MUTED, false)); add(page, reviewHeader, 26);
            if (state.review.items.isEmpty()) add(page, text(this, "확인할 음식을 찾지 못했어요. 다른 사진을 선택하거나 검색으로 추가해주세요.", 14, MUTED, false), 12);
            for (int index = 0; index < state.review.items.size(); index++) renderItem(page, state.review.items.get(index), index);
            ActionButton addFood = button(this, "+ 음식 검색해서 추가", false, () -> {
                try { FoodPhotoReview.Item item = state.review.addManual(); state.dirty = true; render(); showSearch(item); }
                catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
            });
            addFood.setTag("photo-add-food"); addFood.setEnabled(!state.busy() && !state.writeUncertain && state.review.items.size() < FoodPhotoReview.MAX_ITEMS); add(page, addFood, 10);
            nutrition = new FoodNutritionCard(this); nutrition.setTag("photo-nutrition-preview"); add(page, nutrition, 22); updateNutrition();
            TextView missing = text(this, "선택하지 않은 음식은 다른 항목으로 변경하거나 삭제해주세요. 일부만 자동으로 제외하지 않습니다.", 12, MUTED, false);
            missing.setTag("photo-review-incomplete"); missing.setVisibility(state.review.ready() ? View.GONE : View.VISIBLE); add(page, missing, 10);
        }
        save = button(this, state.saving ? "기록 저장 중…" : "확인한 음식 기록 저장", true, this::confirmSave);
        save.setTag("photo-save"); save.setEnabled(state.canSave()); add(page, save, 22);
        if (state.writeUncertain) {
            ActionButton check = button(this, "기록에서 확인하기", false, this::closeForRecordCheck);
            check.setTag("photo-check-records"); add(page, check, 8);
        }
        screen.scroll.post(() -> screen.scroll.scrollTo(0, scroll));
    }

    private void renderItem(LinearLayout page, FoodPhotoReview.Item item, int index) {
        LinearLayout card = column(this); card.setTag("photo-review-item-" + index);
        card.setPadding(dp(this, 16), dp(this, 12), dp(this, 12), dp(this, 16)); card.setBackground(round(this, WHITE, 18, LINE));
        LinearLayout row = row(this);
        boolean confirmed = item.isConfirmed();
        TextView name = text(this, confirmed ? str(item.selected, "name") : item.detectedName, 17, INK, true);
        name.setTag("photo-review-name-" + index); row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        IconButton remove = new IconButton(this, "close", "음식 " + (index + 1) + " 삭제", () -> {
            if (state.busy() || state.writeUncertain) return;
            dismissSearch(); state.review.items.remove(item); state.dirty = true; state.emit();
        });
        remove.setTag("photo-review-remove-" + index); remove.setEnabled(!state.busy() && !state.writeUncertain);
        row.addView(remove, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48))); add(card, row, 0);
        if (!confirmed) add(card, text(this, "사진에서 찾은 음식 · 확인 전\n실제 먹은 음식과 같은 항목을 선택해주세요.", 12, BLUE, false), 2);
        else add(card, text(this, "사진에서 찾은 이름 · " + item.detectedName + "\n" + FoodCatalogSelection.basis(item.selected), 12, MUTED, false), 3);
        if (item.preparationRequired && !confirmed) {
            TextView preparation = text(this, "조리 방법까지 확인해주세요. 삶은 음식과 프라이는 영양정보가 달라요.", 12, MUTED, false);
            preparation.setTag("photo-review-preparation-" + index); add(card, preparation, 6);
        }
        ActionButton choose = button(this, confirmed ? "음식 변경" : "음식 선택", false, () -> chooseFood(item));
        choose.setTag("photo-review-choose-" + index); choose.setEnabled(!state.busy() && !state.writeUncertain); add(card, choose, 8);
        if (confirmed) {
            Field amount = field(this, "먹은 양 (" + FoodCatalogSelection.unit(item.selected) + ")", "기본 중량을 먹은 양에 맞게 조절",
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            amount.input.setTag("photo-review-amount-" + index); amount.input.setText(item.amount);
            amount.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)}); amount.input.setEnabled(!state.busy() && !state.writeUncertain);
            amount.input.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
                public void onTextChanged(CharSequence value, int start, int before, int count) {
                    if (!state.validSession() || state.busy() || state.writeUncertain) return;
                    item.amount = value.toString(); state.dirty = true;
                    amount.error(item.ready() ? null : "먹은 양을 확인해주세요."); updateNutrition();
                    if (save != null) save.setEnabled(state.canSave());
                    View incomplete = screen.root.findViewWithTag("photo-review-incomplete");
                    if (incomplete != null) incomplete.setVisibility(state.review.ready() ? View.GONE : View.VISIBLE);
                }
                public void afterTextChanged(Editable value) { }
            }); add(card, amount.layout, 8);
        }
        add(page, card, 12);
    }
    private void updateNutrition() {
        if (nutrition != null && state.review != null && state.validSession()) {
            nutrition.update(state.review.preview(state.member));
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
        if (state.busy() || state.writeUncertain || !state.contains(item)) return;
        if (item.candidates.isEmpty()) { showSearch(item); return; }
        List<JsonObject> choices = new ArrayList<>(); for (JsonObject value : item.candidates) choices.add(value.deepCopy());
        String[] labels = new String[choices.size() + 1];
        for (int i = 0; i < choices.size(); i++) labels[i] = FoodCatalogSelection.label(choices.get(i));
        labels[labels.length - 1] = "다른 음식 검색";
        String guidance = item.preparationRequired
                ? "조리 방법까지 확인해주세요. 실제 먹은 음식과 같은 조리 항목을 선택해주세요."
                : "사진과 실제 먹은 음식을 비교해 선택해주세요. 사진 인식 결과가 검색 항목과 같다는 뜻은 아니에요.";
        ChoiceSheet.show(this, "음식 확인", guidance, labels, -1, index -> {
            if (!state.contains(item) || state.busy() || state.writeUncertain || !state.validSession()) return;
            if (index == choices.size()) showSearch(item); else select(item, choices.get(index));
        });
    }
    private void select(FoodPhotoReview.Item item, JsonObject chosen) {
        if (!state.contains(item) || !state.validSession() || state.busy() || state.writeUncertain) return;
        try { item.select(chosen); state.dirty = true; state.error = ""; state.emit(); }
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
            invalidSession = true; generation++; cancelCalls(); disposePhoto(); review = null; member = null;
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
            disposePhoto(); capture = cameraSource; review = null;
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
                    try { review = FoodPhotoReview.parse(response); dirty = true; }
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
            cleared = true; generation++; cancelCalls(); worker.shutdownNow(); disposePhoto(); review = null; member = null;
        }
    }
}
