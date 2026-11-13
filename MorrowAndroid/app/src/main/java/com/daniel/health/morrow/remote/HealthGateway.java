package com.daniel.health.morrow.remote;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okio.BufferedSink;
import okio.Timeout;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * Real, account-scoped API facade. No demonstration fallback or production credentials.
 * Each call returns a cancellable Retrofit Call; callbacks execute on the main thread in app use.
 * 202 is a successful response: callers must render PENDING/responseStatus from its JSON body.
 * Transport failures never replay mutations. A rejected access token gets at most one refresh replay.
 */
public final class HealthGateway {
    public static final int MENU_COMPARISON_CONSENT_VERSION = 1;
    public static final int MEAL_GUIDANCE_CONSENT_VERSION = 2;
    public static final int FOOD_PHOTO_CONSENT_VERSION = 1;
    public static final int MAX_FOOD_PHOTO_BYTES = 10 * 1024 * 1024;
    public interface Callback<T> {
        void onSuccess(T value);
        void onError(ApiError error);
    }

    public enum RecordType {
        FOOD("foods"), EXERCISE("exercises"), WEIGHT("weights");
        final String resource;
        RecordType(String resource) { this.resource = resource; }
    }

    private static volatile HealthGateway instance;
    private final SessionStore store;
    private final Executor callbacks;
    private final HealthApi auth;
    private final HealthApi api;
    private final SessionTransport sessions;
    private final OkHttpClient authenticatedClient;
    private final HttpUrl baseUrl;
    private final FoodPhotoConsentStore foodPhotoConsents;
    private final AtomicLong authenticationAttempt = new AtomicLong();
    private final AtomicLong menuComparisonGeneration = new AtomicLong();
    private final AtomicLong mealGuidanceGeneration = new AtomicLong();
    private final AtomicLong foodPhotoGeneration = new AtomicLong();
    private final Set<Long> blockedFoodPhotoAccounts = ConcurrentHashMap.newKeySet();
    private final Set<Runnable> foodPhotoConsentObservers = new CopyOnWriteArraySet<>();
    private final Set<Runnable> sessionObservers = new CopyOnWriteArraySet<>();
    private final Object authenticationLock = new Object();
    private volatile boolean menuComparisonConsentBlocked;
    private volatile boolean mealGuidanceConsentBlocked;

    /** In-memory tag only. Never serialized into a URL, JSON request, log or saved state. */
    static final class MenuComparisonScope {
        private final BooleanSupplier validity;
        MenuComparisonScope(BooleanSupplier validity) { this.validity = validity; }
        boolean valid() { return validity.getAsBoolean(); }
    }
    static final class MealGuidanceScope {
        private final BooleanSupplier validity;
        MealGuidanceScope(BooleanSupplier validity) { this.validity = validity; }
        boolean valid() { return validity.getAsBoolean(); }
    }
    static final class FoodPhotoConsentScope {
        private final BooleanSupplier validity;
        private final BooleanSupplier streamingValidity;
        FoodPhotoConsentScope(BooleanSupplier validity, BooleanSupplier streamingValidity) {
            this.validity = validity; this.streamingValidity = streamingValidity;
        }
        boolean valid() {
            try { return validity.getAsBoolean(); }
            catch (RuntimeException unavailable) { return false; }
        }
        boolean validForStreaming() {
            try { return streamingValidity.getAsBoolean(); }
            catch (RuntimeException unavailable) { return false; }
        }
    }

    public static HealthGateway get(Context context) {
        if (instance == null) synchronized (HealthGateway.class) {
            if (instance == null) {
                Context app = context.getApplicationContext();
                HttpUrl url = Transport.baseUrl(BuildConfig.API_BASE_URL, BuildConfig.DEBUG);
                Handler main = new Handler(Looper.getMainLooper());
                instance = new HealthGateway(url.toString(), BuildConfig.DEBUG,
                        new AccountConsentSessionStore(new AndroidSessionStore(app, url.toString()),
                                new AndroidDiningConsentStore(app, url.toString())), main::post,
                        new AndroidFoodPhotoConsentStore(app));
            }
        }
        LocalReminderManager.get(context).bind(instance);
        return instance;
    }

    /** Injection boundary for socket-level contract tests; never reads device credentials. */
    HealthGateway(String baseUrl, boolean debug, SessionStore store, Executor callbacks) {
        this(baseUrl, debug, store, callbacks, new FoodPhotoConsentStore.Memory());
    }

    HealthGateway(String baseUrl, boolean debug, SessionStore store, Executor callbacks,
            FoodPhotoConsentStore foodPhotoConsents) {
        this.baseUrl = Transport.baseUrl(baseUrl, debug);
        this.callbacks = Objects.requireNonNull(callbacks);
        this.store = new ObservableSessionStore(Objects.requireNonNull(store), this::notifySessionObservers);
        this.foodPhotoConsents = Objects.requireNonNull(foodPhotoConsents);
        OkHttpClient publicClient = Transport.client().callTimeout(30, TimeUnit.SECONDS).build();
        auth = retrofit(publicClient).create(HealthApi.class);
        sessions = new SessionTransport(this.store, auth, this.baseUrl);
        authenticatedClient = Transport.client(true).addInterceptor(sessions).authenticator(sessions)
                .addNetworkInterceptor(chain -> {
                    SessionSnapshot scope = chain.request().tag(SessionSnapshot.class);
                    if (scope == null || !scope.sameSession(this.store.current())) {
                        throw new IOException("Session changed before network exchange");
                    }
                    MenuComparisonScope consent = chain.request().tag(MenuComparisonScope.class);
                    if (consent != null && !consent.valid())
                        throw new IOException("Menu comparison consent changed before network exchange");
                    MealGuidanceScope guidance = chain.request().tag(MealGuidanceScope.class);
                    if (guidance != null && !guidance.valid())
                        throw new IOException("Meal guidance consent changed before network exchange");
                    FoodPhotoConsentScope photo = chain.request().tag(FoodPhotoConsentScope.class);
                    if (chain.request().url().encodedPath().endsWith("/food-vision/analyze")
                            && (photo == null || !photo.valid()))
                        throw new IOException("Food photo consent changed before network exchange");
                    return chain.proceed(chain.request());
                }).build();
        api = retrofit(authenticatedClient).create(HealthApi.class);
    }

    private Retrofit retrofit(OkHttpClient client) {
        return new Retrofit.Builder().baseUrl(baseUrl).client(client)
                .callbackExecutor(callbacks).addConverterFactory(new PhotoBytesConverter())
                .addConverterFactory(GsonConverterFactory.create()).build();
    }

    public String getBaseUrl() { return baseUrl.toString(); }

