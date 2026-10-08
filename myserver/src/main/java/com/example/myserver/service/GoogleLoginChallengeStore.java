package com.example.myserver.service;

import com.example.myserver.dto.auth.AuthGoogleChallengeResponse;
import com.example.myserver.exception.GoogleAuthException;
import com.example.myserver.service.GoogleIdentityVerifier.VerifiedGoogleIdentity;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** In-memory, process-local and bounded. Restarting the server requires a new Google login. */
@Component
public class GoogleLoginChallengeStore {
    private static final Duration TTL = Duration.ofMinutes(5);
    private final Clock clock;
    private final SecureRandom random;
    private final int maxSize;
    private final Map<String, Entry> entries = new HashMap<>();

    @Autowired public GoogleLoginChallengeStore(Clock clock) { this(clock, new SecureRandom(), 4096); }
    public GoogleLoginChallengeStore(Clock clock, SecureRandom random, int maxSize) {
        if (maxSize < 1 || maxSize > 4096) throw new IllegalArgumentException("Challenge capacity must be 1..4096");
        this.clock = clock;
        this.random = random;
        this.maxSize = maxSize;
    }

    public synchronized AuthGoogleChallengeResponse create() {
        Instant now = clock.instant();
        entries.values().removeIf(entry -> !now.isBefore(entry.expiresAt));
        if (entries.size() >= maxSize) throw GoogleAuthException.unavailable();
        String id;
        do { id = randomValue(); } while (entries.containsKey(id));
        Entry entry = new Entry(id, randomValue(), now.plus(TTL));
        entries.put(id, entry);
        return new AuthGoogleChallengeResponse(id, entry.nonce, entry.expiresAt);
    }

    public synchronized Attempt claim(String id, String idToken) {
        Entry entry = id == null || id.length() > 128 ? null : entries.get(id);
        if (entry == null) throw GoogleAuthException.challengeInvalid();
        if (!clock.instant().isBefore(entry.expiresAt)) {
            entries.remove(id);
            throw GoogleAuthException.challengeInvalid();
        }
        // A second concurrent request must not revoke the first request's exclusive attempt.
        if (entry.inFlight) throw GoogleAuthException.challengeInvalid();
        if (idToken == null || idToken.isBlank() || idToken.length() > 16384) {
            entries.remove(id);
            throw GoogleAuthException.tokenInvalid();
        }
        byte[] fingerprint = fingerprint(idToken);
        if (entry.tokenFingerprint != null && !MessageDigest.isEqual(entry.tokenFingerprint, fingerprint)) {
            entries.remove(id);
            throw GoogleAuthException.challengeInvalid();
        }
        entry.inFlight = true;
        return new Attempt(entry, fingerprint);
    }

    private String randomValue() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static byte[] fingerprint(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(
                    (token == null ? "" : token).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public final class Attempt implements AutoCloseable {
        private final Entry entry;
        private final byte[] fingerprint;
        private boolean closed;
        private Attempt(Entry entry, byte[] fingerprint) { this.entry = entry; this.fingerprint = fingerprint; }
        public String nonce() { return entry.nonce; }
        public boolean alreadyVerified() { synchronized (GoogleLoginChallengeStore.this) { return entry.identity != null; } }
        public VerifiedGoogleIdentity identity() { synchronized (GoogleLoginChallengeStore.this) { return entry.identity; } }
        public void verified(VerifiedGoogleIdentity identity) {
            synchronized (GoogleLoginChallengeStore.this) {
                requireActive();
                entry.tokenFingerprint = fingerprint;
                entry.identity = identity;
            }
        }
        public void linkRequired() { synchronized (GoogleLoginChallengeStore.this) { requireActive(); } }
        public void wrongPassword() {
            synchronized (GoogleLoginChallengeStore.this) {
                requireActive();
                if (++entry.passwordFailures >= 5) entries.remove(entry.id);
            }
            throw GoogleAuthException.linkPasswordInvalid();
        }
        public void success() { consume(); }
        public void invalidToken() { consume(); }
        private void consume() {
            synchronized (GoogleLoginChallengeStore.this) { entries.remove(entry.id, entry); }
        }
        public void requireActive() {
            synchronized (GoogleLoginChallengeStore.this) {
                if (closed || entries.get(entry.id) != entry || !clock.instant().isBefore(entry.expiresAt)) {
                    entries.remove(entry.id, entry);
                    throw GoogleAuthException.challengeInvalid();
                }
            }
        }
        @Override public void close() {
            synchronized (GoogleLoginChallengeStore.this) {
                if (!closed) { entry.inFlight = false; closed = true; }
            }
        }
    }

    private static final class Entry {
        final String id;
        final String nonce;
        final Instant expiresAt;
        boolean inFlight;
        byte[] tokenFingerprint;
        VerifiedGoogleIdentity identity;
        int passwordFailures;
        Entry(String id, String nonce, Instant expiresAt) { this.id = id; this.nonce = nonce; this.expiresAt = expiresAt; }
    }
}
