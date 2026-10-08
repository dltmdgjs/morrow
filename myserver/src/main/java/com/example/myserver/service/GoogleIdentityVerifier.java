package com.example.myserver.service;

public interface GoogleIdentityVerifier {
    VerifiedGoogleIdentity verify(String idToken, String expectedNonce);

    record VerifiedGoogleIdentity(String subject, String email, String name) {
        @Override public String toString() { return "VerifiedGoogleIdentity[identity redacted]"; }
    }
}
