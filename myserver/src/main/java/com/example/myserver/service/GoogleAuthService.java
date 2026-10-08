package com.example.myserver.service;

import com.example.myserver.config.GoogleAuthProperties;
import com.example.myserver.dto.auth.AuthGoogleChallengeResponse;
import com.example.myserver.dto.auth.AuthGoogleRequest;
import com.example.myserver.dto.auth.AuthSessionResponse;
import com.example.myserver.exception.GoogleAuthException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GoogleAuthService {
    private final GoogleAuthProperties properties;
    private final GoogleLoginChallengeStore challenges;
    private final GoogleIdentityVerifier verifier;
    private final GoogleAccountTransactionService accounts;

    public GoogleAuthService(GoogleAuthProperties properties, GoogleLoginChallengeStore challenges,
                             GoogleIdentityVerifier verifier, GoogleAccountTransactionService accounts) {
        this.properties = properties;
        this.challenges = challenges;
        this.verifier = verifier;
        this.accounts = accounts;
    }
    public AuthGoogleChallengeResponse challenge() {
        if (!properties.enabled()) throw GoogleAuthException.unavailable();
        return challenges.create();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AuthSessionResponse login(AuthGoogleRequest request) {
        if (!properties.enabled()) throw GoogleAuthException.unavailable();
        if (request == null) throw GoogleAuthException.challengeInvalid();
        try (GoogleLoginChallengeStore.Attempt attempt = challenges.claim(request.challengeId(), request.idToken())) {
            try {
                // Verify again on a password retry, so exp/iat and Google certificate validity are never bypassed.
                var identity = verifier.verify(request.idToken(), attempt.nonce());
                attempt.verified(identity);
                AuthSessionResponse response = accounts.login(identity, request.existingPassword(), attempt::requireActive);
                // accounts.login returns only after its independent DB transaction committed successfully.
                attempt.success();
                return response;
            } catch (GoogleAuthException error) {
                switch (error.code()) {
                    case "GOOGLE_TOKEN_INVALID", "GOOGLE_ACCOUNT_CONFLICT" -> attempt.invalidToken();
                    case "GOOGLE_ACCOUNT_LINK_REQUIRED" -> attempt.linkRequired();
                    case "GOOGLE_LINK_PASSWORD_INVALID" -> attempt.wrongPassword();
                    default -> { /* Transient unavailability must not issue or partially persist a session. */ }
                }
                throw error;
            } catch (DataIntegrityViolationException concurrentIdentity) {
                // Uniqueness races roll back the whole transaction. Never leak constraint/credential details.
                attempt.linkRequired();
                throw GoogleAuthException.linkRequired();
            }
        }
    }
}