    /** Opaque, non-credential local scope. No names, health records or bearer tokens escape here. */
    public static final class ReminderSession {
        public final String accountKey, sessionMarker;
        public final long expiresAt;
        private ReminderSession(String accountKey, String sessionMarker, long expiresAt) {
            this.accountKey = accountKey; this.sessionMarker = sessionMarker; this.expiresAt = expiresAt;
        }
    }

    public ReminderSession reminderSession() {
        SessionSnapshot current = store.current();
        if (current == null || current.refreshExpiresAt <= System.currentTimeMillis()
                || !current.member.has("profileCompleted") || !current.member.get("profileCompleted").isJsonPrimitive()
                || !current.member.getAsJsonPrimitive("profileCompleted").isBoolean()
                || !current.member.get("profileCompleted").getAsBoolean()) return null;
        String account = localDigest(baseUrl + "|" + current.memberId);
        return new ReminderSession(account, localDigest(account + "|" + current.sessionKey), current.refreshExpiresAt);
    }

    public Runnable observeSession(Runnable observer) {
        Objects.requireNonNull(observer); sessionObservers.add(observer);
        return () -> sessionObservers.remove(observer);
    }

    private void notifySessionObservers() {
        for (Runnable observer : sessionObservers) callbacks.execute(() -> {
            if (!sessionObservers.contains(observer)) return;
            try { observer.run(); } catch (RuntimeException ignored) { /* Observers never fail a login or record write. */ }
        });
    }

