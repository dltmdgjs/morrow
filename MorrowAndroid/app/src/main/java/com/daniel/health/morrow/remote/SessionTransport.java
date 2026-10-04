package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.Authenticator;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;

/** Single-flight refresh with session ownership checks before request, rotation and replay. */
final class SessionTransport implements Interceptor, Authenticator {
    static final class FailureHint { ApiError error; }
    private final SessionStore store;
    private final HealthApi auth;
    private final HttpUrl origin;
    private String lastFailedRefresh;
    private long lastFailedAt;

    SessionTransport(SessionStore store, HealthApi auth, HttpUrl origin) {
        this.store = store; this.auth = auth; this.origin = origin;
    }

    @Override public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        SessionSnapshot scope = request.tag(SessionSnapshot.class);
        SessionSnapshot current = store.current();
        if (scope == null || !scope.sameSession(current) || !Transport.sameOrigin(origin, request.url())) {
            throw new IOException("Session changed before request");
        }
        return chain.proceed(request.newBuilder().header("Authorization", "Bearer " + current.accessToken)
                .tag(FailureHint.class, new FailureHint()).build());
    }

    @Override public Request authenticate(Route route, Response response) {
        SessionSnapshot scope = response.request().tag(SessionSnapshot.class);
        SessionSnapshot current = store.current();
        if (scope == null || !scope.sameSession(current)) return null;
        String failedHeader = response.request().header("Authorization");
        if (failureCount(response) >= 2 || !Transport.authenticationRetryAllowed(response.request())) {
            if (("Bearer " + current.accessToken).equals(failedHeader)) store.clearIfCurrent(current);
            return null;
        }
        SessionSnapshot rotated = refresh(scope, failedHeader, response.request().tag(FailureHint.class));
        if (rotated == null || ("Bearer " + rotated.accessToken).equals(failedHeader)) return null;
        return response.request().newBuilder().header("Authorization", "Bearer " + rotated.accessToken).build();
    }

    private synchronized SessionSnapshot refresh(SessionSnapshot scope, String failedHeader, FailureHint hint) {
        SessionSnapshot current = store.current();
        if (!scope.sameSession(current)) return null;
        if (current.refreshExpiresAt <= System.currentTimeMillis()) {
            store.clearIfCurrent(current); return null;
        }
        if (!("Bearer " + current.accessToken).equals(failedHeader)) return current;
        if (current.refreshToken.equals(lastFailedRefresh)
                && System.nanoTime() - lastFailedAt < TimeUnit.SECONDS.toNanos(2)) {
            transientHint(hint); return null;
        }
        JsonObject body = new JsonObject(); body.addProperty("refreshToken", current.refreshToken);
        String discardedRefresh = null;
        try {
            retrofit2.Response<JsonObject> result = auth.refresh(body).execute();
            if (!result.isSuccessful()) {
                if (result.errorBody() != null) result.errorBody().close();
                if (result.code() >= 400 && result.code() < 500 && result.code() != 408 && result.code() != 429) {
                    store.clearIfCurrent(current);
                } else { rememberFailure(current); transientHint(hint); }
                return null;
            }
            JsonObject response = result.body();
            if (response != null && response.has("refreshToken") && response.get("refreshToken").isJsonPrimitive()) {
                discardedRefresh = response.get("refreshToken").getAsString();
            }
            SessionSnapshot replacement = SessionSnapshot.validate(response, current);
            if (!store.replacePreservingMenuComparisonConsent(current, replacement)) {
                revoke(discardedRefresh); return null;
            }
            lastFailedRefresh = null;
            return replacement;
        } catch (IOException transientFailure) {
            rememberFailure(current); transientHint(hint); return null;
        } catch (RuntimeException invalidSession) {
            revoke(discardedRefresh);
            store.clearIfCurrent(current); return null;
        }
    }

    private void rememberFailure(SessionSnapshot current) {
        lastFailedRefresh = current.refreshToken; lastFailedAt = System.nanoTime();
    }

    private static void transientHint(FailureHint hint) {
        if (hint != null) hint.error = new ApiError(503, "REFRESH_UNAVAILABLE",
                "로그인 상태를 확인할 서버에 연결하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    }

    void revoke(String refreshToken) {
        if (refreshToken == null || refreshToken.isEmpty()) return;
        JsonObject body = new JsonObject(); body.addProperty("refreshToken", refreshToken);
        // Independent public client: never refresh or attach the credentials of a newer login.
        auth.logout(body).enqueue(new retrofit2.Callback<Void>() {
            @Override public void onResponse(retrofit2.Call<Void> call, retrofit2.Response<Void> response) {
                if (response.errorBody() != null) response.errorBody().close();
            }
            @Override public void onFailure(retrofit2.Call<Void> call, Throwable failure) { }
        });
    }

    private static int failureCount(Response response) {
        int count = 0;
        do {
            if (response.code() == 401) count++;
            response = response.priorResponse();
        } while (response != null);
        return count;
    }
}
