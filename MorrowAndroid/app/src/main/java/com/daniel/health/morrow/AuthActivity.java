package com.daniel.health.morrow;

import android.app.Application;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import com.daniel.health.morrow.remote.GoogleCredentialClient;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.GoogleSignInButton;
import com.google.android.material.textfield.TextInputLayout;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;
import retrofit2.Call;
import static com.daniel.health.morrow.ui.DesignUi.*;

/** Real account entry. Demo mode is an explicit, separate route and never authenticates. */
public final class AuthActivity extends AppCompatActivity {
    private AuthState state;
    private DesignUi.Field name, email, password;
    private TextView heading, subtitle, error, progressLabel;
    private LoadingDotsView progress;
    private ActionButton submit, mode, retry, preview;
    private ActionButton otherGoogleAccount, cancelGoogleLink;
    private GoogleSignInButton google;
    private GoogleCredentialClient.Provider credentialProvider;
    private GoogleCredentialClient.Pending credentialRequest;
    private long requestedCredentialGeneration = -1;
    private boolean navigating, credentialForeground, syncingPassword;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        credentialProvider = GoogleCredentialClient.create(getApplicationContext());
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
                if (state.googleActive()) cancelGoogle();
                else if (state.busy) Toast.makeText(AuthActivity.this, "요청을 처리하고 있어요. 잠시만 기다려주세요.", Toast.LENGTH_SHORT).show();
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
        watch(password, value -> { if (!syncingPassword) { state.password = value; state.fieldErrors.remove("password"); } });
        error = text(this, "", 14, 0xFFAC3131, false);
        ViewCompat.setAccessibilityLiveRegion(error, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(content, error, 16);
        LinearLayout loading = row(this);
        progress = new LoadingDotsView(this); loading.addView(progress, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));
        progressLabel = text(this, "", 14, MUTED, false); progressLabel.setPadding(dp(this, 12), 0, 0, 0);
        loading.addView(progressLabel); add(content, loading, 8);
        submit = button(this, "로그인", true, this::authenticate); add(content, submit, 20);
        TextView separator = text(this, "또는", 12, MUTED, false);
        separator.setGravity(android.view.Gravity.CENTER); add(content, separator, 18);
        google = new GoogleSignInButton(this, this::beginGoogle); add(content, google, 12);
        otherGoogleAccount = button(this, "다른 Google 계정 선택", false, this::beginGoogle); add(content, otherGoogleAccount, 10);
        cancelGoogleLink = button(this, "연결 취소", false, this::cancelGoogle); add(content, cancelGoogleLink, 8);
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
        cancelCredentialRequest(); state.cancelGoogle(null);
        state.signUp = !state.signUp; state.error = null; state.password = ""; state.fieldErrors.clear();
        password.input.setText(""); name.error(null); email.error(null); password.error(null);
        render();
        if (state.signUp) name.input.requestFocus(); else email.input.requestFocus();
    }

    private void render() {
        if (navigating) return;
        boolean link = state.googleLinkRequired;
        heading.setText(link ? "기존 계정 연결" : state.signUp ? "계정 만들기" : "로그인");
        subtitle.setText(link ? "선택한 Google 계정과 같은 이메일의 기존 계정이 있어요. 기존 계정 비밀번호를 확인한 뒤 Google 로그인을 연결합니다."
                : state.signUp ? "이메일이나 Google 계정으로 건강 기록을 관리하세요." : "내 계정에 저장한 기록과 목표를 확인하세요.");
        name.layout.setVisibility(!link && state.signUp ? View.VISIBLE : View.GONE);
        email.layout.setVisibility(link ? View.GONE : View.VISIBLE);
        password.layout.setHint(link ? "기존 계정 비밀번호" : "비밀번호");
        password.layout.setHelperText(link ? "연결에 동의하면 아래 ‘비밀번호 확인 후 연결’을 눌러주세요." : state.signUp ? "8자 이상 · 최대 72바이트" : null);
        password.input.setAutofillHints(!link && state.signUp ? "newPassword" : View.AUTOFILL_HINT_PASSWORD);
        if (!passwordValue().equals(state.password)) {
            syncingPassword = true;
            try { password.input.setText(state.password); } finally { syncingPassword = false; }
        }
        error.setText(state.error == null ? "" : state.error);
        error.setVisibility(state.error == null ? View.GONE : View.VISIBLE);
        name.error(state.fieldErrors.get("name")); email.error(state.fieldErrors.get("email")); password.error(state.fieldErrors.get("password"));
        progress.setVisibility(state.busy ? View.VISIBLE : View.GONE);
        progressLabel.setText(state.googleActive() ? "Google 로그인을 확인하고 있어요" : state.restoring ? "저장된 로그인을 확인하고 있어요" : state.signUp ? "계정을 만들고 있어요" : "로그인하고 있어요");
        progressLabel.setVisibility(state.busy ? View.VISIBLE : View.GONE);
        submit.setText(link ? "비밀번호 확인 후 연결" : state.signUp ? "계정 만들기" : "로그인");
        google.setVisibility(link ? View.GONE : View.VISIBLE);
        otherGoogleAccount.setVisibility(link ? View.VISIBLE : View.GONE);
        cancelGoogleLink.setVisibility(link ? View.VISIBLE : View.GONE);
        mode.setVisibility(link ? View.GONE : View.VISIBLE);
        mode.setText(state.signUp ? "이미 계정이 있어요 · 로그인" : "처음이에요 · 계정 만들기");
        retry.setVisibility(state.restoreFailed ? View.VISIBLE : View.GONE);
        for (View view : new View[]{name.layout, name.input, email.layout, email.input, password.layout, password.input,
                submit, google, otherGoogleAccount, cancelGoogleLink, mode, retry, preview}) view.setEnabled(!state.busy);
        if (state.route != 0 && credentialForeground) {
            int route = state.route; state.route = 0; navigating = true; state.password = ""; password.input.setText("");
            Intent intent = new Intent(this, route == 2 ? LiveActivity.class : ProfileActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent); finish();
            return;
        }
        if (state.googleStep != AuthState.GoogleStep.CREDENTIAL) cancelCredentialRequest();
        launchGoogleCredentialIfReady();
    }

    private String passwordValue() { return password.input.getText() == null ? "" : password.input.getText().toString(); }

    private void beginGoogle() {
        if (state.busy) return;
        cancelCredentialRequest();
        state.cancelGoogle(null);
        if (!credentialProvider.isConfigured()) {
            state.googleUnavailable(GoogleCredentialClient.Failure.CONFIGURATION); return;
        }
        password.input.setText(""); state.beginGoogle();
    }

    private void launchGoogleCredentialIfReady() {
        if (!credentialForeground || state.googleStep != AuthState.GoogleStep.CREDENTIAL
                || requestedCredentialGeneration == state.googleGeneration) return;
        requestedCredentialGeneration = state.googleGeneration;
        credentialRequest = credentialProvider.signIn(this, state.googleNonce,
                state.googleCredentialCallback(state.googleGeneration));
    }

    private void cancelCredentialRequest() {
        if (credentialRequest != null) { credentialRequest.cancel(); credentialRequest = null; }
    }

    private void cancelGoogle() { cancelCredentialRequest(); state.cancelGoogle(null); password.input.setText(""); }

    @Override protected void onResume() {
        super.onResume(); credentialForeground = true;
        if (state != null) { state.googleForeground(true); render(); }
    }

    @Override protected void onPause() {
        credentialForeground = false;
        if (state != null) state.googleForeground(false);
        super.onPause();
    }

    @Override protected void onStop() {
        credentialForeground = false;
        if (state != null) {
            state.googleForeground(false);
            // The native chooser may cover this Activity. Keep its selection, but never exchange
            // a token or deliver UI until this Activity returns to the foreground.
            if (state.googleActive() && (isChangingConfigurations() || isFinishing()
                    || state.googleStep != AuthState.GoogleStep.CREDENTIAL)) {
                cancelCredentialRequest(); state.cancelGoogle("Google 로그인이 중단됐어요. 다시 계정을 선택해주세요."); password.input.setText("");
            }
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelCredentialRequest();
        if (state != null && state.googleActive()) state.cancelGoogle("Google 로그인이 중단됐어요. 다시 계정을 선택해주세요.");
        super.onDestroy();
    }

    private void authenticate() {
        if (state.busy) return;
        if (state.googleLinkRequired) {
            String validation = passwordError(passwordValue(), false);
            password.error(validation);
            if (validation == null) state.linkGoogle(passwordValue()); else password.input.requestFocus();
            return;
        }
        String nameError = state.signUp ? nameError(name.value()) : null;
        String emailValue = email.value();
        String emailError = Patterns.EMAIL_ADDRESS.matcher(emailValue).matches() ? null : "올바른 이메일 주소를 입력해주세요.";
        String passwordValue = passwordValue();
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
        private final LongSupplier now;
        private final Handler expiryHandler = new Handler(Looper.getMainLooper());
        private final Runnable expireGoogle = () -> {
            if (googleActive() && googleExpired()) cancelGoogle("Google 로그인 시간이 만료됐어요. 다시 계정을 선택해주세요.");
        };
        enum GoogleStep { NONE, CHALLENGE, CREDENTIAL, EXCHANGE, LINK }
        GoogleStep googleStep = GoogleStep.NONE;
        long googleGeneration, googleExpiresAt;
        int googleLinkAttempts;
        String googleChallengeId, googleNonce, googleIdToken;
        boolean googleLinkRequired;
        private boolean googleForeground;
        private GoogleCredentialClient.Failure deferredCredentialFailure;
        boolean started, signUp, busy, restoring, restoreFailed;
        String name = "", email = "", password = "", error;
        final Map<String, String> fieldErrors = new LinkedHashMap<>();
        int route;
        public AuthState(@NonNull Application application) { this(application, HealthGateway.get(application), SystemClock::elapsedRealtime); }
        AuthState(Application application, HealthGateway gateway, LongSupplier now) { super(application); this.gateway = gateway; this.now = now; }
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
        boolean googleActive() { return googleStep != GoogleStep.NONE; }
        private boolean googleExpired() { return googleExpiresAt > 0 && now.getAsLong() >= googleExpiresAt; }

        void beginGoogle() {
            if (busy || closed) return;
            cancelGoogle(null);
            long generation = ++googleGeneration;
            busy = true; restoring = false; restoreFailed = false; password = ""; error = null; fieldErrors.clear();
            googleStep = GoogleStep.CHALLENGE; emit();
            pending = gateway.beginGoogleLogin(new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject challenge) {
                    if (!acceptGoogle(generation)) return;
                    pending = null;
                    try {
                        googleChallengeId = challenge.get("challengeId").getAsString();
                        googleNonce = challenge.get("nonce").getAsString();
                        challengeExpiry(challenge); // Server owns expiry; never trust the device wall clock.
                        googleExpiresAt = now.getAsLong() + 5 * 60 * 1000L;
                        if (googleChallengeId.isEmpty() || googleNonce.isEmpty()) throw new IllegalArgumentException();
                        googleStep = GoogleStep.CREDENTIAL;
                        expiryHandler.postDelayed(expireGoogle, Math.max(1, googleExpiresAt - now.getAsLong()));
                        emit();
                    } catch (RuntimeException ignored) { cancelGoogle("Google 로그인을 준비하지 못했어요. 다시 시도해주세요."); }
                }
                @Override public void onError(ApiError failure) {
                    if (acceptGoogle(generation)) { pending = null; cancelGoogle(failure.message); }
                }
            });
        }

        static long challengeExpiry(JsonObject challenge) {
            if (!challenge.get("expiresAt").getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
            return Instant.parse(challenge.get("expiresAt").getAsString()).toEpochMilli();
        }

        void googleForeground(boolean visible) {
            googleForeground = visible;
            if (!visible || googleStep != GoogleStep.CREDENTIAL) return;
            if (googleExpired()) { cancelGoogle("Google 로그인 시간이 만료됐어요. 다시 계정을 선택해주세요."); return; }
            if (deferredCredentialFailure != null) { googleUnavailable(deferredCredentialFailure); return; }
            if (googleIdToken != null) exchangeGoogle(null, googleGeneration);
        }

        GoogleCredentialClient.Callback googleCredentialCallback(long generation) {
            // This callback captures the retained state only, never a View or Activity.
            return new GoogleCredentialClient.Callback() {
                @Override public void onToken(String token) {
                    if (!acceptGoogle(generation) || googleStep != GoogleStep.CREDENTIAL) return;
                    if (googleExpired()) { cancelGoogle("Google 로그인 시간이 만료됐어요. 다시 계정을 선택해주세요."); return; }
                    if (token == null || token.isEmpty()) { googleUnavailable(GoogleCredentialClient.Failure.INVALID_RESPONSE); return; }
                    googleIdToken = token; googleNonce = null;
                    if (googleForeground) exchangeGoogle(null, generation);
                }
                @Override public void onFailure(GoogleCredentialClient.Failure failure) {
                    if (!acceptGoogle(generation) || googleStep != GoogleStep.CREDENTIAL) return;
                    if (googleForeground) googleUnavailable(failure); else deferredCredentialFailure = failure;
                }
            };
        }

        void googleUnavailable(GoogleCredentialClient.Failure failure) { cancelGoogle(googleFailureMessage(failure)); }

        static String googleFailureMessage(GoogleCredentialClient.Failure failure) {
            switch (failure) {
                case CANCELLED: return null;
                case NO_CREDENTIAL: return "기기에 Google 계정을 추가한 뒤 다시 시도해주세요. 이메일 로그인도 이용할 수 있어요.";
                case CONFIGURATION: return "Google 로그인을 사용할 수 없어요. Google Play 서비스 업데이트와 앱의 Google 로그인 설정을 확인해주세요. 이메일 로그인은 계속 이용할 수 있어요.";
                case INVALID_RESPONSE: return "Google 로그인 정보를 확인하지 못했어요. 앱을 업데이트하고 다시 계정을 선택해주세요.";
                default: return "Google 로그인에 연결하지 못했어요. 인터넷 연결과 Google Play 서비스 업데이트를 확인하고 다시 시도해주세요.";
            }
        }

        void linkGoogle(String existingPassword) {
            if (busy || googleStep != GoogleStep.LINK || closed) return;
            if (googleExpired() || googleLinkAttempts >= 5) {
                cancelGoogle("Google 로그인을 다시 시작해주세요. 계정을 다시 선택한 뒤 연결할 수 있어요."); return;
            }
            String validation = passwordError(existingPassword, false);
            if (validation != null) { fieldErrors.put("password", validation); emit(); return; }
            googleLinkAttempts++;
            // Do not retain the linking password while the request is in flight.
            password = "";
            exchangeGoogle(existingPassword, googleGeneration);
        }

        private void exchangeGoogle(String existingPassword, long generation) {
            busy = true; googleStep = GoogleStep.EXCHANGE; error = null; fieldErrors.clear(); emit();
            pending = gateway.loginWithGoogle(googleChallengeId, googleIdToken, existingPassword, new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject member) {
                    if (!acceptGoogle(generation)) return;
                    pending = null;
                    cancelGoogle(null);
                    route = member != null && member.has("profileCompleted") && member.get("profileCompleted").getAsBoolean() ? 2 : 1;
                    emit();
                }
                @Override public void onError(ApiError failure) {
                    if (!acceptGoogle(generation)) return;
                    pending = null;
                    busy = false; password = ""; fieldErrors.clear();
                    if (failure.isGoogleLinkRequired()) {
                        googleStep = GoogleStep.LINK; googleLinkRequired = true; error = null;
                    } else if (failure.isGoogleLinkPasswordInvalid() && !googleExpired() && googleLinkAttempts < 5) {
                        googleStep = GoogleStep.LINK; error = null;
                        fieldErrors.put("password", "기존 계정 비밀번호가 맞지 않아요. 다시 입력해주세요.");
                    } else {
                        cancelGoogle(failure.isGoogleRestartRequired() || failure.isGoogleLinkPasswordInvalid()
                                ? "Google 로그인을 다시 시작해주세요. 계정을 다시 선택한 뒤 연결할 수 있어요." : failure.message);
                        return;
                    }
                    emit();
                }
            });
        }

        private boolean acceptGoogle(long generation) { return !closed && googleActive() && generation == googleGeneration; }

        void cancelGoogle(String message) {
            if (googleActive()) {
                googleGeneration++;
                if (pending != null) pending.cancel();
                pending = null; busy = false; restoring = false;
            }
            expiryHandler.removeCallbacks(expireGoogle);
            googleStep = GoogleStep.NONE; googleChallengeId = null; googleNonce = null; googleIdToken = null;
            googleLinkRequired = false; deferredCredentialFailure = null;
            googleExpiresAt = 0; googleLinkAttempts = 0; password = ""; error = message; fieldErrors.clear();
            if (!closed) emit();
        }
        private HealthGateway.Callback<JsonObject> callback(boolean restore) {
            return new HealthGateway.Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject member) {
                    if (closed) return;
                    pending = null;
                    busy = false; password = "";
                    route = member != null && member.has("profileCompleted") && member.get("profileCompleted").getAsBoolean() ? 2 : 1;
                    emit();
                }
                @Override public void onError(ApiError failure) {
                    if (closed) return;
                    pending = null;
                    busy = false; restoreFailed = restore && !failure.isUnauthorized() && gateway.hasSession();
                    error = failure.message; fieldErrors.clear(); fieldErrors.putAll(failure.fieldErrors); emit();
                }
            };
        }
        private void emit() { changes.setValue(changes.getValue() == null ? 1 : changes.getValue() + 1); }
        @Override protected void onCleared() { closed = true; cancelGoogle(null); password = ""; if (pending != null) pending.cancel(); }
    }
}
