package com.daniel.health.morrow.remote;

import android.app.Activity;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException;
import androidx.credentials.exceptions.GetCredentialUnsupportedException;
import androidx.credentials.exceptions.NoCredentialException;
import com.daniel.health.morrow.BuildConfig;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.util.concurrent.Executor;

/** Native, explicit account selection. Only the parsed ID token crosses the server boundary. */
public final class GoogleCredentialClient {
    private GoogleCredentialClient() { }

    public enum Failure { CANCELLED, NO_CREDENTIAL, CONFIGURATION, UNAVAILABLE, INVALID_RESPONSE }
    public interface Callback {
        void onToken(String idToken);
        void onFailure(Failure failure);
    }
    public interface Pending {
        void cancel();
    }
    /** An injectable boundary for tests; implementations must not retain an Activity after cancel. */
    public interface Provider {
        boolean isConfigured();
        Pending signIn(Activity foregroundActivity, String serverNonce, Callback callback);
    }

    public static Provider create(Context context) { return new NativeProvider(context.getApplicationContext()); }

    /** Local logout has already completed. Provider failure can never restore the app session. */
    public static void clearState(Context context) {
        if (!BuildConfig.GOOGLE_LOGIN_CONFIGURED || "e2e".equals(BuildConfig.BUILD_TYPE)) return;
        Context application = context.getApplicationContext();
        try {
            CredentialManager.create(application).clearCredentialStateAsync(new ClearCredentialStateRequest(),
                    null, ContextCompat.getMainExecutor(application),
                    new CredentialManagerCallback<Void, ClearCredentialException>() {
                        @Override public void onResult(Void ignored) { }
                        @Override public void onError(@NonNull ClearCredentialException ignored) { }
                    });
        } catch (RuntimeException ignored) { /* Best effort; never log credential-provider exceptions. */ }
    }

    private static final class NativeProvider implements Provider {
        private final Context application;
        private final Executor main;
        NativeProvider(Context application) {
            this.application = application;
            this.main = ContextCompat.getMainExecutor(application);
        }
        @Override public boolean isConfigured() {
            return BuildConfig.GOOGLE_LOGIN_CONFIGURED && !"e2e".equals(BuildConfig.BUILD_TYPE);
        }
        @Override public Pending signIn(Activity activity, String nonce, Callback callback) {
            if (!isConfigured() || nonce == null || nonce.isEmpty()) {
                callback.onFailure(Failure.CONFIGURATION);
                return () -> { };
            }
            if (activity.isFinishing() || activity.isDestroyed()) {
                callback.onFailure(Failure.CANCELLED);
                return () -> { };
            }
            Request lifetime = new Request(application, activity, callback);
            try {
                GetSignInWithGoogleOption option = new GetSignInWithGoogleOption.Builder(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                        .setNonce(nonce).build();
                GetCredentialRequest request = new GetCredentialRequest.Builder().addCredentialOption(option).build();
                CredentialManager.create(application).getCredentialAsync(lifetime.foreground, request,
                        lifetime.cancellation, main, new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                            @Override public void onResult(@NonNull GetCredentialResponse response) {
                                Callback target = lifetime.finish();
                                if (target == null) return;
                                try {
                                    Credential credential = response.getCredential();
                                    if (!(credential instanceof CustomCredential)
                                            || !GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                                        target.onFailure(Failure.INVALID_RESPONSE); return;
                                    }
                                    String token = GoogleIdTokenCredential.createFrom(((CustomCredential) credential).getData()).getIdToken();
                                    if (token == null || token.isEmpty()) target.onFailure(Failure.INVALID_RESPONSE);
                                    else target.onToken(token);
                                } catch (Exception ignored) { target.onFailure(Failure.INVALID_RESPONSE); }
                            }
                            @Override public void onError(@NonNull GetCredentialException failure) {
                                Callback target = lifetime.finish();
                                if (target == null) return;
                                if (failure instanceof GetCredentialCancellationException) target.onFailure(Failure.CANCELLED);
                                else if (failure instanceof NoCredentialException) target.onFailure(Failure.NO_CREDENTIAL);
                                else if (failure instanceof GetCredentialProviderConfigurationException
                                        || failure instanceof GetCredentialUnsupportedException) target.onFailure(Failure.CONFIGURATION);
                                else target.onFailure(Failure.UNAVAILABLE);
                            }
                        });
            } catch (RuntimeException ignored) {
                Callback target = lifetime.finish();
                if (target != null) target.onFailure(Failure.CONFIGURATION);
            }
            return lifetime;
        }
    }

    /** Async work holds a mutable wrapper, never an Activity field. Detach it on every terminal path. */
    private static final class Request implements Pending {
        final CancellationSignal cancellation = new CancellationSignal();
        final MutableContextWrapper foreground;
        private final Context application;
        private final Handler expiration = new Handler(Looper.getMainLooper());
        private final Runnable timeout = this::cancel;
        private Callback callback;
        Request(Context application, Activity activity, Callback callback) {
            this.application = application; this.foreground = new MutableContextWrapper(activity); this.callback = callback;
            expiration.postDelayed(timeout, 5 * 60 * 1000L);
        }
        synchronized Callback finish() {
            Callback target = callback; callback = null; foreground.setBaseContext(application); expiration.removeCallbacks(timeout); return target;
        }
        @Override public void cancel() {
            finish(); cancellation.cancel();
        }
    }
}
