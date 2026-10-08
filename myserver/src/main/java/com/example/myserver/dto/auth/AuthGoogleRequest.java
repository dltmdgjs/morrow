package com.example.myserver.dto.auth;

/** Credentials must never be logged; validation is intentionally performed with generic auth errors. */
public record AuthGoogleRequest(String challengeId, String idToken, String existingPassword) {
    @Override public String toString() { return "AuthGoogleRequest[credentials redacted]"; }
}
