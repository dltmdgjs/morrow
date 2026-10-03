package com.daniel.health.morrow.remote;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLException;
import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** No redirects, transparent mutation retries, request logging or permissive TLS overrides. */
final class Transport {
    private Transport() { }

    static HttpUrl baseUrl(String value, boolean debug) {
        HttpUrl url = HttpUrl.get(value);
        if (!url.username().isEmpty() || !url.password().isEmpty() || url.query() != null
                || url.fragment() != null || !"/".equals(url.encodedPath())) {
            throw new IllegalArgumentException("API_BASE_URL must be a server root without credentials, query or path");
        }
        if (!url.isHttps() && !(debug && privateHost(url.host()))) {
            throw new IllegalArgumentException("HTTPS is required; only debug local development may use HTTP");
        }
        return url;
    }

    static OkHttpClient.Builder client() {
        return client(false);
    }

    static OkHttpClient.Builder client(boolean recoverReads) {
        ConnectionPool pool = new ConnectionPool();
        return new OkHttpClient.Builder().connectionPool(pool).connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(120, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .addInterceptor(new SafeReadRecovery(recoverReads, pool))
                .addNetworkInterceptor(new ReplayBoundary());
    }

    static boolean authenticationRetryAllowed(Request request) {
        Attempt attempt = request.tag(Attempt.class);
        return attempt != null && !attempt.authFollowUpUsed;
    }

    static boolean sameOrigin(HttpUrl first, HttpUrl second) {
        return first.scheme().equals(second.scheme()) && first.host().equals(second.host())
                && first.port() == second.port();
    }

    private static boolean privateHost(String host) {
        if ("localhost".equals(host) || "::1".equals(host)) return true;
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return false;
        int[] octets = new int[4];
        try {
            for (int i = 0; i < 4; i++) {
                octets[i] = Integer.parseInt(parts[i]);
                if (octets[i] < 0 || octets[i] > 255) return false;
            }
        } catch (NumberFormatException invalid) { return false; }
        return octets[0] == 127 || octets[0] == 10 || octets[0] == 192 && octets[1] == 168
                || octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31;
    }

    private static final class Attempt {
        int exchanges;
        int previousStatus;
        boolean authFollowUpUsed;
        boolean readRecoveryAllowed;
    }

    /** Recover a stale keep-alive/read connection once without ever replaying a write. */
    private static final class SafeReadRecovery implements Interceptor {
        private final boolean enabled;
        private final ConnectionPool pool;

        SafeReadRecovery(boolean enabled, ConnectionPool pool) { this.enabled = enabled; this.pool = pool; }

        @Override public Response intercept(Chain chain) throws IOException {
            Attempt attempt = new Attempt();
            Request request = chain.request().newBuilder().tag(Attempt.class, attempt).build();
            boolean read = "GET".equals(request.method()) || "HEAD".equals(request.method());
            if (!enabled || !read) return chain.proceed(request);
            try {
                return chain.proceed(request);
            } catch (IOException first) {
                if (chain.call().isCanceled() || first instanceof InterruptedIOException
                        || first instanceof SSLException || first instanceof ProtocolException) throw first;
                // Only idle sockets are evicted. Running record writes and chat calls are untouched.
                pool.evictAll();
                attempt.readRecoveryAllowed = true;
                try {
                    // Application interceptors rerun, so a logged-out/replaced session cannot replay.
                    return chain.proceed(request);
                } catch (IOException second) {
                    second.addSuppressed(first);
                    throw second;
                }
            }
        }
    }

    private static final class ReplayBoundary implements Interceptor {
        @Override public Response intercept(Chain chain) throws IOException {
            Attempt attempt = chain.request().tag(Attempt.class);
            if (attempt == null) throw new ProtocolException("Missing request replay boundary");
            if (attempt.exchanges > 0) {
                if (attempt.readRecoveryAllowed) {
                    // Explicit GET/HEAD recovery only, never OkHttp's implicit write replay.
                } else if (attempt.previousStatus == 401 && !attempt.authFollowUpUsed) {
                    attempt.authFollowUpUsed = true;
                } else {
                    throw new ProtocolException("Automatic request replay is not permitted");
                }
            }
            attempt.readRecoveryAllowed = false;
            attempt.exchanges++;
            attempt.previousStatus = 0;
            Response response = chain.proceed(chain.request());
            attempt.previousStatus = response.code();
            if (response.code() == 503 && "0".equals(response.header("Retry-After"))) {
                return response.newBuilder().removeHeader("Retry-After").build();
            }
            return response;
        }
    }
}
