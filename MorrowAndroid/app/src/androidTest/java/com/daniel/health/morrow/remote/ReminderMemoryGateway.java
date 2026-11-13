package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import okhttp3.HttpUrl;

/** Synthetic local session only. Session changes go through the gateway's observed store. */
public final class ReminderMemoryGateway {
    public final HealthGateway gateway;
    private final SessionStore observed;
    private HealthGateway previous;
    private Field instance;
    private boolean installed;

    public ReminderMemoryGateway(String baseUrl) {
        if (!"127.0.0.1".equals(HttpUrl.get(baseUrl).host())) throw new IllegalArgumentException("Loopback fixture required");
        gateway = new HealthGateway(baseUrl, true, new MemoryStore(), Runnable::run);
        try {
            Field field = HealthGateway.class.getDeclaredField("store"); field.setAccessible(true);
            observed = (SessionStore) field.get(gateway);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        replaceAccount(7719234561L, "synthetic-reminder-session");
    }

    public void replaceAccount(long id, String marker) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        observed.replace(new SessionSnapshot(marker, id, "synthetic-reminder-access", "synthetic-reminder-refresh",
                now + 3_600_000L, now + 7 * 86_400_000L, member));
    }

    public void expire() {
        SessionSnapshot current = observed.current();
        if (current == null) return;
        observed.replace(new SessionSnapshot(current.sessionKey, current.memberId, "synthetic-expired-access",
                "synthetic-expired-refresh", 1, 2, current.member));
    }

    public void clear() { observed.clear(); }

    public void install() {
        if (installed) return;
        try {
            instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
            previous = (HealthGateway) instance.get(null); instance.set(null, gateway); installed = true;
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    public HealthGateway previousGateway() { return previous; }

    public void restore() {
        try { if (installed) { instance.set(null, previous); installed = false; } }
        catch (IllegalAccessException failure) { throw new AssertionError(failure); }
    }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current() { return current; }
        public synchronized void replace(SessionSnapshot next) { current = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (current == null || !current.sameTokens(expected) || !current.sameSession(next)) return false;
            current = next; return true;
        }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (current == null || !current.sameTokens(expected)) return false;
            current = null; return true;
        }
        public synchronized SessionSnapshot clear() { SessionSnapshot prior = current; current = null; return prior; }
    }
}