    private static String localDigest(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte b : digest) { result.append(Character.forDigit((b >>> 4) & 15, 16)); result.append(Character.forDigit(b & 15, 16)); }
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) { throw new IllegalStateException(unavailable); }
    }

    /** Shares the existing scoped transport, never credentials or private profile fields. */
    public CommunityGateway community() { return new CommunityGateway(baseUrl, authenticatedClient, store, callbacks); }

    public boolean hasSession() {
        SessionSnapshot current = store.current();
        return current != null && current.refreshExpiresAt > System.currentTimeMillis();
    }

    public long memberId() { SessionSnapshot current = store.current(); return current == null ? 0 : current.memberId; }

    /** Purpose-specific account consent; login, dining grants and old per-photo dialogs never seed it. */
    public boolean hasFoodPhotoConsent() {
        SessionSnapshot current = store.current();
        if (current == null || current.refreshExpiresAt <= System.currentTimeMillis()
                || blockedFoodPhotoAccounts.contains(current.memberId)) return false;
        try { return foodPhotoConsents.read(baseUrl.toString(), current.memberId) == FOOD_PHOTO_CONSENT_VERSION
                && current.sameSession(store.current()); }
        catch (RuntimeException unavailable) { blockedFoodPhotoAccounts.add(current.memberId); return false; }
    }

    public boolean grantFoodPhotoConsent() { return grantFoodPhotoConsent(() -> true); }
    public boolean revokeFoodPhotoConsent() { return revokeFoodPhotoConsent(() -> true); }
    public boolean grantFoodPhotoConsent(BooleanSupplier expectedSession) {
        return setFoodPhotoConsent(FOOD_PHOTO_CONSENT_VERSION, expectedSession);
    }
    public boolean revokeFoodPhotoConsent(BooleanSupplier expectedSession) {
        return setFoodPhotoConsent(-1, expectedSession);
    }

    public BooleanSupplier foodPhotoConsentValidity() {
        final long generation = foodPhotoGeneration.get();
        final SessionSnapshot scope = store.current();
        return () -> activeFoodPhotoScope(scope, generation) && hasFoodPhotoConsent();
    }

    private boolean activeFoodPhotoScope(SessionSnapshot scope, long generation) {
        SessionSnapshot current = store.current();
        return generation == foodPhotoGeneration.get() && scope != null && scope.sameSession(current)
                && current.refreshExpiresAt > System.currentTimeMillis() && !blockedFoodPhotoAccounts.contains(scope.memberId);
    }

    /** Changes only; callbacks use the normal gateway executor and stop after unsubscribe. */
    public Runnable observeFoodPhotoConsent(Runnable observer) {
        Objects.requireNonNull(observer);
        foodPhotoConsentObservers.add(observer);
        return () -> foodPhotoConsentObservers.remove(observer);
    }

    private boolean setFoodPhotoConsent(int version, BooleanSupplier expectedSession) {
        synchronized (authenticationLock) {
            try { if (expectedSession == null || !expectedSession.getAsBoolean()) return false; }
            catch (RuntimeException changed) { return false; }
            SessionSnapshot current = store.current();
            if (current == null || current.refreshExpiresAt <= System.currentTimeMillis()) return false;
            if (version == FOOD_PHOTO_CONSENT_VERSION && hasFoodPhotoConsent()) return true;
            if (version == -1 && !blockedFoodPhotoAccounts.contains(current.memberId)) {
                try { if (foodPhotoConsents.read(baseUrl.toString(), current.memberId) == -1) return true; }
                catch (RuntimeException unavailable) { blockedFoodPhotoAccounts.add(current.memberId); }
            }
            invalidateFoodPhotos();
            boolean saved;
            try {
                foodPhotoConsents.write(baseUrl.toString(), current.memberId, version);
                saved = foodPhotoConsents.read(baseUrl.toString(), current.memberId) == version;
                if (saved) blockedFoodPhotoAccounts.remove(current.memberId);
                else blockedFoodPhotoAccounts.add(current.memberId);
            } catch (RuntimeException unavailable) {
                blockedFoodPhotoAccounts.add(current.memberId);
                saved = false;
            }
            notifyFoodPhotoConsentObservers();
            return saved;
        }
    }

    private void notifyFoodPhotoConsentObservers() {
        for (Runnable observer : foodPhotoConsentObservers) callbacks.execute(() -> {
            if (!foodPhotoConsentObservers.contains(observer)) return;
            try { observer.run(); } catch (RuntimeException ignored) { /* One detached view cannot block other observers. */ }
        });
    }

    public boolean hasMenuComparisonConsent() {
        SessionSnapshot current = store.current();
        return !menuComparisonConsentBlocked && current != null
                && current.refreshExpiresAt > System.currentTimeMillis()
                && current.menuComparisonConsentVersion == MENU_COMPARISON_CONSENT_VERSION;
    }

    /** A declined or withdrawn optional purpose is remembered without authorizing transmission. */
    public boolean hasMenuComparisonDecision() {
        SessionSnapshot current = store.current();
        return current != null && current.refreshExpiresAt > System.currentTimeMillis()
                && (current.menuComparisonConsentVersion == -1
                || current.menuComparisonConsentVersion == MENU_COMPARISON_CONSENT_VERSION);
    }

    public boolean hasMealGuidanceConsent() {
        SessionSnapshot current = store.current();
        return !mealGuidanceConsentBlocked && current != null
                && current.refreshExpiresAt > System.currentTimeMillis()
                && current.mealGuidanceConsentVersion == MEAL_GUIDANCE_CONSENT_VERSION;
    }

    public boolean hasMealGuidanceDecision() {
        SessionSnapshot current = store.current();
        return current != null && current.refreshExpiresAt > System.currentTimeMillis()
                && (current.mealGuidanceConsentVersion == -1
                || current.mealGuidanceConsentVersion == MEAL_GUIDANCE_CONSENT_VERSION);
    }

    public boolean grantMealGuidanceConsent() { return setMealGuidanceConsent(MEAL_GUIDANCE_CONSENT_VERSION); }
    public boolean revokeMealGuidanceConsent() { return setMealGuidanceConsent(-1); }
    public boolean declineMealGuidanceConsent() { return setMealGuidanceConsent(-1); }

    public BooleanSupplier mealGuidanceValidity() {
        final long generation = mealGuidanceGeneration.get();
        final BooleanSupplier session = sessionValidity();
        return () -> generation == mealGuidanceGeneration.get() && session.getAsBoolean() && hasMealGuidanceConsent();
    }

    private boolean setMealGuidanceConsent(int version) {
        synchronized (authenticationLock) {
            SessionSnapshot current = store.current();
            if (current == null || current.refreshExpiresAt <= System.currentTimeMillis()) {
                invalidateMealGuidance();
                return version == -1;
            }
            if (version == MEAL_GUIDANCE_CONSENT_VERSION && hasMealGuidanceConsent()) return true;
            invalidateMealGuidance();
            try {
                boolean saved = store.updateMealGuidanceConsent(current, version);
                mealGuidanceConsentBlocked = !saved;
                return saved;
            } catch (RuntimeException unavailable) {
                mealGuidanceConsentBlocked = true;
                try { store.clearIfCurrent(current); } catch (RuntimeException ignored) { }
                return false;
            }
        }
    }

    /** Explicit UI agreement only; ordinary search and authentication never call this method. */
    public boolean grantMenuComparisonConsent() { return setMenuComparisonConsent(MENU_COMPARISON_CONSENT_VERSION); }

    /** Withdrawal stops future calls and discards pending replies; already sent data cannot be unsent. */
    public boolean revokeMenuComparisonConsent() { return setMenuComparisonConsent(-1); }

    public boolean declineMenuComparisonConsent() { return setMenuComparisonConsent(-1); }

    private boolean setMenuComparisonConsent(int version) {
        synchronized (authenticationLock) {
            SessionSnapshot current = store.current();
            if (current == null || current.refreshExpiresAt <= System.currentTimeMillis()) {
                if (version <= 0) invalidateMenuComparisons();
                return version <= 0;
            }
            if (version == MENU_COMPARISON_CONSENT_VERSION && hasMenuComparisonConsent()) return true;
            invalidateMenuComparisons();
            try {
                boolean saved = store.updateMenuComparisonConsent(current, version);
                menuComparisonConsentBlocked = !saved;
                return saved;
            } catch (RuntimeException unavailable) {
                menuComparisonConsentBlocked = true;
                try { store.clearIfCurrent(current); } catch (RuntimeException ignored) { }
                return false;
            }
        }
    }

    /** Opaque guard for asynchronous image decoding, including same-member session replacement. */
    public BooleanSupplier sessionValidity() {
        SessionSnapshot scope = store.current();
        return () -> {
            SessionSnapshot current = store.current();
            return scope != null && scope.sameSession(current)
                    && current.refreshExpiresAt > System.currentTimeMillis();
        };
    }

    public JsonObject currentMember() {
        SessionSnapshot current = store.current();
        return current == null ? null : current.member.deepCopy();
    }

    public Call<?> login(String email, String password, Callback<JsonObject> callback) {
        return authenticate(email, password, null, false, callback);
    }

    public Call<?> signup(String email, String password, String name, Callback<JsonObject> callback) {
        return authenticate(email, password, name, true, callback);
    }

    /** Explicit Google button only. The nonce is ephemeral and never creates a local session. */
    public Call<?> beginGoogleLogin(Callback<JsonObject> callback) {
        final long attempt;
        synchronized (authenticationLock) { attempt = authenticationAttempt.incrementAndGet(); }
        Call<JsonObject> call = auth.googleChallenge();
        call.enqueue(new retrofit2.Callback<JsonObject>() {
            @Override public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                if (call.isCanceled()) { closeError(response); return; }
                if (authenticationAttempt.get() != attempt) {
                    closeError(response); callback.onError(ApiError.changed()); return;
                }
                if (!response.isSuccessful()) { callback.onError(ApiError.from(response)); return; }
                try {
                    JsonObject challenge = response.body();
                    opaqueChallenge(challengeString(challenge, "challengeId"));
                    opaqueChallenge(challengeString(challenge, "nonce"));
                    // The server owns expiry enforcement; a mis-set device clock must not reject it.
                    Instant.parse(challengeString(challenge, "expiresAt"));
                    callback.onSuccess(challenge.deepCopy());
                } catch (RuntimeException malformed) {
                    callback.onError(new ApiError(0, "INVALID_GOOGLE_CHALLENGE",
                            "Google 로그인을 준비하지 못했어요. 다시 시도해 주세요."));
                }
            }
            @Override public void onFailure(Call<JsonObject> call, Throwable failure) {
                if (!call.isCanceled()) callback.onError(authenticationAttempt.get() != attempt
                        ? ApiError.changed() : ApiError.network(false));
            }
        });
        return call;
    }

    /** Google identity is verified by the server, never trusted from client email/name fields. */
    public Call<?> loginWithGoogle(String challengeId, String idToken, String existingPassword,
                                  Callback<JsonObject> callback) {
        try {
            opaqueChallenge(challengeId);
            if (idToken == null || idToken.trim().isEmpty() || idToken.length() > 16384
                    || existingPassword != null && (existingPassword.isEmpty() || existingPassword.length() > 100))
                throw new IllegalArgumentException("Invalid Google credentials");
        } catch (RuntimeException invalid) {
            return reject(callback, new ApiError(400, "INVALID_INPUT", "Google 로그인을 다시 시작해 주세요."));
        }
        JsonObject body = new JsonObject();
        body.addProperty("challengeId", challengeId); body.addProperty("idToken", idToken);
        if (existingPassword != null) body.addProperty("existingPassword", existingPassword);
        final long attempt;
        synchronized (authenticationLock) { attempt = authenticationAttempt.incrementAndGet(); }
        return authenticateCall(auth.googleLogin(body), attempt, callback);
    }

    private static String challengeString(JsonObject challenge, String field) {
        if (challenge == null || !challenge.has(field) || !challenge.get(field).isJsonPrimitive()
                || !challenge.getAsJsonPrimitive(field).isString())
            throw new IllegalArgumentException("Invalid Google challenge");
        return challenge.get(field).getAsString();
    }

    private static void opaqueChallenge(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{16,128}"))
            throw new IllegalArgumentException("Invalid Google challenge");
    }

    private static void closeError(Response<?> response) {
        if (response.errorBody() != null) response.errorBody().close();
    }

    private Call<?> authenticate(String email, String password, String name, boolean signup,
                                 Callback<JsonObject> callback) {
        if (email == null || email.trim().isEmpty() || password == null || password.isEmpty()
                || password.length() > 100 || signup && (password.length() < 8 || name == null
                || name.trim().isEmpty() || name.trim().length() > 100)) {
            return reject(callback, new ApiError(400, "INVALID_INPUT", "이메일, 비밀번호와 이름을 확인해 주세요."));
        }
        JsonObject body = new JsonObject();
        body.addProperty("email", email.trim()); body.addProperty("password", password);
        if (signup) body.addProperty("name", name.trim());
        final long attempt;
        synchronized (authenticationLock) { attempt = authenticationAttempt.incrementAndGet(); }
        Call<JsonObject> call = signup ? auth.signup(body) : auth.login(body);
        return authenticateCall(call, attempt, callback);
    }

    /** Shared persistence/revocation boundary for password and Google authentication. */
    private Call<?> authenticateCall(Call<JsonObject> call, long attempt, Callback<JsonObject> callback) {
        call.enqueue(new retrofit2.Callback<JsonObject>() {
            @Override public void onResponse(Call<JsonObject> call, Response<JsonObject> response) {
                if (!response.isSuccessful()) {
                    if (call.isCanceled()) { closeError(response); return; }
                    if (authenticationAttempt.get() != attempt) {
                        closeError(response); callback.onError(ApiError.changed());
                    } else callback.onError(ApiError.from(response));
                    return;
                }
                SessionSnapshot authenticated = null;
                try {
                    authenticated = SessionSnapshot.validate(response.body(), null);
                    synchronized (authenticationLock) {
                        if (call.isCanceled() || authenticationAttempt.get() != attempt) {
                            sessions.revoke(authenticated.refreshToken);
                            if (!call.isCanceled()) callback.onError(ApiError.changed());
                            return;
                        }
                        SessionSnapshot previous = store.current();
                        store.replace(authenticated);
                        menuComparisonConsentBlocked = false;
                        mealGuidanceConsentBlocked = false;
                        invalidateMenuComparisons();
                        invalidateMealGuidance();
                        invalidateFoodPhotos();
                        if (previous != null) {
                            cancelScope(previous);
                            sessions.revoke(previous.refreshToken);
                        }
                        notifyFoodPhotoConsentObservers();
                    }
                } catch (RuntimeException invalid) {
                    if (authenticated != null) sessions.revoke(authenticated.refreshToken);
                    else if (response.body() != null && response.body().has("refreshToken")
                            && response.body().get("refreshToken").isJsonPrimitive()) {
                        sessions.revoke(response.body().get("refreshToken").getAsString());
                    }
                    if (!call.isCanceled()) callback.onError(authenticationAttempt.get() != attempt
                            ? ApiError.changed() : new ApiError(0, "SESSION_STORAGE_ERROR",
                            "로그인 정보를 안전하게 저장하지 못했어요. 다시 시도해 주세요."));
                    return;
                }
                callback.onSuccess(authenticated.member.deepCopy());
            }
            @Override public void onFailure(Call<JsonObject> call, Throwable failure) {
                if (!call.isCanceled()) callback.onError(authenticationAttempt.get() != attempt
                        ? ApiError.changed() : ApiError.network(false));
            }
        });
        return call;
    }

    /** Detaches locally first, so an in-flight login or refresh cannot restore a signed-out session. */
    public Call<?> logout(Callback<Void> callback) {
        final SessionSnapshot previous;
        final boolean persistent;
        synchronized (authenticationLock) {
            authenticationAttempt.incrementAndGet();
            invalidateMenuComparisons();
            invalidateMealGuidance();
            invalidateFoodPhotos();
            previous = store.clear();
            persistent = store.lastClearWasPersistent();
            notifyFoodPhotoConsentObservers();
        }
        ApiError erasureError = new ApiError(0, "SESSION_CLEAR_FAILED",
                "기기의 로그인 정보를 완전히 지우지 못했어요. 기기 저장소를 확인하고 앱 데이터를 초기화해 주세요.");
        if (previous == null) return persistent ? completeLocally(callback) : reject(callback, erasureError);
        cancelScope(previous);
        JsonObject body = new JsonObject(); body.addProperty("refreshToken", previous.refreshToken);
        Callback<Void> result = persistent ? callback : new Callback<Void>() {
            @Override public void onSuccess(Void ignored) { callback.onError(erasureError); }
            @Override public void onError(ApiError ignored) { callback.onError(erasureError); }
        };
        return enqueue(auth.logout(body), null, result, true, null);
    }

    public Call<?> member(Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.member(scope.memberId, scope), false, this::rememberMember);
    }

    public Call<?> updateProfile(JsonObject profile, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.profile(scope.memberId, copy(profile), scope), false, this::rememberMember);
    }

    /** A server-calculated proposal, never a profile save or a local cached goal. */
    public Call<?> previewGoals(JsonObject request, Callback<JsonObject> callback) {
        Callback<JsonObject> result = new Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { callback.onSuccess(value); }
            @Override public void onError(ApiError failure) {
                callback.onError(failure.status == 404
                        ? new ApiError(404, "GOAL_PREVIEW_UNAVAILABLE", "목표 자동 설정을 사용하려면 서버를 업데이트해야 합니다.")
                        : failure);
            }
        };
        return withSession(result, scope -> api.goalPreview(scope.memberId, copy(request), scope));
    }

    public Call<?> daily(LocalDate date, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.daily(scope.memberId, date(date), scope));
    }

    public Call<?> weights(LocalDate start, LocalDate end, Callback<JsonArray> callback) {
        return records(RecordType.WEIGHT, start, end, callback);
    }

    public Call<?> foods(LocalDate start, LocalDate end, Callback<JsonArray> callback) {
        return records(RecordType.FOOD, start, end, callback);
    }

    public Call<?> exercises(LocalDate start, LocalDate end, Callback<JsonArray> callback) {
        return records(RecordType.EXERCISE, start, end, callback);
    }

    private Call<?> records(RecordType type, LocalDate start, LocalDate end, Callback<JsonArray> callback) {
        return withSession(callback, scope -> {
            checkRange(start, end);
            return api.records(scope.memberId, type.resource, date(start), date(end), scope);
        });
    }

    public Call<?> statistics(LocalDate start, LocalDate end, Callback<JsonObject> callback) {
        return range("statistics", start, end, callback);
    }

    public Call<?> summary(LocalDate start, LocalDate end, Callback<JsonObject> callback) {
        return range("health-summary", start, end, callback);
    }

    public Call<?> calendar(LocalDate start, LocalDate end, Callback<JsonObject> callback) {
        return range("records/calendar", start, end, callback);
    }

    private Call<?> range(String resource, LocalDate start, LocalDate end, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            checkRange(start, end);
            return api.range(scope.memberId, resource, date(start), date(end), scope);
        });
    }

    public Call<?> latestWeight(LocalDate beforeDate, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.latestWeight(scope.memberId, date(beforeDate), scope));
    }

    public Call<?> createRecord(RecordType type, JsonObject body, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.create(scope.memberId, type.resource, copy(body), scope));
    }

    public Call<?> updateRecord(RecordType type, long id, JsonObject body, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.update(scope.memberId, type.resource, id(id), copy(body), scope));
    }

    public Call<?> deleteRecord(RecordType type, long id, Callback<Void> callback) {
        return withSession(callback, scope -> api.delete(scope.memberId, type.resource, id(id), scope), true, null);
    }

    public Call<?> searchFoods(String query, Callback<JsonArray> callback) { return search("foods", query, callback); }
    public Call<?> foodMaster(long foodMasterId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.foodMaster(id(foodMasterId), scope));
    }
    public Call<?> searchExercises(String query, Callback<JsonArray> callback) { return search("exercises", query, callback); }

    private Call<?> search(String resource, String query, Callback<JsonArray> callback) {
        return withSession(callback, scope -> {
            if (query == null || query.trim().isEmpty()) throw new IllegalArgumentException("검색어를 입력해 주세요.");
            return api.search(resource, query.trim(), scope);
        });
    }

    public Call<?> createFoodFromMaster(JsonObject body, Callback<JsonObject> callback) {
        return createSpecial("foods/from-master", body, callback);
    }

    public Call<?> updateFoodFromMaster(long id, JsonObject body, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.updateFromMaster(scope.memberId, "foods", id(id), copy(body), scope));
    }

    public Call<?> createFoodsFromMasterBatch(JsonObject body, Callback<JsonArray> callback) {
        return withSession(callback, scope -> api.foodBatch(scope.memberId, copy(body), scope));
    }

    /**
     * A current account/purpose agreement is required at the facade and every transmission boundary.
     * Analysis never saves a record: the user reviews real master candidates before a separate save.
     * The filename is constant and the body is streamed within the server's 10 MiB limit.
     */
    public Call<?> analyzeFoodPhoto(File jpeg, Callback<JsonObject> callback) {
        Callback<JsonObject> safe = new Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { callback.onSuccess(value); }
            @Override public void onError(ApiError failure) { callback.onError(foodVisionError(failure)); }
        };
        synchronized (authenticationLock) {
            SessionSnapshot scope = store.current();
            if (scope == null || scope.refreshExpiresAt <= System.currentTimeMillis()) {
                if (scope != null) store.clearIfCurrent(scope);
                return reject(safe, ApiError.unauthorized());
            }
            // Reject before touching a file or constructing an upload, even for direct facade callers.
            if (!hasFoodPhotoConsent()) return reject(safe, foodPhotoConsentRequired());
            final long generation = foodPhotoGeneration.get();
            FoodPhotoConsentScope consent = new FoodPhotoConsentScope(foodPhotoConsentValidity(),
                    () -> activeFoodPhotoScope(scope, generation));
            Callback<JsonObject> guarded = new Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject value) {
                    synchronized (authenticationLock) {
                        if (consent.valid()) safe.onSuccess(value);
                        else if (generation == foodPhotoGeneration.get() && scope.sameSession(store.current()))
                            safe.onError(foodPhotoConsentRequired());
                    }
                }
                @Override public void onError(ApiError failure) {
                    synchronized (authenticationLock) {
                        if ("SESSION_CHANGED".equals(failure.code)) safe.onError(failure);
                        else if (consent.valid()) safe.onError(failure);
                        else if (generation == foodPhotoGeneration.get() && scope.sameSession(store.current()))
                            safe.onError(foodPhotoConsentRequired());
                    }
                }
            };
            try {
                return enqueue(api.analyzeFoodPhoto(scope.memberId,
                        MultipartBody.Part.createFormData("image", "meal.jpg", foodPhotoBody(jpeg, consent)), scope, consent),
                        scope, guarded, false, null);
            } catch (FoodPhotoInputException invalidPhoto) { return reject(safe, invalidPhoto.error); }
            catch (RuntimeException invalid) {
                return reject(safe, new ApiError(400, "FOOD_PHOTO_INVALID", "사진을 읽지 못했어요. 다시 선택해 주세요."));
            }
        }
    }

    private static RequestBody foodPhotoBody(File jpeg, FoodPhotoConsentScope consent) {
        if (!consent.valid()) throw new FoodPhotoInputException(foodPhotoConsentRequired());
        if (jpeg == null || !jpeg.isFile() || !jpeg.canRead() || jpeg.length() == 0)
            throw new FoodPhotoInputException(new ApiError(400, "FOOD_PHOTO_INVALID", "사진을 읽지 못했어요. 다시 선택해 주세요."));
        final long length = jpeg.length();
        if (length > MAX_FOOD_PHOTO_BYTES)
            throw new FoodPhotoInputException(new ApiError(413, "FOOD_PHOTO_TOO_LARGE", "사진은 10MB 이하로 선택해 주세요."));
        try (InputStream input = new FileInputStream(jpeg)) {
            if (input.read() != 0xff || input.read() != 0xd8 || input.read() != 0xff)
                throw new IOException("Invalid prepared JPEG");
        } catch (IOException unreadable) {
            throw new FoodPhotoInputException(new ApiError(400, "FOOD_PHOTO_INVALID", "사진을 읽지 못했어요. 다시 선택해 주세요."));
        }
        return new RequestBody() {
            @Override public MediaType contentType() { return MediaType.get("image/jpeg"); }
            @Override public long contentLength() { return length; }
            @Override public void writeTo(BufferedSink sink) throws IOException {
                if (!consent.valid()) throw new IOException("Food photo consent changed before upload");
                // A replaced/growing file cannot bypass the preflight bound or change Content-Length.
                if (!jpeg.isFile() || jpeg.length() != length || length > MAX_FOOD_PHOTO_BYTES)
                    throw new IOException("Prepared photo changed before upload");
                try (InputStream input = new FileInputStream(jpeg)) {
                    if (input.read() != 0xff || input.read() != 0xd8 || input.read() != 0xff)
                        throw new IOException("Prepared JPEG changed before upload");
                    byte[] signature = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};
                    if (!consent.valid()) throw new IOException("Food photo consent changed before image bytes");
                    sink.write(signature);
                    byte[] buffer = new byte[8192];
                    long remaining = length - signature.length;
                    while (remaining > 0) {
                        // Durable consent is checked at exchange/first bytes/result. Between chunks,
                        // singleton-gateway withdrawals synchronously invalidate this cheap generation guard.
                        if (!consent.validForStreaming()) throw new IOException("Food photo consent changed during upload");
                        int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (read < 0) throw new IOException("Prepared photo changed during upload");
                        if (!consent.validForStreaming()) throw new IOException("Food photo consent changed during upload");
                        sink.write(buffer, 0, read);
                        remaining -= read;
                    }
                    if (input.read() != -1) throw new IOException("Prepared photo changed during upload");
                }
            }
        };
    }

    /** Ignore untrusted server/provider wording for this image-upload surface. */
    private static ApiError foodVisionError(ApiError failure) {
        if ("FOOD_PHOTO_CONSENT_REQUIRED".equals(failure.code)) return foodPhotoConsentRequired();
        if ("SESSION_CHANGED".equals(failure.code) || "AUTH_REQUIRED".equals(failure.code)
                || "REFRESH_UNAVAILABLE".equals(failure.code)) return failure;
        if (failure.status == 401) return ApiError.unauthorized();
        if (failure.status == 400)
            return new ApiError(400, "FOOD_PHOTO_INVALID", "사진을 읽지 못했어요. 다시 선택해 주세요.");
        if (failure.status == 413)
            return new ApiError(413, "FOOD_PHOTO_TOO_LARGE", "사진은 10MB 이하로 선택해 주세요.");
        if (failure.status == 415)
            return new ApiError(415, "FOOD_PHOTO_UNSUPPORTED", "지원하지 않는 사진 형식이에요. 다른 사진을 선택해 주세요.");
        if (failure.status == 403)
            return new ApiError(403, "FOOD_VISION_FORBIDDEN", "이 계정으로 사진을 분석할 수 없어요. 로그인 상태를 확인해 주세요.");
        if (failure.status == 502 || "INVALID_RESPONSE".equals(failure.code))
            return new ApiError(failure.status, "FOOD_VISION_INVALID_RESPONSE", "사진 분석 결과를 확인하지 못했어요. 다시 시도해 주세요.");
        if (failure.status == 404 || failure.status >= 500)
            return new ApiError(failure.status, "FOOD_VISION_UNAVAILABLE", "지금은 사진을 분석할 수 없어요. 잠시 뒤 다시 시도해 주세요.");
        if (failure.status == 0)
            return new ApiError(0, "FOOD_VISION_NETWORK_ERROR", "사진을 분석하지 못했어요. 연결을 확인한 뒤 다시 시도해 주세요.");
        return new ApiError(failure.status, "FOOD_VISION_FAILED", "사진을 분석하지 못했어요. 다시 시도해 주세요.");
    }

    private static ApiError foodPhotoConsentRequired() {
        return new ApiError(403, "FOOD_PHOTO_CONSENT_REQUIRED", "사진 전송 동의가 필요해요. 동의 내용을 확인해 주세요.");
    }

    private static final class FoodPhotoInputException extends IllegalArgumentException {
        final ApiError error;
        FoodPhotoInputException(ApiError error) { super("Invalid prepared food photo"); this.error = error; }
    }

    public Call<?> createExerciseFromMaster(JsonObject body, Callback<JsonObject> callback) {
        return createSpecial("exercises/from-master", body, callback);
    }

    public Call<?> updateExerciseFromMaster(long id, JsonObject body, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.updateFromMaster(scope.memberId, "exercises", id(id), copy(body), scope));
    }

    public Call<?> estimateExercise(JsonObject body, Callback<JsonObject> callback) {
        return createSpecial("exercises/estimate", body, callback);
    }

    private Call<?> createSpecial(String resource, JsonObject body, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.create(scope.memberId, resource, copy(body), scope));
    }

    public Call<?> mission(boolean ensure, Callback<JsonObject> callback) {
        return withSession(callback, scope -> ensure ? api.ensureMission(scope.memberId, scope) : api.mission(scope.memberId, scope));
    }

    public Call<?> completeMission(long id, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.completeMission(scope.memberId, id(id), scope));
    }

    /** Collection IDs and legacy single-mission IDs are separate namespaces. */
    public Call<?> missionCollection(boolean ensure, Callback<JsonObject> callback) {
        return withSession(callback, scope -> ensure ? api.ensureMissionCollection(scope.memberId, scope)
                : api.missionCollection(scope.memberId, scope));
    }

    public Call<?> completeMissionItem(long itemId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.completeMissionItem(scope.memberId, id(itemId), scope));
    }

    public Call<?> progress(Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.progress(scope.memberId, scope));
    }

    public Call<?> workoutPlans(LocalDate day, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.workoutPlans(scope.memberId, date(day), scope));
    }

    /** Only a stored assistant reply can be promoted; the client never supplies exercise/calorie values. */
    public Call<?> createWorkoutPlan(long sourceMessageId, LocalDate day, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            JsonObject body = new JsonObject(); body.addProperty("sourceMessageId", id(sourceMessageId));
            body.addProperty("date", date(day)); return api.createWorkoutPlan(scope.memberId, body, scope);
        });
    }

    /** Server atomically creates one real record and completes the corresponding checklist item. */
    public Call<?> completeWorkoutPlanItem(long planId, long itemId, LocalDate day, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            JsonObject body = new JsonObject(); body.addProperty("date", date(day));
            return api.completeWorkoutPlanItem(scope.memberId, id(planId), id(itemId), body, scope);
        });
    }

    public Call<?> chatHistory(Long beforeId, int size, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            if (beforeId != null) id(beforeId);
            if (size < 1 || size > 100) throw new IllegalArgumentException("대화 조회 개수를 확인해 주세요.");
            return api.history(scope.memberId, beforeId, size, scope);
        });
    }

    public Call<?> sendChat(String text, String clientRequestId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.chat(scope.memberId, chatBody(text, clientRequestId), scope));
    }

    public Call<?> chatStatus(long id, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.chatStatus(scope.memberId, id(id), scope));
    }

    /** Optional references for an assistant reply. The server resolves room ownership from its ID. */
    public Call<?> exerciseGuides(long assistantMessageId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.exerciseGuides(scope.memberId, id(assistantMessageId), scope));
    }

    public Call<?> retryChat(long id, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.retryChat(scope.memberId, id(id), scope));
    }

    public Call<?> rooms(Long beforeId, int size, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            checkPage(beforeId, size);
            return api.rooms(scope.memberId, beforeId, size, scope);
        });
    }

    /** Null/blank title requests the server's default room title. */
    public Call<?> createRoom(String title, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            JsonObject body = new JsonObject();
            if (title != null && !title.trim().isEmpty()) {
                if (title.trim().length() > 80) throw new IllegalArgumentException("대화방 이름은 80자 이하로 입력해 주세요.");
                body.addProperty("title", title.trim());
            }
            return api.createRoom(scope.memberId, body, scope);
        });
    }

    public Call<?> deleteRoom(long roomId, Callback<Void> callback) {
        return withSession(callback, scope -> api.deleteRoom(scope.memberId, id(roomId), scope), true, null);
    }

    public Call<?> roomHistory(long roomId, Long beforeId, int size, Callback<JsonObject> callback) {
        return withSession(callback, scope -> {
            checkPage(beforeId, size);
            return api.roomHistory(scope.memberId, id(roomId), beforeId, size, scope);
        });
    }

    public Call<?> sendRoomChat(long roomId, String text, String clientRequestId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.roomChat(scope.memberId, id(roomId), chatBody(text, clientRequestId), scope));
    }

    public Call<?> roomChatStatus(long roomId, long messageId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.roomChatStatus(scope.memberId, id(roomId), id(messageId), scope));
    }

    public Call<?> retryRoomChat(long roomId, long messageId, Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.retryRoomChat(scope.memberId, id(roomId), id(messageId), scope));
    }

    /** Coordinates are ephemeral request input: never cached, persisted, put in URLs or logged. */
    public Call<?> nearbyRestaurants(double latitude, double longitude, int radiusMeters, int maxResults,
                                     Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.nearbyRestaurants(scope.memberId,
                nearbyRequest(latitude, longitude, radiusMeters, maxResults), scope));
    }

    /** Saved health records are resolved on our server, never appended to Places requests. */
    public Call<?> nearbyRestaurantRecommendations(double latitude, double longitude, int radiusMeters, int maxResults,
                                                   Callback<JsonObject> callback) {
        return nearbyRestaurantRecommendations(latitude, longitude, radiusMeters, maxResults, true, callback);
    }

    /** Consent marker only: the health summary is resolved by our server, never by Google. */
    public Call<?> nearbyRestaurantRecommendations(double latitude, double longitude, int radiusMeters, int maxResults,
                                                   boolean allowMealGuidance, Callback<JsonObject> callback) {
        synchronized (authenticationLock) {
            if (!allowMealGuidance || !hasMealGuidanceConsent())
                return withSession(callback, scope -> api.nearbyRestaurantRecommendations(scope.memberId,
                        nearbyRequest(latitude, longitude, radiusMeters, maxResults), scope));
            SessionSnapshot scope = store.current();
            JsonObject body;
            try { body = nearbyRequest(latitude, longitude, radiusMeters, maxResults); }
            catch (RuntimeException invalid) { return reject(callback, new ApiError(400, "INVALID_INPUT", "검색 위치와 반경을 확인해 주세요.")); }
            body.addProperty("mealGuidanceConsentVersion", MEAL_GUIDANCE_CONSENT_VERSION);
            final long generation = mealGuidanceGeneration.get();
            final BooleanSupplier valid = mealGuidanceValidity();
            MealGuidanceScope consent = new MealGuidanceScope(valid);
            Callback<JsonObject> guarded = new Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject value) {
                    synchronized (authenticationLock) { if (consent.valid()) callback.onSuccess(value); }
                }
                @Override public void onError(ApiError error) {
                    synchronized (authenticationLock) {
                        if (consent.valid()) callback.onError(error);
                        else if (mealGuidanceGeneration.get() == generation && store.current() == null)
                            callback.onError(ApiError.unauthorized());
                    }
                }
            };
            return enqueue(api.guidedNearbyRestaurantRecommendations(scope.memberId, body, scope, consent), scope, guarded, false, null);
        }
    }

    /** Official-menu references only. The server resolves nutrition and the account's health summary. */
    public Call<?> compareMenus(List<String> menuRefs, Callback<JsonObject> callback) {
        synchronized (authenticationLock) {
            SessionSnapshot scope = store.current();
            if (scope == null || scope.refreshExpiresAt <= System.currentTimeMillis())
                return reject(callback, ApiError.unauthorized());
            if (!hasMenuComparisonConsent()) return reject(callback, new ApiError(403,
                    "MENU_COMPARISON_CONSENT_REQUIRED", "메뉴 비교에 사용할 정보의 전송에 먼저 동의해 주세요."));
            JsonObject body = new JsonObject();
            try {
                if (menuRefs == null || menuRefs.isEmpty()) throw new IllegalArgumentException("Missing menu references");
                LinkedHashSet<String> unique = new LinkedHashSet<>();
                for (String ref : menuRefs) {
                    if (ref == null || !ref.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid menu reference");
                    unique.add(ref);
                    if (unique.size() > 60) throw new IllegalArgumentException("Too many menu references");
                }
                JsonArray refs = new JsonArray();
                for (String ref : unique) refs.add(ref);
                body.add("menuRefs", refs); body.addProperty("consentVersion", MENU_COMPARISON_CONSENT_VERSION);
            } catch (RuntimeException invalid) {
                return reject(callback, new ApiError(400, "INVALID_INPUT", "비교할 메뉴를 다시 확인해 주세요."));
            }
            final long generation = menuComparisonGeneration.get();
            MenuComparisonScope consent = new MenuComparisonScope(() -> {
                synchronized (authenticationLock) {
                    SessionSnapshot current = store.current();
                    return menuComparisonGeneration.get() == generation && scope.sameSession(current)
                            && hasMenuComparisonConsent();
                }
            });
            Callback<JsonObject> guarded = new Callback<JsonObject>() {
                @Override public void onSuccess(JsonObject value) {
                    synchronized (authenticationLock) { if (consent.valid()) callback.onSuccess(value); }
                }
                @Override public void onError(ApiError error) {
                    synchronized (authenticationLock) { if (consent.valid()) callback.onError(error); }
                }
            };
            return enqueue(api.compareMenus(scope.memberId, body, scope, consent), scope, guarded, false, null);
        }
    }

    /** Google image identifiers stay in the request body; only our authenticated server is contacted. */
    public Call<?> nearbyRestaurantPhoto(String photoName, Callback<byte[]> callback) {
        return withSession(callback, scope -> {
            if (photoName == null || photoName.length() > 4096
                    || !photoName.matches("places/[A-Za-z0-9_-]{1,200}/photos/[A-Za-z0-9_-]{1,2048}"))
                throw new IllegalArgumentException("Invalid photo resource");
            JsonObject body = new JsonObject(); body.addProperty("photoName", photoName);
            Call<byte[]> call = api.nearbyRestaurantPhoto(scope.memberId, body, scope);
            call.timeout().timeout(25, TimeUnit.SECONDS);
            return call;
        });
    }

    private JsonObject nearbyRequest(double latitude, double longitude, int radiusMeters, int maxResults) {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || radiusMeters < 100 || radiusMeters > 5000 || maxResults < 1 || maxResults > 10) {
            throw new IllegalArgumentException("위치와 검색 범위를 확인해 주세요.");
        }
        JsonObject body = new JsonObject();
        body.addProperty("latitude", latitude); body.addProperty("longitude", longitude);
        body.addProperty("radiusMeters", radiusMeters); body.addProperty("maxResults", maxResults);
        return body;
    }

    public Call<?> feedback(Callback<JsonObject> callback) {
        return withSession(callback, scope -> api.feedback(scope.memberId, scope));
    }

    private <T> Call<?> withSession(Callback<T> callback, RequestFactory<T> factory) {
        return withSession(callback, factory, false, null);
    }

    private <T> Call<?> withSession(Callback<T> callback, RequestFactory<T> factory,
                                  boolean emptyAllowed, Consumer<T> update) {
        SessionSnapshot scope = store.current();
        if (scope == null || scope.refreshExpiresAt <= System.currentTimeMillis()) {
            if (scope != null) store.clearIfCurrent(scope);
            return reject(callback, ApiError.unauthorized());
        }
        try { return enqueue(factory.create(scope), scope, callback, emptyAllowed, update); }
        catch (FoodPhotoInputException invalidPhoto) { return reject(callback, invalidPhoto.error); }
        catch (RuntimeException invalid) {
            return reject(callback, new ApiError(400, "INVALID_INPUT", "입력값과 날짜 범위를 확인해 주세요."));
        }
    }

    private <T> Call<?> enqueue(Call<T> call, SessionSnapshot scope, Callback<T> callback,
                              boolean emptyAllowed, Consumer<T> update) {
        call.enqueue(new retrofit2.Callback<T>() {
            @Override public void onResponse(Call<T> call, Response<T> response) {
                if (call.isCanceled()) return;
                if (scope != null && !scope.sameSession(store.current())) {
                    if (response.errorBody() != null) response.errorBody().close();
                    callback.onError(ApiError.changed()); return;
                }
                if (!response.isSuccessful()) { callback.onError(ApiError.from(response)); return; }
                if (!emptyAllowed && response.body() == null) {
                    callback.onError(new ApiError(0, "INVALID_RESPONSE", "서버 응답을 확인하지 못했어요.")); return;
                }
                try { if (update != null) update.accept(response.body()); }
                catch (RuntimeException invalid) {
                    callback.onError(new ApiError(0, "INVALID_RESPONSE", "서버 응답을 안전하게 저장하지 못했어요.")); return;
                }
                callback.onSuccess(response.body());
            }
            @Override public void onFailure(Call<T> call, Throwable failure) {
                if (!call.isCanceled()) callback.onError(scope != null && !scope.sameSession(store.current())
                        ? ApiError.changed() : ApiError.network(false));
            }
        });
        return call;
    }

    private void rememberMember(JsonObject member) {
        SessionSnapshot current = store.current();
        if (current != null) store.replacePreservingMenuComparisonConsent(current, current.withMember(member));
    }

    private void invalidateMenuComparisons() {
        menuComparisonGeneration.incrementAndGet();
        for (okhttp3.Call call : authenticatedClient.dispatcher().queuedCalls())
            if (call.request().tag(MenuComparisonScope.class) != null) call.cancel();
        for (okhttp3.Call call : authenticatedClient.dispatcher().runningCalls())
            if (call.request().tag(MenuComparisonScope.class) != null) call.cancel();
    }

    private void invalidateMealGuidance() {
        mealGuidanceGeneration.incrementAndGet();
        for (okhttp3.Call call : authenticatedClient.dispatcher().queuedCalls())
            if (call.request().tag(MealGuidanceScope.class) != null) call.cancel();
        for (okhttp3.Call call : authenticatedClient.dispatcher().runningCalls())
            if (call.request().tag(MealGuidanceScope.class) != null) call.cancel();
    }

    private void invalidateFoodPhotos() {
        foodPhotoGeneration.incrementAndGet();
        for (okhttp3.Call call : authenticatedClient.dispatcher().queuedCalls())
            if (call.request().tag(FoodPhotoConsentScope.class) != null) call.cancel();
        for (okhttp3.Call call : authenticatedClient.dispatcher().runningCalls())
            if (call.request().tag(FoodPhotoConsentScope.class) != null) call.cancel();
    }

    private void cancelScope(SessionSnapshot scope) {
        for (okhttp3.Call call : authenticatedClient.dispatcher().queuedCalls()) {
            if (scope.sameSession(call.request().tag(SessionSnapshot.class))) call.cancel();
        }
        for (okhttp3.Call call : authenticatedClient.dispatcher().runningCalls()) {
            if (scope.sameSession(call.request().tag(SessionSnapshot.class))) call.cancel();
        }
    }

    private <T> Call<?> reject(Callback<T> callback, ApiError error) {
        LocalCall<T> call = new LocalCall<>();
        callbacks.execute(() -> { if (!call.isCanceled()) callback.onError(error); });
        return call;
    }

    private Call<?> completeLocally(Callback<Void> callback) {
        LocalCall<Void> call = new LocalCall<>();
        callbacks.execute(() -> { if (!call.isCanceled()) callback.onSuccess(null); });
        return call;
    }

    private static String date(LocalDate date) { return Objects.requireNonNull(date).toString(); }
    private static long id(long value) { if (value <= 0) throw new IllegalArgumentException("Invalid id"); return value; }
    private static JsonObject copy(JsonObject value) { return Objects.requireNonNull(value).deepCopy(); }
    private static void checkRange(LocalDate start, LocalDate end) {
        if (Objects.requireNonNull(start).isAfter(Objects.requireNonNull(end))) throw new IllegalArgumentException("Invalid date range");
    }
    private static void checkPage(Long beforeId, int size) {
        if (beforeId != null) id(beforeId);
        if (size < 1 || size > 100) throw new IllegalArgumentException("Invalid page size");
    }
    private static JsonObject chatBody(String text, String clientRequestId) {
        if (text == null || text.trim().isEmpty() || text.length() > 2000) {
            throw new IllegalArgumentException("대화 내용을 1~2000자로 입력해 주세요.");
        }
        if (clientRequestId == null || !UUID.fromString(clientRequestId).toString().equalsIgnoreCase(clientRequestId)) {
            throw new IllegalArgumentException("대화 요청 식별자가 올바르지 않아요.");
        }
        JsonObject body = new JsonObject(); body.addProperty("message", text.trim());
        body.addProperty("clientRequestId", clientRequestId); return body;
    }
    private interface RequestFactory<T> { Call<T> create(SessionSnapshot scope); }

    /** Cancellable local validation result; it deliberately never creates a network exchange. */
    private static final class LocalCall<T> implements Call<T> {
        private volatile boolean cancelled;
        @Override public Response<T> execute() throws IOException { throw new IOException("Local validation result"); }
        @Override public void enqueue(retrofit2.Callback<T> callback) { throw new IllegalStateException("Already executed"); }
        @Override public boolean isExecuted() { return true; }
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isCanceled() { return cancelled; }
        @Override public Call<T> clone() { return new LocalCall<>(); }
        @Override public Request request() { return new Request.Builder().url("https://localhost/").build(); }
        @Override public Timeout timeout() { return new Timeout(); }
    }
}
