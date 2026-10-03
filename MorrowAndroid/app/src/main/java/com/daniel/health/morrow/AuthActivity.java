package com.daniel.health.morrow;

import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Patterns;
import android.view.View;
import android.view.inputmethod.EditorInfo;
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
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Real account entry. Demo mode is an explicit, separate route and never authenticates. */
public final class AuthActivity extends AppCompatActivity {
    private AuthState state;
    private DesignUi.Field name, email, password;
    private TextView heading, subtitle, error, progressLabel;
    private LoadingDotsView progress;
    private ActionButton submit, mode, retry, preview;
    private boolean navigating;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        state = new ViewModelProvider(this).get(AuthState.class);
        if (!state.started && savedInstanceState == null) state.signUp = getIntent().getBooleanExtra("sign_up", false);
        if (!state.started && savedInstanceState != null) {
            state.signUp = savedInstanceState.getBoolean("signUp");
            state.name = savedInstanceState.getString("name", "");
            state.email = savedInstanceState.getString("email", "");
        }
        build();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (state.busy) Toast.makeText(AuthActivity.this, "요청을 처리하고 있어요. 잠시만 기다려주세요.", Toast.LENGTH_SHORT).show();
                else if (state.signUp) changeMode();
                else finish();
            }
        });
        state.changes.observe(this, ignored -> render());
        state.start();
    }

    private void build() {
        DesignUi.Screen screen = screen(this);
        LinearLayout content = screen.content;
        TextView brand = text(this, "morrow", 25, INK, true);
        brand.setLetterSpacing(-.055f); content.addView(brand);
        TextView eyebrow = text(this, "ACCOUNT", 11, BLUE, true);
        eyebrow.setLetterSpacing(.1f); add(content, eyebrow, 28);
        heading = text(this, "", 28, INK, true);
        ViewCompat.setAccessibilityHeading(heading, true); add(content, heading, 12);
        subtitle = text(this, "", 14, MUTED, false); add(content, subtitle, 10);
        name = field(this, "이름", "어떻게 불러드릴까요?", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        name.input.setAutofillHints(View.AUTOFILL_HINT_NAME);
        email = field(this, "이메일", "name@example.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.input.setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS);
        password = field(this, "비밀번호", "비밀번호를 입력해주세요", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordToggle(password);
        password.input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        password.input.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_DONE) { authenticate(); return true; }
            return false;
        });
        add(content, name.layout, 28); add(content, email.layout, 18); add(content, password.layout, 18);
        name.input.setText(state.name); email.input.setText(state.email); password.input.setText(state.password);
        watch(name, value -> { state.name = value; state.fieldErrors.remove("name"); });
        watch(email, value -> { state.email = value; state.fieldErrors.remove("email"); });
        watch(password, value -> { state.password = value; state.fieldErrors.remove("password"); });
        error = text(this, "", 14, 0xFFAC3131, false);
        ViewCompat.setAccessibilityLiveRegion(error, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(content, error, 16);
        LinearLayout loading = row(this);
        progress = new LoadingDotsView(this); loading.addView(progress, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));
        progressLabel = text(this, "", 14, MUTED, false); progressLabel.setPadding(dp(this, 12), 0, 0, 0);
        loading.addView(progressLabel); add(content, loading, 8);
        submit = button(this, "로그인", true, this::authenticate); add(content, submit, 20);
        mode = button(this, "처음이에요 · 계정 만들기", false, this::changeMode); add(content, mode, 10);
        retry = button(this, "자동 로그인 다시 시도", false, state::restore); add(content, retry, 10);
        add(content, text(this, "로그인하면 계정에 저장한 기록을 불러옵니다.", 12, MUTED, false), 24);
        preview = button(this, "예시 데이터로 디자인 둘러보기", false, () -> startActivity(new Intent(this, MainActivity.class)));
        // Historical demo stays available to internal visual tests, not the account UI.
        preview.setVisibility(View.GONE);
        render();
    }

    private void changeMode() {
        if (state.busy) return;
        state.signUp = !state.signUp; state.error = null; state.password = ""; state.fieldErrors.clear();
        password.input.setText(""); name.error(null); email.error(null); password.error(null);
        render();
        if (state.signUp) name.input.requestFocus(); else email.input.requestFocus();
    }

    private void render() {
        if (navigating) return;
        heading.setText(state.signUp ? "계정 만들기" : "로그인");
        subtitle.setText(state.signUp ? "이메일로 가입하고 건강 기록을 관리하세요." : "내 계정에 저장한 기록과 목표를 확인하세요.");
        name.layout.setVisibility(state.signUp ? View.VISIBLE : View.GONE);
        password.layout.setHelperText(state.signUp ? "8자 이상 · 최대 72바이트" : null);
        password.input.setAutofillHints(state.signUp ? "newPassword" : View.AUTOFILL_HINT_PASSWORD);
        error.setText(state.error == null ? "" : state.error);
        error.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        if (state.fieldErrors.containsKey("name")) name.error(state.fieldErrors.get("name"));
        if (state.fieldErrors.containsKey("email")) email.error(state.fieldErrors.get("email"));
        if (state.fieldErrors.containsKey("password")) password.error(state.fieldErrors.get("password"));
        progress.setVisibility(state.busy ? View.VISIBLE : View.GONE);
        progressLabel.setText(state.restoring ? "저장된 로그인을 확인하고 있어요" : state.signUp ? "계정을 만들고 있어요" : "로그인하고 있어요");
        progressLabel.setVisibility(state.busy ? View.VISIBLE : View.GONE);
        submit.setText(state.signUp ? "계정 만들기" : "로그인");
        mode.setText(state.signUp ? "이미 계정이 있어요 · 로그인" : "처음이에요 · 계정 만들기");
        retry.setVisibility(state.restoreFailed ? View.VISIBLE : View.GONE);
        for (View view : new View[]{name.layout, email.layout, password.layout, submit, mode, retry, preview}) view.setEnabled(!state.busy);
        if (state.route != 0) {
            int route = state.route; state.route = 0; navigating = true; state.password = ""; password.input.setText("");
            Intent intent = new Intent(this, route == 2 ? LiveActivity.class : ProfileActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent); finish();
        }
    }

    private void authenticate() {
        if (state.busy) return;
        String nameError = state.signUp ? nameError(name.value()) : null;
        String emailValue = email.value();
        String emailError = Patterns.EMAIL_ADDRESS.matcher(emailValue).matches() ? null : "올바른 이메일 주소를 입력해주세요.";
        String passwordValue = password.input.getText() == null ? "" : password.input.getText().toString();
        String passwordError = passwordError(passwordValue, state.signUp);
        name.error(nameError); email.error(emailError); password.error(passwordError);
        if (nameError != null) name.input.requestFocus();
        else if (emailError != null) email.input.requestFocus();
        else if (passwordError != null) password.input.requestFocus();
        else state.authenticate(emailValue, passwordValue, name.value());
    }

    static String nameError(String value) {
        if (value == null || value.trim().isEmpty()) return "이름을 입력해주세요.";
        return value.trim().length() > 100 ? "이름은 100자 이하로 입력해주세요." : null;
    }

    static String passwordError(String value, boolean signUp) {
        if (value == null || value.isEmpty() || value.trim().isEmpty()) return "공백이 아닌 비밀번호를 입력해주세요.";
        if (value.length() > 100) return "비밀번호는 100자 이하로 입력해주세요.";
        if (signUp && value.length() < 8) return "비밀번호는 8자 이상으로 입력해주세요.";
        if (signUp && value.getBytes(StandardCharsets.UTF_8).length > 72) return "비밀번호는 72바이트 이하로 입력해주세요. 한글·특수문자는 더 짧게 입력해야 해요.";
        return null;
    }

    interface ValueChanged { void changed(String value); }
    static void watch(DesignUi.Field field, ValueChanged change) {
        field.input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { change.changed(s.toString()); }
            @Override public void afterTextChanged(Editable editable) { if (field.layout.getError() != null) field.error(null); }
        });
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle saved) {
        saved.putBoolean("signUp", state.signUp); saved.putString("name", state.name); saved.putString("email", state.email);
        // Passwords intentionally stay only in the retained ViewModel, never in a Bundle or preferences.
        super.onSaveInstanceState(saved);
    }

    public static final class AuthState extends AndroidViewModel {
        final MutableLiveData<Integer> changes = new MutableLiveData<>(0);
        private final HealthGateway gateway;
        private Call<?> pending;
        private boolean closed;
        boolean started, signUp, busy, restoring, restoreFailed;
        String name = "", email = "", password = "", error;
        final Map<String, String> fieldErrors = new LinkedHashMap<>();
        int route;
        public AuthState(@NonNull Application application) { super(application); gateway = HealthGateway.get(application); }
        void start() { if (started) return; started = true; if (gateway.hasSession()) restore(); else emit(); }
        void restore() {
            if (busy) return;
            busy = true; restoring = true; restoreFailed = false; error = null; emit();
            pending = gateway.member(callback(true));
        }
        void authenticate(String email, String password, String name) {
            if (busy) return;
            busy = true; restoring = false; restoreFailed = false; error = null; fieldErrors.clear(); emit();
            pending = signUp ? gateway.signup(email, password, name, callback(false)) : gateway.login(email, password, callback(false));
        }
        private HealthGateway.Callback<JsonObject> callback(boolean restore) {
            return new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject member) {
                    if (closed) return;
                    busy = false; password = "";
                    route = member != null && member.has("profileCompleted") && member.get("profileCompleted").getAsBoolean() ? 2 : 1;
                    emit();
                }
                @Override public void onError(ApiError failure) {
                    if (closed) return;
                    busy = false; restoreFailed = restore && !failure.isUnauthorized() && gateway.hasSession();
                    error = failure.message; fieldErrors.clear(); fieldErrors.putAll(failure.fieldErrors); emit();
                }
            };
        }
        private void emit() { changes.setValue(changes.getValue() == null ? 1 : changes.getValue() + 1); }
        @Override protected void onCleared() { closed = true; password = ""; if (pending != null) pending.cancel(); }
    }
}
