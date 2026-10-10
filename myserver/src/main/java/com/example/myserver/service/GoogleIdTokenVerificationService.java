package com.example.myserver.service;

import com.example.myserver.config.GoogleAuthProperties;
import com.example.myserver.exception.GoogleAuthException;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.List;

@Service
public class GoogleIdTokenVerificationService implements GoogleIdentityVerifier {
    private final GoogleAuthProperties properties;
    private final GoogleIdTokenVerifier verifier;
    public GoogleIdTokenVerificationService(GoogleAuthProperties properties, GoogleIdTokenVerifier verifier) {
        this.properties = properties;
        this.verifier = verifier;
    }

    @Override public VerifiedGoogleIdentity verify(String rawToken, String expectedNonce) {
        if (!properties.enabled()) throw GoogleAuthException.unavailable();
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 16384
                || expectedNonce == null || expectedNonce.isBlank()) throw GoogleAuthException.tokenInvalid();
        final GoogleIdToken token;
        try {
            token = GoogleIdToken.parse(verifier.getJsonFactory(), rawToken);
        } catch (IOException | RuntimeException malformed) {
            throw GoogleAuthException.tokenInvalid();
        }
        try {
            if (!verifier.verify(token)) throw GoogleAuthException.tokenInvalid();
        } catch (IOException unavailable) {
            throw GoogleAuthException.unavailable();
        } catch (GeneralSecurityException | RuntimeException invalid) {
            throw GoogleAuthException.tokenInvalid();
        }
        try {
            return identity(token, expectedNonce);
        } catch (RuntimeException invalidClaims) {
            throw GoogleAuthException.tokenInvalid();
        }
    }

    private VerifiedGoogleIdentity identity(GoogleIdToken token, String expectedNonce) {
        GoogleIdToken.Payload payload = token.getPayload();
        Object nonce = payload.get("nonce");
        Object verified = payload.get("email_verified");
        List<String> audience = payload.getAudienceAsList();
        String subject = payload.getSubject();
        String email = payload.getEmail();
        Long expiresAt = payload.getExpirationTimeSeconds();
        Long issuedAt = payload.getIssuedAtTimeSeconds();
        long now = verifier.getClock().currentTimeMillis() / 1000;
        if (expiresAt == null || issuedAt == null || expiresAt <= now || issuedAt > now
                || audience == null || audience.size() != 1 || !properties.clientId().equals(audience.get(0))
                || !("accounts.google.com".equals(payload.getIssuer()) || "https://accounts.google.com".equals(payload.getIssuer()))
                || !"RS256".equals(token.getHeader().getAlgorithm())
                || !(nonce instanceof String) || !MessageDigest.isEqual(
                        expectedNonce.getBytes(StandardCharsets.UTF_8), ((String) nonce).getBytes(StandardCharsets.UTF_8))
                || !Boolean.TRUE.equals(verified)
                || subject == null || subject.isBlank() || subject.length() > 255
                || email == null || email.isBlank() || email.length() > 255 || !email.contains("@")) {
            throw GoogleAuthException.tokenInvalid();
        }
        Object rawName = payload.get("name");
        String name = rawName instanceof String value && !value.isBlank() ? value.strip() : "Google 회원";
        if (name.length() > 100) name = name.substring(0, 100);
        // Email is profile/contact data only. The stable account key is Google's verified subject.
        return new VerifiedGoogleIdentity(subject, email, name);
    }
}
