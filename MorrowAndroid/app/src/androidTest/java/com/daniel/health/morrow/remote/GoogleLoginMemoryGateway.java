package com.daniel.health.morrow.remote;

import android.os.Handler;
import android.os.Looper;
import okhttp3.HttpUrl;

/** Disposable test gateway. Never opens preferences, device credentials or a remote server. */
public final class GoogleLoginMemoryGateway {
    public final HealthGateway gateway;
    public GoogleLoginMemoryGateway(String baseUrl) {
        if (!"127.0.0.1".equals(HttpUrl.get(baseUrl).host())) throw new IllegalArgumentException("Loopback fixture required");
        Handler main = new Handler(Looper.getMainLooper());
        gateway = new HealthGateway(baseUrl, true, new MemoryStore(), main::post);
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        @Override public synchronized SessionSnapshot current() { return current; }
        @Override public synchronized void replace(SessionSnapshot next) { current = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (current == null || !current.sameTokens(expected)) return false;
            current = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (current == null || !current.sameSession(expected)) return false;
            current = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = current; current = null; return previous; }
    }
}
