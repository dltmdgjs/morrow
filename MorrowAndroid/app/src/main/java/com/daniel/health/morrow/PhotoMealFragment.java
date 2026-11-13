package com.daniel.health.morrow;

import android.content.ContentResolver;
import android.content.Context;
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
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.data.Jsons.*;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Photo → transmission permission → editable first-candidate calculation → explicit batch save. */
public final class PhotoMealFragment extends Fragment {
    public static final String TAG = "photo-meal";
    private static final String ARG_DATE = "date", ARG_MEAL = "mealType", ARG_INLINE = "inline";
    public interface Host {
        void onPhotoStateChanged();
        /** Optional success metadata, delivered only after the entire batch is confirmed. */
        default void onPhotoSaveFeedback(JsonObject feedback) { }
        void onPhotoFinished(boolean saved, boolean uncertain, LocalDate date);
    }
    public static PhotoMealFragment newInstance(LocalDate date, String meal, boolean inline) {
        PhotoMealFragment fragment = new PhotoMealFragment();
        Bundle arguments = new Bundle(); arguments.putString(ARG_DATE, date.toString());
        arguments.putString(ARG_MEAL, meal); arguments.putBoolean(ARG_INLINE, inline); fragment.setArguments(arguments);
        return fragment;
    }
    private static final String[] MEALS = {"BREAKFAST", "LUNCH", "DINNER", "SNACK"};
    private static final String[] MEAL_LABELS = {"아침", "점심", "저녁", "간식"};
    private Draft state;
    private HealthGateway api;
    private LinearLayout content;
    private boolean inputActive = true, inline, finishDispatched;
    private BottomSheetDialog closeDialog;
    private FoodNutritionCard nutrition;
    private ActionButton save;
    private BottomSheetDialog consentDialog, reanalysisDialog, searchDialog, saveDialog, replacementDialog;
    private Runnable removePhotoConsentObserver;
    private File replacementCapture;
    private CatalogSearch photoSearch;
    private FoodPhotoReview.Item searchingItem;
    private int searchGeneration;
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

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = HealthGateway.get(requireContext());
        state = new ViewModelProvider(this).get(Draft.class);
        inline = getArguments() != null && getArguments().getBoolean(ARG_INLINE, false);
        if (!state.initialized) {
            LocalDate date;
            try { date = LocalDate.parse(requireArguments().getString(ARG_DATE)); }
            catch (Exception invalid) { date = LocalDate.now(); }
            String meal = getArguments() == null ? null : getArguments().getString(ARG_MEAL);
            if (!Arrays.asList(MEALS).contains(meal)) meal = "BREAKFAST";
            state.initialize(api, requireContext().getCacheDir(), date, meal);
        }
    }
    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        content = column(requireContext()); content.setTag("photo-meal-content");
        return content;
    }
    @Override public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        state.changed.observe(getViewLifecycleOwner(), ignored -> {
            if (state.done) { notifyFinished(true, false); return; }
            if (content != null) render();
            notifyHostState();
        });
    }
    @Override public void onStart() {
        super.onStart();
        if (removePhotoConsentObserver != null) removePhotoConsentObserver.run();
        removePhotoConsentObserver = api.observeFoodPhotoConsent(() -> {
            if (state == null || getView() == null || !isAdded()) return;
            state.photoConsentChanged();
            if (content != null) render();
            notifyHostState();
        });
        if (state != null) state.photoConsentChanged();
    }
    @Override public void onResume() {
        super.onResume();
        if (state != null && !state.validSession()) state.invalidateSession();
        else if (state != null) state.photoConsentChanged();
    }
    @Override public void onStop() {
        if (removePhotoConsentObserver != null) removePhotoConsentObserver.run();
        removePhotoConsentObserver = null;
        dismissSearch(); super.onStop();
    }
    @Override public void onDestroyView() {
        closeModals();
        if (state != null) state.discardCapture(replacementCapture);
        replacementCapture = null; nutrition = null; save = null; content = null;
        super.onDestroyView();
    }
    private Context ctx() { return requireContext(); }
    private boolean interactive() {
        return inputActive && content != null && getView() != null && isAdded()
                && getActivity() != null && !requireActivity().isFinishing() && !requireActivity().isDestroyed()
                // Activity results are delivered at Fragment ON_START before its view's ON_START.
                && getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)
                && state != null && state.validSession();
    }
    private void notifyHostState() {
        if (getActivity() instanceof Host) ((Host) getActivity()).onPhotoStateChanged();
    }
    private void notifyFinished(boolean saved, boolean uncertain) {
        if (finishDispatched || getActivity() == null) return;
        if (saved && (state == null || !state.validSession())) return;
        finishDispatched = true;
        if (getActivity() instanceof Host) {
            Host host = (Host) getActivity();
            if (saved && !uncertain) host.onPhotoSaveFeedback(state.recordFeedback == null ? null : state.recordFeedback.deepCopy());
            host.onPhotoFinished(saved, uncertain, state == null ? LocalDate.now()
                    : saved && state.savedDate != null ? state.savedDate : state.date);
        }
    }
    public boolean isInteractionLocked() {
        return state != null && (state.busy() || state.writeUncertain || state.invalidSession || !state.validSession());
    }
    public boolean hasUnsavedDraft() { return state != null && (state.dirty || state.prepared != null || state.review != null); }
    public boolean isWriteUncertain() { return state != null && state.writeUncertain; }
    public void setRecordContext(LocalDate date, String meal) {
        if (state == null || date == null || !Arrays.asList(MEALS).contains(meal) || isInteractionLocked()) return;
        if (date.equals(state.date) && meal.equals(state.meal)) return;
        state.date = date; state.meal = meal; state.dirty = true; state.emit();
    }
    public void setInputActive(boolean active) {
        if (inputActive == active) return;
        inputActive = active;
        if (!active) { hideReviewKeyboard(); closeModals(); }
        else if (content != null && state != null) render();
    }
    public void requestClose() { back(); }
    private void closeModals() {
        dismissSearch();
        if (consentDialog != null) consentDialog.dismiss(); consentDialog = null;
        if (reanalysisDialog != null) reanalysisDialog.dismiss(); reanalysisDialog = null;
        if (saveDialog != null) saveDialog.dismiss(); saveDialog = null;
        if (replacementDialog != null) replacementDialog.dismiss(); replacementDialog = null;
        if (state != null) state.discardCapture(replacementCapture); replacementCapture = null;
        if (closeDialog != null) closeDialog.dismiss(); closeDialog = null;
    }
    private ScrollView parentScroll() {
        ViewParent parent = content == null ? null : content.getParent();
        while (parent != null) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    private void render() {
        if (searchDialog != null && (state.busy() || state.invalidSession || state.writeUncertain || !state.contains(searchingItem))) dismissSearch();
        if (content == null) return;
        ScrollView parent = parentScroll();
        int scroll = parent == null ? 0 : parent.getScrollY();
        content.removeAllViews(); nutrition = null; save = null;
        LinearLayout page = content;
        if (!inline) {
            LinearLayout header = row(ctx());
            IconButton back = new IconButton(ctx(), "back", "사진 입력 나가기", this::back);
            header.addView(back, new LinearLayout.LayoutParams(dp(ctx(), 48), dp(ctx(), 48)));
            TextView heading = text(ctx(), "사진으로 식사 남기기", 21, INK, true);
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1)); add(page, header, 0);
            add(page, text(ctx(), state.review == null ? "사진 속 음식을 확인하고 먹은 양을 조절해주세요." : "기록할 음식을 한 번에 확인하고 양을 조절해주세요.", 14, MUTED, false), 12);
        }
        if (!state.error.isEmpty()) {
            TextView error = text(ctx(), state.error, 14, BLUE, false); error.setTag("photo-error"); add(page, error, 16);
        }
        if (state.invalidSession) { add(page, button(ctx(), "닫기", false, () -> notifyFinished(false, false)), 16); return; }

        if (state.thumbnail != null && !state.thumbnail.isRecycled()) {
            ImageView image = new ImageView(ctx()); image.setImageBitmap(state.thumbnail);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP); image.setContentDescription("선택한 식사 사진");
            image.setTag("photo-thumbnail"); image.setBackground(round(ctx(), SOFT, 20, 0)); image.setClipToOutline(true);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(ctx(), state.review == null ? 210 : 104));
            layout.topMargin = dp(ctx(), state.review == null ? 20 : 12); page.addView(image, layout);
        }
        LinearLayout sources = row(ctx());
        ActionButton select = button(ctx(), state.prepared == null ? "사진 선택" : "사진 바꾸기", false, this::openGallery);
        select.setTag("photo-source-gallery"); select.setEnabled(!state.busy() && !state.writeUncertain);
        ActionButton take = button(ctx(), "촬영", false, this::takePhoto);
        take.setTag("photo-source-camera"); take.setEnabled(!state.busy() && !state.writeUncertain);
        sources.addView(select, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1); right.leftMargin = dp(ctx(), 8);
        sources.addView(take, right);
        ActionButton analyze = null;
        if (state.prepared != null) {
            analyze = button(ctx(), state.analyzing ? "음식 확인 중…" : state.review == null ? "사진 속 음식 찾기" : "다시 분석", state.review == null, this::confirmAnalysis);
            analyze.setTag("photo-analyze"); analyze.setEnabled(!state.busy() && !state.writeUncertain);
        }
        if (state.review != null) {
            select.setTextSize(12); select.setPadding(dp(ctx(), 6), dp(ctx(), 8), dp(ctx(), 6), dp(ctx(), 8));
            take.setTextSize(12); take.setPadding(dp(ctx(), 6), dp(ctx(), 8), dp(ctx(), 6), dp(ctx(), 8));
            if (analyze != null) {
                analyze.setTextSize(12); analyze.setPadding(dp(ctx(), 6), dp(ctx(), 8), dp(ctx(), 6), dp(ctx(), 8));
                LinearLayout.LayoutParams last = new LinearLayout.LayoutParams(0, -2, 1); last.leftMargin = dp(ctx(), 8);
                sources.addView(analyze, last);
            }
        }
        add(page, sources, state.review == null ? 16 : 8);
        if (state.preparing) add(page, text(ctx(), "사진을 준비하고 있어요…", 14, MUTED, false), 12);
        if (state.review == null && analyze != null) {
            add(page, analyze, 10);
            add(page, text(ctx(), "사진만으로 음식과 양을 정확히 알 수는 없어요. 분석 후 확인한 항목만 기록됩니다.", 12, MUTED, false), 10);
        }

        if (!inline) {
            TextView date = text(ctx(), state.date + " 기록", 12, MUTED, false);
            date.setTag("photo-date-context"); date.setContentDescription("기록 날짜 " + state.date); add(page, date, 10);
            SegmentControl meal = segmented(ctx(), MEAL_LABELS, Arrays.asList(MEALS).indexOf(state.meal), index -> {
                if (interactive() && !state.busy() && !state.writeUncertain) { state.meal = MEALS[index]; state.dirty = true; }
            });
            meal.setContentDescription("사진 기록 식사 시간"); meal.setEnabled(!state.busy() && !state.writeUncertain); add(page, meal, 8);
        }
        if (state.review != null) {
            renderReview(page);
            nutrition = new FoodNutritionCard(ctx()); nutrition.setTag("photo-nutrition-preview"); add(page, nutrition, 22); updateNutrition();
            TextView missing = text(ctx(), "음식과 먹은 양을 확인해주세요.", 12, MUTED, false);
            missing.setTag("photo-review-incomplete"); missing.setVisibility(state.review.items.isEmpty() || state.review.ready() ? View.GONE : View.VISIBLE); add(page, missing, 10);
        }
        if (state.hasConfirmedFoods()) {
            save = button(ctx(), state.saving ? "기록 저장 중…" : "선택한 음식 기록 저장", true, this::confirmSave);
            save.setTag("photo-save"); save.setEnabled(state.canSave()); add(page, save, 22);
        }
        if (state.writeUncertain) {
            ActionButton check = button(ctx(), "기록에서 확인하기", false, this::closeForRecordCheck);
            check.setTag("photo-check-records"); add(page, check, 8);
        }
        TextView consentSettings = text(ctx(), "사진 분석 전송 설정", 12, MUTED, false);
        consentSettings.setTag("photo-consent-settings"); consentSettings.setGravity(Gravity.CENTER);
        consentSettings.setMinHeight(dp(ctx(), 48)); consentSettings.setFocusable(true);
        consentSettings.setContentDescription("사진 분석 전송 설정, " + (api.hasFoodPhotoConsent() ? "동의함" : "동의 안 함"));
        consentSettings.setEnabled(!state.saving && !state.writeUncertain && !state.preparing && !state.pickerPending);
        consentSettings.setOnClickListener(ignored -> showPhotoConsentSettings()); add(page, consentSettings, 16);
        if (parent != null) content.post(() -> { if (content != null && parentScroll() == parent) parent.scrollTo(0, scroll); });
    }

    private void renderReview(LinearLayout page) {
        LinearLayout card = column(ctx()); card.setTag("photo-review-card");
        card.setPadding(dp(ctx(), 16), dp(ctx(), 8), dp(ctx(), 8), dp(ctx(), 14));
        card.setBackground(round(ctx(), WHITE, 20, LINE));
        LinearLayout header = row(ctx());
        header.addView(text(ctx(), "기록할 음식 · " + state.review.items.size() + "개", 17, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        ActionButton addFood = button(ctx(), "+ 추가", false, () -> {
            if (!interactive() || state.busy() || state.writeUncertain || state.review == null) return;
            try {
                FoodPhotoReview.Item item = state.review.addManual(); state.expandedItem = item; state.dirty = true;
                state.emit(); showSearch(item);
            } catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
        });
        addFood.setTag("photo-add-food"); addFood.setTone(WHITE, BLUE, 0); addFood.setTextSize(12);
        addFood.setMinimumWidth(dp(ctx(), 48));
        addFood.setPadding(dp(ctx(), 8), 0, dp(ctx(), 8), 0);
        addFood.setEnabled(!state.busy() && !state.writeUncertain && state.review.items.size() < FoodPhotoReview.MAX_ITEMS);
        header.addView(addFood, new LinearLayout.LayoutParams(-2, dp(ctx(), 48))); add(card, header, 0);
        boolean hasDefault = false;
        for (FoodPhotoReview.Item item : state.review.items) if (item.isDefaultSelection()) { hasDefault = true; break; }
        if (hasDefault) {
            TextView defaults = text(ctx(), "첫 번째 검색 결과로 계산했어요. 음식과 양을 눌러 바꿀 수 있어요.", 12, MUTED, false);
            defaults.setTag("photo-review-defaults"); add(card, defaults, 8);
        }
        if (hasRepeatedFoodSelection(state.review)) {
            TextView duplicates = text(ctx(), "같은 음식이 두 번 이상 선택됐어요. 중복이면 하나를 삭제해주세요.", 12, MUTED, false);
            duplicates.setTag("photo-review-duplicates"); add(card, duplicates, 8);
        }
        if (state.review.items.isEmpty()) {
            TextView empty = text(ctx(), "연결할 수 있는 음식을 찾지 못했어요. 다른 사진을 선택해주세요.", 13, MUTED, false);
            empty.setTag("photo-review-empty"); add(card, empty, 8);
        }
        for (int index = 0; index < state.review.items.size(); index++) {
            if (index > 0) {
                View divider = new View(ctx()); divider.setBackgroundColor(LINE);
                card.addView(divider, new LinearLayout.LayoutParams(-1, dp(ctx(), 1)));
            }
            renderItem(card, state.review.items.get(index), index);
        }
        if (!state.review.excludedNames.isEmpty()) {
            List<String> labels = new ArrayList<>();
            for (String name : state.review.excludedNames.subList(0, Math.min(2, state.review.excludedNames.size()))) {
                int length = name.codePointCount(0, name.length());
                labels.add(length > 14 ? name.substring(0, name.offsetByCodePoints(0, 14)) + "…" : name);
            }
            String names = String.join(", ", labels);
            if (state.review.excludedNames.size() > 2) names += " 외";
            TextView excluded = text(ctx(), "연결할 수 없는 음식 " + state.review.excludedNames.size() + "개 제외 · " + names
                    + "\n계산은 표시된 항목 기준입니다.", 11, MUTED, false);
            excluded.setContentDescription("연결할 수 없어 제외된 음식: " + String.join(", ", state.review.excludedNames)
                    + ". 계산은 표시된 항목 기준입니다.");
            excluded.setTag("photo-review-excluded"); add(card, excluded, 10);
        }
        add(page, card, 20);
    }

    private void renderItem(LinearLayout card, FoodPhotoReview.Item item, int index) {
        LinearLayout itemView = column(ctx()); itemView.setTag("photo-review-item-" + index);
        itemView.setPadding(0, dp(ctx(), 6), 0, dp(ctx(), 6));
        LinearLayout line = row(ctx()); line.setMinimumHeight(dp(ctx(), 52));
        boolean confirmed = item.isConfirmed();
        boolean enabled = !state.busy() && !state.writeUncertain;
        LinearLayout details = column(ctx()); details.setGravity(Gravity.CENTER_VERTICAL); details.setMinimumHeight(dp(ctx(), 48));
        details.setTag("photo-review-choose-" + index); details.setClickable(true); details.setFocusable(true);
        details.setEnabled(enabled); details.setOnClickListener(ignored -> chooseFood(item));
        String visibleName = confirmed ? item.displayName(item.selected) : item.detectedName;
        TextView name = text(ctx(), visibleName, 15, INK, true); name.setTag("photo-review-name-" + index);
        name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END); add(details, name, 0);
        TextView status = text(ctx(), itemStatus(item), 11, confirmed && item.ready() ? MUTED : BLUE, false);
        add(details, status, 3);
        details.setContentDescription(visibleName + ", " + status.getText() + ", 눌러 음식 또는 먹은 양 변경");
        line.addView(details, new LinearLayout.LayoutParams(0, -2, 1));

        TextView quantity = text(ctx(), itemQuantity(item), 12, confirmed ? BLUE : MUTED, true);
        quantity.setTag("photo-review-quantity-" + index); quantity.setGravity(Gravity.CENTER);
        quantity.setMinimumHeight(dp(ctx(), 48)); quantity.setMinimumWidth(dp(ctx(), 48)); quantity.setMaxWidth(dp(ctx(), 100)); quantity.setMaxLines(2);
        quantity.setPadding(dp(ctx(), 8), dp(ctx(), 4), dp(ctx(), 8), dp(ctx(), 4));
        quantity.setBackground(round(ctx(), confirmed ? SOFT : BG, 10, 0));
        quantity.setClickable(true); quantity.setFocusable(true); quantity.setEnabled(enabled);
        quantity.setContentDescription(visibleName + ", " + quantity.getText() + (confirmed ? ", 먹은 양 조절" : ", 음식 확인"));
        quantity.setOnClickListener(ignored -> chooseFood(item));
        LinearLayout.LayoutParams quantityLayout = new LinearLayout.LayoutParams(-2, -2); quantityLayout.leftMargin = dp(ctx(), 8);
        line.addView(quantity, quantityLayout);
        IconButton remove = new IconButton(ctx(), "close", visibleName + " 삭제", () -> {
            if (!interactive() || !state.contains(item) || state.busy() || state.writeUncertain) return;
            dismissSearch(); hideReviewKeyboard();
            if (state.expandedItem == item) state.expandedItem = null;
            state.review.items.remove(item); state.dirty = true; state.emit();
        });
        remove.setTag("photo-review-remove-" + index); remove.setEnabled(enabled);
        line.addView(remove, new LinearLayout.LayoutParams(dp(ctx(), 48), dp(ctx(), 48))); add(itemView, line, 0);
        if (state.expandedItem == item) renderItemEditor(itemView, item, index, quantity, status);
        add(card, itemView, 0);
    }

    private void renderItemEditor(LinearLayout parent, FoodPhotoReview.Item item, int index, TextView quantity, TextView status) {
        boolean confirmed = item.isConfirmed();
        boolean enabled = !state.busy() && !state.writeUncertain;
        if (item.preparationRequired && !confirmed) {
            TextView preparation = text(ctx(), "삶은 계란 · 프라이 등 먹은 조리 방법을 선택해주세요.", 12, MUTED, false);
            preparation.setTag("photo-review-preparation-" + index); add(parent, preparation, 6);
        }
        String referenceBasis = confirmed ? item.referenceBasis(item.selected) : "";
        if (!referenceBasis.isEmpty()) {
            TextView basis = text(ctx(), referenceBasis + " · 실제 음식과 먹은 양에 맞게 확인해주세요.", 11, MUTED, false);
            basis.setTag("photo-review-reference-basis-" + index); add(parent, basis, 6);
        }
        if (confirmed) {
            Field amount = field(ctx(), "먹은 양 (" + FoodCatalogSelection.unit(item.selected) + ")", "기본 중량을 먹은 양에 맞게 조절",
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            amount.input.setTag("photo-review-amount-" + index); amount.input.setText(item.amount);
            amount.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(64)}); amount.input.setEnabled(enabled);
            amount.input.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
                public void onTextChanged(CharSequence value, int start, int before, int count) {
                    if (!interactive() || !state.contains(item) || state.busy() || state.writeUncertain) return;
                    item.amount = value.toString(); state.dirty = true;
                    quantity.setText(itemQuantity(item)); status.setText(itemStatus(item));
                    quantity.setContentDescription(str(item.selected, "name") + ", " + quantity.getText() + ", 먹은 양 조절");
                    status.setTextColor(item.ready() ? MUTED : BLUE);
                    amount.error(item.ready() ? null : "먹은 양을 확인해주세요."); updateNutrition();
                    if (save != null) save.setEnabled(state.canSave());
                    View incomplete = content.findViewWithTag("photo-review-incomplete");
                    if (incomplete != null) incomplete.setVisibility(state.review.ready() ? View.GONE : View.VISIBLE);
                }
                public void afterTextChanged(Editable value) { }
            }); add(parent, amount.layout, 8);
        }
        if (!confirmed && item.typeRequired() && !item.catalogChoices().isEmpty()) {
            add(parent, text(ctx(), "음식 종류 선택", 12, BLUE, true), 8);
            LinearLayout kinds = null;
            FoodPhotoReview.CatalogChoice expanded = null;
            for (int choiceIndex = 0; choiceIndex < item.catalogChoices().size(); choiceIndex++) {
                FoodPhotoReview.CatalogChoice group = item.catalogChoices().get(choiceIndex);
                if (group.canonicalFoodId.equals(state.expandedChoiceCanonicalId)) expanded = group;
                if (choiceIndex % 2 == 0) { kinds = row(ctx()); add(parent, kinds, 6); }
                JsonObject reference = item.referenceFor(group);
                ActionButton kind = button(ctx(), group.label + (reference == null ? "" : "\n기본 참고 영양"), false, () -> {
                    if (!interactive() || !state.contains(item) || state.busy() || state.writeUncertain) return;
                    JsonObject currentReference = item.referenceFor(group);
                    if (currentReference != null) select(item, currentReference);
                    else { state.expandedChoiceCanonicalId = group.canonicalFoodId; state.emit(); }
                });
                kind.setTag("photo-review-kind-" + index + "-" + choiceIndex); kind.setTextSize(12);
                kind.setEnabled(enabled); kind.setSelected(group == expanded);
                kind.setTone(group == expanded ? SOFT : BG, group == expanded ? BLUE : INK, 0);
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
                if (choiceIndex % 2 == 1) layout.leftMargin = dp(ctx(), 6);
                kinds.addView(kind, layout);
                if (choiceIndex % 2 == 0 && choiceIndex == item.catalogChoices().size() - 1)
                    kinds.addView(new View(ctx()), new LinearLayout.LayoutParams(0, 1, 1));
            }
            if (expanded != null) {
                add(parent, text(ctx(), expanded.label + " · 영양 기준 선택", 12, MUTED, false), 8);
                renderCandidateChoices(parent, item, index, item.candidatesFor(expanded), true);
            }
        } else {
            if (item.candidates.size() > 1) add(parent, text(ctx(), "다른 항목으로 변경", 12, BLUE, true), 8);
            renderCandidateChoices(parent, item, index, item.candidates, item.profileRequired());
        }
        ActionButton search = button(ctx(), "다른 음식 찾기", false, () -> showSearch(item));
        search.setTag("photo-review-search-" + index); search.setTone(WHITE, MUTED, 0); search.setTextSize(12); search.setEnabled(enabled);
        search.setPadding(dp(ctx(), 6), 0, dp(ctx(), 6), 0); add(parent, search, 4);
    }

    private void renderCandidateChoices(LinearLayout parent, FoodPhotoReview.Item item, int index,
            List<JsonObject> values, boolean compactProfiles) {
        boolean confirmed = item.isConfirmed(), enabled = !state.busy() && !state.writeUncertain;
        LinearLayout candidates = null;
        for (int candidateIndex = 0; candidateIndex < values.size(); candidateIndex++) {
            if (candidateIndex % 2 == 0) { candidates = row(ctx()); add(parent, candidates, 6); }
            JsonObject candidate = values.get(candidateIndex).deepCopy();
            String label = compactProfiles ? "기준 " + (candidateIndex + 1) : item.displayName(candidate);
            ActionButton choice = button(ctx(), label + "\n기본 " + FoodCatalogSelection.defaultAmount(candidate)
                    + " " + FoodCatalogSelection.unit(candidate) + "\n" + FoodCatalogSelection.basis(candidate)
                    + "\n" + FoodCatalogSelection.nutrients(candidate), false,
                    () -> select(item, candidate));
            choice.setTag("photo-review-candidate-" + index + "-" + candidateIndex); choice.setTextSize(12);
            choice.setPadding(dp(ctx(), 8), dp(ctx(), 8), dp(ctx(), 8), dp(ctx(), 8));
            choice.setContentDescription(str(candidate, "name") + ", " + choice.getText());
            boolean selected = confirmed && FoodPhotoReview.masterId(item.selected) == FoodPhotoReview.masterId(candidate);
            choice.setTone(selected ? SOFT : BG, selected ? BLUE : INK, 0); choice.setSelected(selected); choice.setEnabled(enabled);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
            if (candidateIndex % 2 == 1) layout.leftMargin = dp(ctx(), 6);
            candidates.addView(choice, layout);
            if (candidateIndex % 2 == 0 && candidateIndex == values.size() - 1)
                candidates.addView(new View(ctx()), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    private static String itemStatus(FoodPhotoReview.Item item) {
        if (item.isConfirmed()) return item.ready() ? (item.isDefaultSelection() ? "기본 선택 · 변경" : "선택됨 · 변경") : "먹은 양 확인";
        if (item.typeRequired()) return "음식 종류 선택";
        if (item.profileRequired()) return "영양 기준 선택";
        if (item.preparationRequired) return "조리 방법 선택";
        return "음식 선택";
    }
    private static String itemQuantity(FoodPhotoReview.Item item) {
        if (item.isConfirmed()) return item.amount.trim().isEmpty() ? "양 입력" : item.amount.trim() + " " + FoodCatalogSelection.unit(item.selected);
        return "선택";
    }
    private static boolean hasRepeatedFoodSelection(FoodPhotoReview review) {
        if (review == null) return false;
        Set<Long> ids = new HashSet<>();
        for (FoodPhotoReview.Item item : review.items)
            if (item != null && item.isConfirmed() && !ids.add(FoodPhotoReview.masterId(item.selected))) return true;
        return false;
    }
    private void hideReviewKeyboard() {
        View focus = getActivity() == null ? null : requireActivity().getCurrentFocus();
        if (focus != null) {
            InputMethodManager keyboard = (InputMethodManager) ctx().getSystemService(Context.INPUT_METHOD_SERVICE);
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
        if (!interactive() || state.busy() || state.writeUncertain) { if (state != null) state.discardCapture(cameraSource); return; }
        Runnable accept = () -> {
            replacementCapture = null;
            if (interactive() && !state.busy() && !state.writeUncertain) state.prepare(ctx().getApplicationContext().getContentResolver(), uri, cameraSource);
            else state.discardCapture(cameraSource);
        };
        if (state.review != null && !state.review.items.isEmpty()) {
            replacementCapture = cameraSource;
            replacementDialog = ConfirmSheet.show(ctx(), "사진을 바꿀까요?", "확인 중인 음식과 먹은 양은 초기화됩니다.", "사진 바꾸기", "유지", false, accept,
                    () -> { state.discardCapture(cameraSource); replacementCapture = null; });
            replacementDialog.setOnCancelListener(ignored -> { state.discardCapture(cameraSource); replacementCapture = null; });
        }
        else accept.run();
    }
    private void openGallery() {
        if (!interactive() || state.busy() || state.writeUncertain) return;
        state.pickerPending = true; state.emit();
        try { gallery.launch("image/*"); }
        catch (Exception unavailable) { state.pickerPending = false; state.error = "사진 선택을 열지 못했어요. 촬영을 이용해주세요."; state.emit(); }
    }
    private void takePhoto() {
        if (!interactive() || state.busy() || state.writeUncertain) return;
        try {
            state.discardCapture(state.capture); state.capture = FoodPhotoImage.createCapture(state.cache);
            state.pickerPending = true; state.emit();
            camera.launch(FileProvider.getUriForFile(ctx(), BuildConfig.APPLICATION_ID + ".mealphotos", state.capture));
        } catch (Exception unavailable) {
            state.pickerPending = false; state.discardCapture(state.capture); state.error = "카메라를 열지 못했어요. 사진 선택을 이용해주세요."; state.emit();
        }
    }
    private void confirmAnalysis() {
        if (!interactive() || state.busy() || state.prepared == null || state.writeUncertain) return;
        if (consentDialog != null && consentDialog.isShowing()) return;
        if (!api.hasFoodPhotoConsent()) { showPhotoConsent(true); return; }
        if (state.review == null) { state.analyze(api); return; }
        if (reanalysisDialog != null && reanalysisDialog.isShowing()) return;
        final int generation = state.generation;
        final long memberId = api.memberId(); final BooleanSupplier session = api.sessionValidity();
        reanalysisDialog = ConfirmSheet.show(ctx(), "다시 분석할까요?",
                "선택한 음식과 먹은 양이 초기화됩니다. 현재 선택을 유지하려면 취소해주세요.",
                "다시 분석", "취소", false, () -> {
                    if (validConsentDialog(generation, memberId, session) && api.hasFoodPhotoConsent()) state.analyze(api);
                });
    }
    private boolean validConsentDialog(int generation, long memberId, BooleanSupplier session) {
        return interactive() && generation == state.generation && memberId == api.memberId()
                && session.getAsBoolean() && !state.saving && !state.writeUncertain;
    }
    private void showPhotoConsent(boolean analyzeAfterGrant) {
        if (!interactive() || state.busy() || state.writeUncertain) return;
        if (consentDialog != null && consentDialog.isShowing()) return;
        final int generation = state.generation;
        final long memberId = api.memberId(); final BooleanSupplier session = api.sessionValidity();
        boolean resetsSelection = analyzeAfterGrant && state.review != null;
        // Photo permission is independent of location/dining consent and remembered only after durable grant.
        String description = "음식 이름을 찾기 위해 선택한 사진을 우리 서버와 OpenAI로 보냅니다. 건강 목표와 기존 기록은 함께 보내지 않아요.\n\n사람이나 개인정보가 보이는 사진은 다른 사진으로 바꿔주세요. 동의는 이 기기의 현재 계정에 저장하며, 사진 분석 전송 설정에서 해제할 수 있어요. 사진은 분석 버튼을 눌렀을 때만 전송되고, 기록은 별도로 저장해야 합니다.";
        if (resetsSelection) description += "\n\n다시 분석하면 선택한 음식과 먹은 양이 초기화됩니다.";
        consentDialog = ConfirmSheet.show(ctx(), "음식 사진 분석", description,
                analyzeAfterGrant ? "동의하고 분석" : "동의하기", "취소", false, () -> {
                    if (!validConsentDialog(generation, memberId, session) || state.busy()) return;
                    if (!api.grantFoodPhotoConsent(session)) {
                        state.error = "사진 분석 동의를 저장하지 못했어요. 다시 시도해주세요."; state.emit(); return;
                    }
                    if (!validConsentDialog(generation, memberId, session)) return;
                    if (analyzeAfterGrant && state.prepared != null) state.analyze(api); else state.emit();
                });
    }
    private void showPhotoConsentSettings() {
        if (!interactive() || state.saving || state.writeUncertain || state.preparing || state.pickerPending) return;
        if (consentDialog != null && consentDialog.isShowing()) return;
        if (!api.hasFoodPhotoConsent()) { showPhotoConsent(false); return; }
        final int generation = state.generation;
        final long memberId = api.memberId(); final BooleanSupplier session = api.sessionValidity();
        consentDialog = ConfirmSheet.show(ctx(), "음식 사진 분석 전송",
                "음식 사진의 서버·OpenAI 전송에 동의한 상태예요. 해제하면 진행 중인 사진 분석을 중단하고 다음 분석부터 다시 동의를 받습니다. 이미 전송한 사진은 되돌릴 수 없어요. 식사 기록과 다른 동의 설정은 변경하지 않습니다.",
                "동의 해제", "유지하기", false, () -> {
                    if (!validConsentDialog(generation, memberId, session)) return;
                    boolean saved = api.revokeFoodPhotoConsent(session);
                    state.photoConsentChanged();
                    if (!saved) state.error = "사진 전송은 중단했지만 동의 설정을 저장하지 못했어요. 다시 확인해주세요.";
                    state.emit();
                });
    }
    private void chooseFood(FoodPhotoReview.Item item) {
        if (!interactive() || state.busy() || state.writeUncertain || !state.contains(item)) return;
        dismissSearch(); hideReviewKeyboard();
        state.expandedChoiceCanonicalId = null;
        state.expandedItem = state.expandedItem == item ? null : item; state.emit();
    }
    private void select(FoodPhotoReview.Item item, JsonObject chosen) {
        if (!interactive() || !state.contains(item) || state.busy() || state.writeUncertain) return;
        try {
            // The model preserves an edited quantity when the same item is explicitly chosen again.
            item.select(chosen);
            hideReviewKeyboard(); state.expandedItem = null; state.expandedChoiceCanonicalId = null;
            state.dirty = true; state.error = ""; state.emit();
        }
        catch (FoodPhotoReview.Invalid invalid) { state.error = invalid.getMessage(); state.emit(); }
    }
    private void showSearch(FoodPhotoReview.Item item) {
        if (!interactive() || !state.contains(item) || state.busy() || state.writeUncertain) return;
        dismissSearch();
        LinearLayout body = column(ctx()); body.setPadding(dp(ctx(), 24), dp(ctx(), 20), dp(ctx(), 24), dp(ctx(), 36));
        body.setBackground(round(ctx(), WHITE, 24, 0)); add(body, text(ctx(), "음식 검색", 22, INK, true), 0);
        if (item.preparationRequired) add(body, text(ctx(), "조리 방법까지 확인해주세요. 실제 먹은 음식과 같은 항목을 선택해야 해요.", 13, MUTED, false), 10);
        Field query = field(ctx(), "음식 이름", "먹은 음식 검색", InputType.TYPE_CLASS_TEXT);
        query.input.setTag("photo-search-query"); query.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(100)});
        if (!"직접 추가".equals(item.detectedName)) query.input.setText(item.detectedName);
        add(body, query.layout, 20);
        final int generation = state.generation;
        final int searchToken = searchGeneration;
        BooleanSupplier active = () -> interactive() && state.generation == generation
                && searchToken == searchGeneration && searchDialog != null && searchDialog.isShowing()
                && state.validSession() && state.contains(item) && !state.busy() && !state.writeUncertain;
        CatalogSearchResults results = new CatalogSearchResults(ctx(), "photo-search", true, chosen -> {
            if (!active.getAsBoolean()) return;
            JsonObject clean = FoodPhotoReview.validatedCandidate(chosen);
            if (clean == null) return;
            dismissSearch(); select(item, clean);
        }, () -> { if (photoSearch != null) photoSearch.retry(); });
        add(body, results, 12);
        add(body, text(ctx(), "영양정보가 확인된 음식을 선택해주세요.", 12, MUTED, false), 10);
        ScrollView wrapper = new ScrollView(ctx()); wrapper.addView(body); wrapper.setVerticalScrollBarEnabled(false);
        wrapper.setNestedScrollingEnabled(false);
        BottomSheetDialog dialog = new BottomSheetDialog(ctx()); dialog.setContentView(wrapper);
        dialog.getBehavior().setDraggable(false);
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
        searchGeneration++;
        CatalogSearch controller = photoSearch; photoSearch = null; searchingItem = null;
        if (controller != null) controller.close();
        BottomSheetDialog dialog = searchDialog; searchDialog = null;
        if (dialog != null) { dialog.setOnDismissListener(null); dialog.dismiss(); }
    }
    private void confirmSave() {
        if (!interactive() || !state.canSave()) return;
        if (saveDialog != null && saveDialog.isShowing()) return;
        try { state.review.buildPayload(state.date, state.meal); }
        catch (IllegalArgumentException invalid) { state.error = invalid.getMessage(); state.emit(); return; }
        saveDialog = ConfirmSheet.show(ctx(), "선택한 음식을 기록할까요?",
                state.date + " · " + MEAL_LABELS[Arrays.asList(MEALS).indexOf(state.meal)] + "에 " + state.review.items.size() + "개 음식을 추가합니다.\n기존 기록은 변경하지 않아요."
                        + (hasRepeatedFoodSelection(state.review) ? "\n\n같은 음식이 여러 번 선택되어 있어요. 중복이 아닌지 확인해주세요." : ""),
                "기록 저장", "계속 확인", false, () -> { if (interactive()) state.save(api); });
    }
    private void back() {
        if (state == null) { notifyFinished(false, false); return; }
        if (state.saving) { Toast.makeText(ctx(), "저장 결과를 기다려주세요.", Toast.LENGTH_SHORT).show(); return; }
        if (state.writeUncertain) { closeForRecordCheck(); return; }
        if (state.invalidSession) { notifyFinished(false, false); return; }
        if (closeDialog != null && closeDialog.isShowing()) return;
        if (state.dirty || state.preparing || state.analyzing) closeDialog = ConfirmSheet.show(ctx(), "사진 입력을 그만둘까요?", "확인 중인 음식과 사진은 저장되지 않습니다.", "나가기", "계속 확인", false,
                () -> { if (getActivity() != null && !requireActivity().isFinishing()) notifyFinished(false, false); });
        else notifyFinished(false, false);
    }
    private void closeForRecordCheck() {
        // The host reloads records; this never claims an ambiguous write succeeded.
        notifyFinished(false, true);
    }

    /** Account-scoped transient draft only. Nothing sensitive is written to saved-state bundles. */
    public static final class Draft extends ViewModel {
        final MutableLiveData<Integer> changed = new MutableLiveData<>(0);
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        final Handler main = new Handler(Looper.getMainLooper());
        boolean initialized, preparing, analyzing, saving, pickerPending, done, invalidSession, writeUncertain, dirty, cleared;
        int generation;
        LocalDate date, savedDate; String meal, error = "";
        File cache, capture;
        FoodPhotoImage.Prepared prepared;
        Bitmap thumbnail;
        FoodPhotoReview review;
        FoodPhotoReview.Item expandedItem;
        String expandedChoiceCanonicalId;
        JsonObject member, recordFeedback;
        BooleanSupplier session;
        BooleanSupplier analysisConsent;
        Call<?> analyzeCall, saveCall;
        void initialize(HealthGateway gateway, File cache, LocalDate date, String meal) {
            this.cache = cache; this.date = date; this.meal = meal; session = gateway.sessionValidity();
            JsonObject cached = gateway.currentMember(); member = cached == null ? null : cached.deepCopy(); initialized = true;
        }
        boolean validSession() { try { return !cleared && !invalidSession && session != null && session.getAsBoolean(); } catch (RuntimeException invalid) { return false; } }
        boolean busy() { return preparing || analyzing || saving || pickerPending; }
        boolean contains(FoodPhotoReview.Item item) { return item != null && review != null && review.items.contains(item); }
        /** Reveal save for selected foods; an invalid portion keeps that stage visible, but disabled. */
        boolean hasConfirmedFoods() {
            if (review == null || review.items.isEmpty() || review.items.size() > FoodPhotoReview.MAX_ITEMS) return false;
            for (FoodPhotoReview.Item item : review.items) if (item == null || !item.isConfirmed()) return false;
            return true;
        }
        boolean canSave() { return validSession() && !busy() && !writeUncertain && review != null && review.ready(); }
        void emit() { if (!cleared) changed.setValue(changed.getValue() == null ? 0 : changed.getValue() + 1); }
        boolean active(int token) { if (cleared || token != generation) return false; if (!validSession()) { invalidateSession(); return false; } return true; }
        void invalidateSession() {
            if (cleared || invalidSession) return;
            invalidSession = true; generation++; cancelCalls(); disposePhoto(); review = null; expandedItem = null; member = null;
            recordFeedback = null; savedDate = null;
            analysisConsent = null;
            preparing = analyzing = saving = pickerPending = false; error = "로그인 상태가 바뀌었어요. 사진 입력을 다시 시작해주세요."; emit();
        }
        /** Withdrawal invalidates only an analysis, never a separate record save or an edited local draft. */
        void photoConsentChanged() {
            if (cleared || invalidSession) return;
            if (!validSession()) { invalidateSession(); return; }
            if (!analyzing || analysisConsent == null || analysisConsent.getAsBoolean()) return;
            generation++;
            if (analyzeCall != null) analyzeCall.cancel();
            analyzeCall = null; analysisConsent = null; analyzing = false;
            error = "사진 분석 동의가 해제되어 분석을 중단했어요. 전송 설정에서 다시 동의할 수 있어요.";
            emit();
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
            if (!gateway.hasFoodPhotoConsent()) {
                error = "사진 분석 전송에 먼저 동의해주세요."; emit(); return;
            }
            final BooleanSupplier consent = gateway.foodPhotoConsentValidity();
            analysisConsent = consent;
            int token = ++generation; analyzing = true; error = ""; emit();
            Call<?> issued = gateway.analyzeFoodPhoto(prepared.file, new HealthGateway.Callback<JsonObject>() {
                public void onSuccess(JsonObject response) {
                    if (!active(token)) return;
                    analyzing = false; analyzeCall = null; analysisConsent = null;
                    if (!consent.getAsBoolean()) {
                        error = "동의가 변경되어 사진 분석 결과를 표시하지 않았어요."; emit(); return;
                    }
                    try { review = FoodPhotoReview.parse(response); expandedItem = null; dirty = true; }
                    catch (FoodPhotoReview.Invalid invalid) { error = invalid.getMessage(); }
                    emit();
                }
                public void onError(ApiError failure) {
                    if (!active(token)) return;
                    analyzing = false; analyzeCall = null; analysisConsent = null; error = failure.message; emit();
                }
            });
            if (active(token) && analyzing) analyzeCall = issued; else if (issued != null) issued.cancel();
        }
        void save(HealthGateway gateway) {
            if (!canSave()) return;
            JsonObject payload;
            try { payload = review.buildPayload(date, meal); }
            catch (IllegalArgumentException invalid) { error = invalid.getMessage(); emit(); return; }
            int token = ++generation; int expected = review.items.size();
            final LocalDate requestedDate = date; final String requestedMeal = meal;
            saving = true; error = ""; emit();
            Call<?> issued = gateway.createFoodsFromMasterBatch(payload, new HealthGateway.Callback<JsonArray>() {
                public void onSuccess(JsonArray result) {
                    if (!active(token)) return;
                    saving = false; saveCall = null;
                    completeSavedBatch(result, expected, requestedDate, requestedMeal); emit();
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
        /** Retain one batch result across view observers; malformed/partial writes never celebrate. */
        void completeSavedBatch(JsonArray result, int expected, LocalDate requestedDate, String requestedMeal) {
            if (done) return;
            boolean confirmed = expected > 0 && requestedDate != null && requestedMeal != null
                    && result != null && result.size() == expected;
            JsonObject feedback = null;
            Set<Long> recordIds = new HashSet<>();
            if (confirmed) for (JsonElement value : result) {
                try {
                    JsonObject record = value.getAsJsonObject();
                    long recordId = positiveRecordIdentifier(record, "id");
                    confirmed &= recordId > 0 && recordIds.add(recordId) && positiveRecordIdentifier(record, "foodMasterId") > 0
                            && requestedDate.toString().equals(str(record, "date")) && requestedMeal.equals(str(record, "mealType"));
                    if (feedback == null && object(record, "recordFeedback") != null)
                        feedback = object(record, "recordFeedback").deepCopy();
                } catch (RuntimeException invalid) { confirmed = false; }
            }
            if (confirmed) { recordFeedback = feedback; savedDate = requestedDate; done = true; }
            else uncertainWrite();
        }
        private static long positiveRecordIdentifier(JsonObject record, String key) {
            JsonElement field = record.get(key);
            if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber()) return 0;
            long value = field.getAsBigDecimal().longValueExact(); return value > 0 ? value : 0;
        }
        private void uncertainWrite() {
            recordFeedback = null; savedDate = null;
            writeUncertain = true; error = "저장 결과를 확인하지 못했어요. 다시 저장하지 말고 기록 화면에서 저장 여부를 확인해주세요.";
        }
        private void cancelCalls() {
            if (analyzeCall != null) analyzeCall.cancel(); if (saveCall != null) saveCall.cancel(); analyzeCall = saveCall = null;
            analysisConsent = null;
        }
        @Override protected void onCleared() {
            cleared = true; generation++; cancelCalls(); worker.shutdownNow(); disposePhoto(); review = null; expandedItem = null; member = null;
        }
    }
}
