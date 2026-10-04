package com.daniel.health.morrow;

import android.app.Application;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModelProvider;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.remote.MenuBoardComparisonResult;
import com.daniel.health.morrow.remote.MenuBoardSubmission;
import com.daniel.health.morrow.ui.ConfirmSheet;
import com.daniel.health.morrow.ui.IconView;
import com.daniel.health.morrow.ui.LoadingDotsView;
import com.daniel.health.morrow.ui.menu.MenuBoardRecognizer;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Local photo reading followed by a separate, per-submission menu/record disclosure. No Places extras. */
public final class MenuBoardActivity extends AppCompatActivity {
    private MenuBoardState state;
    private HealthGateway api;
    private MenuBoardRecognizer recognizer;
    private MenuBoardRecognizer.Cancellable reading;
    private ActivityResultLauncher<String> choosePhoto;
    private ActivityResultLauncher<Intent> takePhoto;
    private Screen screen;
    private Field names;
    private ToggleRow confirmation;
    private ActionButton cameraButton, photoButton, compareButton, stopButton;
    private TextView count, status;
    private LoadingDotsView loading;
    private LinearLayout results;
    private BottomSheetDialog disclosure;
    private boolean syncing, resumed;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        api = HealthGateway.get(this);
        state = new ViewModelProvider(this).get(MenuBoardState.class);
        state.attach(api);
        state.cleanOldCaptures();
        recognizer = new MenuBoardRecognizer(this);
        choosePhoto = registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
            if (!state.acceptMedia(Media.PICKER, api)) return;
            if (uri != null) readPhoto(uri);
            else render();
        });
        takePhoto = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (!state.acceptMedia(Media.CAMERA, api)) return;
            if (result.getResultCode() == RESULT_OK && state.capture != null) {
                readPhoto(FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".menu-board.files", state.capture));
            } else { state.removeCapture(); render(); }
        });
        build();
        state.changed.observe(this, ignored -> render());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { leave(); }
        });
    }

    private void build() {
        screen = screen(this);
        screen.root.setSaveEnabled(false); screen.root.setSaveFromParentEnabled(false);
        screen.scroll.setSaveEnabled(false); screen.content.setSaveEnabled(false);
        LinearLayout page = screen.content, header = row(this);
        LinearLayout back = row(this); back.setGravity(Gravity.CENTER);
        back.addView(new IconView(this, "arrow-left", INK), new LinearLayout.LayoutParams(dp(this, 22), dp(this, 22)));
        back.setMinimumHeight(dp(this, 48)); back.setFocusable(true); back.setContentDescription("주변 식당으로 돌아가기");
        back.setTag("menu-board-back"); back.setOnClickListener(view -> leave());
        header.addView(back, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));
        header.addView(text(this, "메뉴판으로 비교", 20, INK, true)); page.addView(header);
        TextView heading = text(this, "메뉴를 보고,\n내 기록과 비교하세요", 27, INK, true);
        ViewCompat.setAccessibilityHeading(heading, true); add(page, heading, 24);
        add(page, text(this, "직접 찍은 메뉴판을 읽거나 메뉴명을 입력하세요.\n사진은 기기에서만 읽고, 수정한 메뉴명만 비교에 사용해요.", 14, MUTED, false), 12);

        LinearLayout source = card();
        source.addView(text(this, "1 · 메뉴 가져오기", 14, INK, true));
        LinearLayout actions = row(this);
        cameraButton = button(this, "직접 촬영", false, this::capture);
        cameraButton.setTag("menu-board-camera");
        photoButton = button(this, "내 사진 선택", false, this::pick);
        photoButton.setTag("menu-board-photo");
        actions.addView(cameraButton, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1); right.leftMargin = dp(this, 8);
        actions.addView(photoButton, right); add(source, actions, 10);
        add(source, text(this, "지도 앱 캡처·다른 사람이 올린 사진은 사용하지 마세요. 사진 없이 아래에 직접 입력해도 돼요.", 12, MUTED, false), 8);
        add(page, source, 24);

        LinearLayout edit = card(); edit.addView(text(this, "2 · 메뉴명 확인", 14, INK, true));
        add(edit, text(this, "가격·전화번호·주소는 지우고, 실제 메뉴명만 한 줄에 하나씩 남겨주세요. 읽기 결과는 틀릴 수 있어요.", 12, MUTED, false), 8);
        names = field(this, "메뉴명", "예: 닭구이 정식\n버섯 비빔밥", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        names.layout.setHintAnimationEnabled(false);
        names.input.setSingleLine(false); names.input.setMinLines(4); names.input.setMaxLines(8);
        names.input.setGravity(Gravity.TOP | Gravity.START); names.input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        names.input.setTag("menu-board-names"); names.input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        names.input.setText(state.draft); add(edit, names.layout, 14);
        names.input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) { if (!syncing) state.edit(value.toString()); }
        });
        count = text(this, "최대 20개 · 메뉴명당 80자", 11, MUTED, false); count.setTag("menu-board-count"); add(edit, count, 8);
        confirmation = toggle(this, "실제 메뉴명인지 확인했어요", state.confirmed, checked -> { state.confirmed = checked; state.emit(); });
        confirmation.setTag("menu-board-confirmed"); add(edit, confirmation, 10); add(page, edit, 14);

        LinearLayout feedback = row(this);
        loading = new LoadingDotsView(this); feedback.addView(loading, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));
        status = text(this, "", 13, MUTED, false); status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTag("menu-board-status");
        LinearLayout.LayoutParams copy = new LinearLayout.LayoutParams(0, -2, 1); copy.leftMargin = dp(this, 8);
        feedback.addView(status, copy); add(page, feedback, 16);
        compareButton = button(this, "내 기록으로 비교", true, this::requestComparison);
        compareButton.setTag("menu-board-compare"); add(page, compareButton, 14);
        stopButton = button(this, "중단", false, () -> { cancelReading(); state.stop(); state.removeCapture(); });
        stopButton.setTag("menu-board-stop"); add(page, stopButton, 4);
        add(page, text(this, "메뉴명 기준 참고예요. 열량·탄단지·분량은 추정하지 않으며, 공식 메뉴 자료로 등록하거나 기록을 저장하지 않아요.", 12, MUTED, false), 14);
        results = column(this); results.setTag("menu-board-results"); add(page, results, 20);
    }

    private LinearLayout card() {
        LinearLayout card = column(this); card.setPadding(dp(this, 16), dp(this, 16), dp(this, 16), dp(this, 16));
        card.setBackground(round(this, WHITE, 18, LINE)); card.setSaveEnabled(false); return card;
    }

    private void render() {
        if (screen == null || isFinishing() || isDestroyed()) return;
        syncing = true;
        if (!names.input.getText().toString().equals(state.draft)) { names.input.setText(state.draft); names.input.setSelection(names.input.length()); }
        confirmation.setChecked(state.confirmed);
        boolean valid = false; int size = 0; String validationError = null;
        try { size = MenuBoardSubmission.validatedNames(state.draft).size(); valid = true; }
        catch (IllegalArgumentException invalid) { if (!state.draft.trim().isEmpty()) validationError = invalid.getMessage(); }
        names.error(validationError);
        count.setText(valid ? getString(R.string.menu_board_count, size) : getString(R.string.menu_board_count_empty));
        names.input.setEnabled(!state.busy() && !state.mediaPending); confirmation.setEnabled(!state.busy() && !state.mediaPending);
        cameraButton.setEnabled(resumed && !state.busy() && !state.mediaPending);
        photoButton.setEnabled(resumed && !state.busy() && !state.mediaPending);
        compareButton.setEnabled(resumed && !state.busy() && !state.mediaPending && valid && state.confirmed);
        compareButton.setText(state.stage == Stage.COMPARING ? "비교 중…" : state.result == null ? "내 기록으로 비교" : "다시 비교");
        loading.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        stopButton.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        status.setText(state.message);
        status.setVisibility(state.message.isEmpty() ? View.GONE : View.VISIBLE);
        results.removeAllViews();
        if (state.result != null && "COMPARED".equals(state.result.status)) {
            TextView title = text(this, "참고할 메뉴", 20, INK, true); ViewCompat.setAccessibilityHeading(title, true); results.addView(title);
            add(results, text(this, "확인한 메뉴명과 비교 시점의 기록을 참고했어요. 실제 재료·판매 여부는 식당에서 확인하세요.", 12, MUTED, false), 8);
            for (int index = 0; index < state.result.selections.size(); index++) {
                MenuBoardComparisonResult.Selection choice = state.result.selections.get(index);
                LinearLayout option = card(); option.setTag("menu-board-selection");
                option.addView(text(this, "메뉴명 기준 참고 · " + (index + 1) + "순위", 11, BLUE, true));
                add(option, text(this, state.submitted.get(choice.menuIndex), 19, INK, true), 8);
                for (String reason : choice.reasons) add(option, text(this, reason, 13, INK, false), 8);
                for (String limit : choice.limitations) add(option, text(this, limit, 11, MUTED, false), 8);
                add(results, option, 12);
            }
        }
        syncing = false;
    }

    private void pick() {
        if (!resumed || state.busy() || state.mediaPending) return;
        final int revision = state.generation;
        disclosure = ConfirmSheet.show(this, "직접 촬영한 메뉴판", "본인이 직접 촬영한 메뉴판만 선택해주세요. 지도 앱 캡처나 타인이 게시한 사진은 사용하지 않습니다.\n\n사진은 기기에서 읽고 서버에 업로드하지 않아요. 읽은 메뉴명은 전송 전에 직접 수정·확인할 수 있어요.",
                "내 사진 선택", "취소", false, () -> {
                    if (!resumed || revision != state.generation || !state.sameAccount(api)) return;
                    state.beginMedia(Media.PICKER);
                    try { choosePhoto.launch("image/*"); }
                    catch (RuntimeException unavailable) { state.clearMedia(); state.fail("사진 선택을 열지 못했어요. 메뉴명을 직접 입력할 수 있어요."); }
                });
    }

    private void capture() {
        if (!resumed || state.busy() || state.mediaPending) return;
        try {
            state.removeCapture();
            File directory = new File(getCacheDir(), "menu-board-captures");
            if (!directory.exists() && !directory.mkdirs()) throw new IOException("Private camera cache unavailable");
            state.capture = File.createTempFile("capture-", ".jpg", directory);
            Uri uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".menu-board.files", state.capture);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("menu-board", uri));
            state.beginMedia(Media.CAMERA); takePhoto.launch(intent);
        } catch (RuntimeException | IOException unavailable) {
            state.clearMedia(); state.removeCapture(); state.fail("카메라를 열지 못했어요. 내 사진을 선택하거나 메뉴명을 직접 입력할 수 있어요.");
        }
    }

    private void readPhoto(Uri uri) {
        state.clearMedia(); cancelReading(); state.stopRequest(); state.generation++;
        final int generation = state.generation;
        state.stage = Stage.READING; state.confirmed = false; state.result = null;
        state.message = "기기에서 메뉴판을 읽고 있어요…"; state.emit();
        reading = recognizer.recognize(uri, new MenuBoardRecognizer.Callback() {
            @Override public void success(List<String> candidates) {
                if (isDestroyed() || generation != state.generation || !state.sameAccount(api)) return;
                state.removeCapture(); reading = null;
                state.edit(String.join("\n", candidates));
                state.message = "메뉴명 후보 " + candidates.size() + "개를 읽었어요. 실제 메뉴명인지 확인하고 가격·불필요한 문구는 지워주세요."; state.emit();
            }
            @Override public void failure(String message) {
                if (isDestroyed() || generation != state.generation || !state.sameAccount(api)) return;
                state.removeCapture(); reading = null;
                state.fail(message);
            }
        });
    }

    private void requestComparison() {
        if (!resumed || state.busy() || state.mediaPending || !state.confirmed || !state.sameAccount(api)) return;
        List<String> selected;
        try { selected = MenuBoardSubmission.validatedNames(state.draft); }
        catch (IllegalArgumentException invalid) { state.fail(invalid.getMessage()); return; }
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(names.input.getWindowToken(), 0);
        final int generation = state.generation;
        disclosure = ConfirmSheet.show(this, "메뉴명과 기록 비교", "확인한 메뉴 " + selected.size() + "개:\n" + String.join("\n", selected)
                + "\n\n이 메뉴명과 저장한 하루 목표, 오늘·최근 식사 기록의 영양 요약을 서버를 통해 OpenAI에 보냅니다. 사진·위치·식당명·이메일·체중은 보내지 않아요.\n\n"
                + "동의는 이번 비교에만 적용돼요. 메뉴명만으로 실제 영양·재료·알레르기 안전성을 확인할 수 없으며, 비교를 중단해도 이미 전송된 자료를 회수하는 것은 아닙니다.",
                "동의하고 비교", "취소", false, () -> {
                    if (!resumed || generation != state.generation || !state.confirmed || !state.sameAccount(api)) return;
                    state.compare(api, selected);
                });
    }

    private void cancelReading() {
        if (reading != null) reading.cancel(); reading = null;
    }

    private void leave() { cancelReading(); state.stopRequest(); state.clearMedia(); state.removeCapture(); finish(); }
    @Override protected void onResume() { super.onResume(); resumed = true; state.attach(api); render(); }
    @Override protected void onPause() {
        resumed = false;
        if (disclosure != null) disclosure.dismiss(); disclosure = null;
        if (state.busy()) { cancelReading(); state.stop(); state.removeCapture(); }
        if (state.pendingMedia != Media.CAMERA) state.removeCapture();
        super.onPause();
    }
    @Override protected void onStop() {
        super.onStop();
    }
    @Override protected void onDestroy() { cancelReading(); recognizer.close(); super.onDestroy(); }

    enum Stage { IDLE, READING, COMPARING, COMPLETE, ERROR, STOPPED }
    enum Media { NONE, PICKER, CAMERA }

    public static final class MenuBoardState extends AndroidViewModel {
        final MutableLiveData<Integer> changed = new MutableLiveData<>(0);
        String draft = "", message = "";
        boolean confirmed, mediaPending, attached;
        int generation, mediaGeneration;
        Media pendingMedia = Media.NONE;
        long owner;
        BooleanSupplier session;
        Stage stage = Stage.IDLE;
        File capture;
        Call<?> request;
        List<String> submitted = java.util.Collections.emptyList();
        MenuBoardComparisonResult result;
        public MenuBoardState(@NonNull Application application) { super(application); }
        void attach(HealthGateway api) {
            if (attached && sameAccount(api)) return;
            stopRequest(); clearMedia(); removeCapture(); generation++; draft = ""; confirmed = false;
            result = null; submitted = java.util.Collections.emptyList(); stage = Stage.IDLE; message = "";
            owner = api.memberId(); session = api.hasSession() ? api.sessionValidity() : null; attached = true;
        }
        boolean sameAccount(HealthGateway api) { return attached && owner == api.memberId() && (session == null ? !api.hasSession() : session.getAsBoolean()); }
        boolean busy() { return stage == Stage.READING || stage == Stage.COMPARING; }
        void edit(String value) { stopRequest(); clearMedia(); removeCapture(); generation++; draft = value; confirmed = false; result = null; submitted = java.util.Collections.emptyList(); stage = Stage.IDLE; message = ""; emit(); }
        void beginMedia(Media kind) { pendingMedia = kind; mediaPending = true; mediaGeneration = generation; emit(); }
        void clearMedia() { pendingMedia = Media.NONE; mediaPending = false; }
        boolean acceptMedia(Media kind, HealthGateway api) {
            if (!mediaPending || pendingMedia != kind || mediaGeneration != generation || !sameAccount(api)) return false;
            clearMedia(); return true;
        }
        void fail(String copy) { stage = Stage.ERROR; message = copy; emit(); }
        void emit() { changed.setValue(changed.getValue() == null ? 1 : changed.getValue() + 1); }
        void stopRequest() { if (request != null) request.cancel(); request = null; }
        void stop() { stopRequest(); generation++; stage = Stage.STOPPED; message = "중단했어요. 메뉴를 확인한 뒤 다시 시도할 수 있어요."; emit(); }
        void removeCapture() {
            if (capture != null) {
                try {
                    Uri uri = FileProvider.getUriForFile(getApplication(), BuildConfig.APPLICATION_ID + ".menu-board.files", capture);
                    getApplication().revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (RuntimeException ignored) { }
                capture.delete(); capture = null;
            }
        }
        void cleanOldCaptures() {
            File directory = new File(getApplication().getCacheDir(), "menu-board-captures");
            File[] files = directory.listFiles();
            if (files == null) return;
            long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
            int checked = 0;
            for (File file : files) {
                if (++checked > 200) break;
                if (!file.equals(capture) && file.getName().startsWith("capture-") && file.getName().endsWith(".jpg")
                        && file.isFile() && file.lastModified() > 0 && file.lastModified() < cutoff) {
                    try {
                        Uri uri = FileProvider.getUriForFile(getApplication(), BuildConfig.APPLICATION_ID + ".menu-board.files", file);
                        getApplication().revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    } catch (RuntimeException ignored) { }
                    file.delete();
                }
            }
        }
        void compare(HealthGateway api, List<String> selected) {
            stopRequest(); final int expected = ++generation;
            submitted = selected; result = null; stage = Stage.COMPARING; message = "메뉴명과 식사 기록을 비교하고 있어요…"; emit();
            Call<?> dispatched = api.compareMenuBoard(selected, true, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject body) {
                    if (expected != generation || !sameAccount(api)) return;
                    request = null; MenuBoardComparisonResult parsed = MenuBoardComparisonResult.parse(body, selected.size());
                    result = parsed; stage = Stage.COMPLETE;
                    message = "COMPARED".equals(parsed.status) ? "확인한 메뉴 " + parsed.comparedMenuCount + "개를 참고했어요."
                            : "REVIEW_REQUIRED".equals(parsed.status) ? "저장한 건강 정보와 목표를 먼저 확인해주세요. 메뉴명은 그대로 남겨두었어요."
                            : "지금은 메뉴를 비교할 수 없어요. 입력은 그대로 남겨두었으니 잠시 뒤 다시 시도해주세요.";
                    emit();
                }
                @Override public void onError(ApiError error) {
                    if (expected != generation || !sameAccount(api)) return;
                    request = null; fail(error.status == 404 ? "서버에 메뉴판 비교 기능이 아직 반영되지 않았어요. 서버 업데이트 후 다시 시도해주세요." : error.message);
                }
            });
            if (expected == generation && stage == Stage.COMPARING) request = dispatched;
            else if (dispatched != null) dispatched.cancel();
        }
        @Override protected void onCleared() { stopRequest(); removeCapture(); draft = ""; submitted = java.util.Collections.emptyList(); result = null; generation++; super.onCleared(); }
    }
}
