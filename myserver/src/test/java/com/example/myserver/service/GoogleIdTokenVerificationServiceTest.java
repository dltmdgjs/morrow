package com.example.myserver.service;

import com.example.myserver.config.GoogleAuthProperties;
import com.example.myserver.exception.GoogleAuthException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.googleapis.auth.oauth2.GooglePublicKeysManager;
import com.google.api.client.json.gson.GsonFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** Real RS256 signature verification with an in-memory Google key fixture; no HTTP or Spring context. */
class GoogleIdTokenVerificationServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");
    private static final String CLIENT_ID = "test-web-client.apps.googleusercontent.com";
    private static final String NONCE = "server-generated-nonce";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();
    private static KeyPair googleKeys;
    private static KeyPair untrustedKeys;

    private GoogleIdTokenVerificationService service;

    @BeforeAll
    static void createSigningFixtures() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        googleKeys = generator.generateKeyPair();
        untrustedKeys = generator.generateKeyPair();
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new GoogleIdTokenVerificationService(
                new GoogleAuthProperties(true, CLIENT_ID), verifierFixture());
    }

    @Test
    void verifiesRealGoogleSignatureAndReturnsStableSubject() throws Exception {
        var identity = service.verify(signedToken(claims()), NONCE);

        assertThat(identity.subject()).isEqualTo("google-subject-123");
        assertThat(identity.email()).isEqualTo("member@example.com");
        assertThat(identity.name()).isEqualTo("Google Member");
    }

    @Test
    void acceptsBothDocumentedGoogleIssuerSpellings() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("iss", "accounts.google.com");

        assertThat(service.verify(signedToken(payload), NONCE).subject())
                .isEqualTo("google-subject-123");
    }

    @Test
    void rejectsTokenSignedByAnUntrustedRsaKey() throws Exception {
        assertInvalid(signedToken(claims(), untrustedKeys.getPrivate()), NONCE);
    }

    @Test
    void rejectsPayloadTamperingWithoutAReplacementSignature() throws Exception {
        String[] parts = signedToken(claims()).split("\\.");
        Map<String, Object> tampered = claims();
        tampered.put("sub", "attacker-subject");
        parts[1] = encode(JSON.writeValueAsBytes(tampered));

        assertInvalid(String.join(".", parts), NONCE);
    }

    @Test
    void rejectsWrongIssuerEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("iss", "https://attacker.example");

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsAnotherOauthClientAudienceEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("aud", "other-client.apps.googleusercontent.com");

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsMultipleAudiencesEvenWhenOneIsTheConfiguredClient() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("aud", List.of(CLIENT_ID, "other-client.apps.googleusercontent.com"));

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsExpiredTokenEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("exp", NOW.minusSeconds(1).getEpochSecond());

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsTokenAtExactExpirationSecondWithoutClockSkew() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("exp", NOW.getEpochSecond());

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsFutureIssuedTokenEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("iat", NOW.plusSeconds(60).getEpochSecond());

        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsMissingRequiredStandardClaimsInsteadOfLeakingVerifierExceptions() throws Exception {
        for (String requiredClaim : List.of("iss", "aud", "iat", "exp")) {
            Map<String, Object> payload = claims();
            payload.remove(requiredClaim);

            assertInvalid(signedToken(payload), NONCE);
        }
    }

    @Test
    void rejectsMissingOrMismatchedNonceEvenWithValidSignature() throws Exception {
        assertInvalid(signedToken(claims()), "another-challenge-nonce");
        Map<String, Object> payload = claims();
        payload.remove("nonce");
        assertInvalid(signedToken(payload), NONCE);
        payload.put("nonce", "");
        assertInvalid(signedToken(payload), NONCE);
        payload.put("nonce", 123);
        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsMissingOrBlankServerExpectedNonce() throws Exception {
        String token = signedToken(claims());

        assertInvalid(token, null);
        assertInvalid(token, "");
        assertInvalid(token, "   ");
    }

    @Test
    void rejectsMissingOrBlankGoogleSubjectEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.remove("sub");
        assertInvalid(signedToken(payload), NONCE);
        payload.put("sub", "   ");
        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsUnverifiedOrMissingEmailVerificationEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.put("email_verified", false);
        assertInvalid(signedToken(payload), NONCE);
        payload.remove("email_verified");
        assertInvalid(signedToken(payload), NONCE);
        payload.put("email_verified", "true");
        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsMissingOrBlankEmailEvenWithValidSignature() throws Exception {
        Map<String, Object> payload = claims();
        payload.remove("email");
        assertInvalid(signedToken(payload), NONCE);
        payload.put("email", "   ");
        assertInvalid(signedToken(payload), NONCE);
    }

    @Test
    void rejectsMalformedAndEmptyCompactTokens() {
        assertInvalid("not-a-jwt", NONCE);
        assertInvalid("", NONCE);
        assertInvalid(null, NONCE);
    }

    @Test
    void disabledFeatureDoesNotAttemptGoogleTokenVerification() throws Exception {
        GoogleIdTokenVerifier verifier = mock(GoogleIdTokenVerifier.class);
        GoogleIdTokenVerificationService disabled = new GoogleIdTokenVerificationService(
                new GoogleAuthProperties(false, CLIENT_ID), verifier);

        assertThatThrownBy(() -> disabled.verify(signedToken(claims()), NONCE))
                .isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(exception.code()).isEqualTo("GOOGLE_LOGIN_UNAVAILABLE");
                });
        org.mockito.Mockito.verifyNoInteractions(verifier);
    }

    @Test
    void unavailableCertificateProviderIsReportedAsUnavailableNotInvalidCredentials() throws Exception {
        GoogleIdTokenVerifier verifier = mock(GoogleIdTokenVerifier.class);
        when(verifier.getJsonFactory()).thenReturn(GsonFactory.getDefaultInstance());
        when(verifier.getClock()).thenReturn(() -> NOW.toEpochMilli());
        when(verifier.verify(any(GoogleIdToken.class))).thenThrow(new IOException("fixture unavailable"));
        GoogleIdTokenVerificationService unavailable = new GoogleIdTokenVerificationService(
                new GoogleAuthProperties(true, CLIENT_ID), verifier);

        assertThatThrownBy(() -> unavailable.verify(signedToken(claims()), NONCE))
                .isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(exception.code()).isEqualTo("GOOGLE_LOGIN_UNAVAILABLE");
                });
    }

    private static GoogleIdTokenVerifier verifierFixture() throws Exception {
        GooglePublicKeysManager keys = mock(GooglePublicKeysManager.class);
        when(keys.getJsonFactory()).thenReturn(GsonFactory.getDefaultInstance());
        when(keys.getPublicKeys()).thenReturn(List.of(googleKeys.getPublic()));
        GoogleIdTokenVerifier.Builder builder = new GoogleIdTokenVerifier.Builder(keys);
        builder.setAudience(List.of(CLIENT_ID));
        builder.setClock(() -> NOW.toEpochMilli());
        builder.setAcceptableTimeSkewSeconds(0);
        return builder.build();
    }

    private static Map<String, Object> claims() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", "https://accounts.google.com");
        payload.put("aud", CLIENT_ID);
        payload.put("sub", "google-subject-123");
        payload.put("iat", NOW.minusSeconds(30).getEpochSecond());
        payload.put("exp", NOW.plusSeconds(300).getEpochSecond());
        payload.put("nonce", NONCE);
        payload.put("email", "member@example.com");
        payload.put("email_verified", true);
        payload.put("name", "Google Member");
        return payload;
    }

    private static String signedToken(Map<String, Object> payload) throws Exception {
        return signedToken(payload, googleKeys.getPrivate());
    }

    private static String signedToken(Map<String, Object> payload, PrivateKey key) throws Exception {
        String header = encode(JSON.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT")));
        String body = encode(JSON.writeValueAsBytes(payload));
        String signed = header + "." + body;
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key);
        signature.update(signed.getBytes(StandardCharsets.US_ASCII));
        return signed + "." + encode(signature.sign());
    }

    private static String encode(byte[] bytes) {
        return BASE64_URL.encodeToString(bytes);
    }

    private void assertInvalid(String token, String nonce) {
        assertThatThrownBy(() -> service.verify(token, nonce))
                .isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(exception.code()).isEqualTo("GOOGLE_TOKEN_INVALID");
                });
    }
}
