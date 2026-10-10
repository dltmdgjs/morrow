package com.example.myserver.service;

import com.example.myserver.config.GoogleAuthProperties;
import com.example.myserver.dto.auth.AuthGoogleRequest;
import com.example.myserver.dto.auth.AuthSessionResponse;
import com.example.myserver.dto.member.MemberResponse;
import com.example.myserver.exception.GoogleAuthException;
import com.example.myserver.service.GoogleIdentityVerifier.VerifiedGoogleIdentity;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Unit orchestration checks with a real in-memory challenge store and mocked verification/account boundaries. */
class GoogleAuthServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");
    private static final String CLIENT_ID = "test-web-client.apps.googleusercontent.com";
    private static final String ID_TOKEN = "exact-google-id-token";
    private static final VerifiedGoogleIdentity IDENTITY =
            new VerifiedGoogleIdentity("google-subject-123", "member@example.com", "Google Member");
    private static final AuthSessionResponse SESSION = new AuthSessionResponse(
            "own-access-token", "own-refresh-token", NOW.plus(Duration.ofMinutes(30)), NOW.plus(Duration.ofDays(30)),
            new MemberResponse(7L, "member@example.com", "Google Member", null, null, null, null,
                    null, null, null, false));

    private MutableClock clock;
    private GoogleLoginChallengeStore challenges;
    private GoogleIdentityVerifier verifier;
    private GoogleAccountTransactionService accounts;
    private GoogleAuthService service;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(NOW);
        challenges = new GoogleLoginChallengeStore(clock);
        verifier = mock(GoogleIdentityVerifier.class);
        accounts = mock(GoogleAccountTransactionService.class);
        service = new GoogleAuthService(new GoogleAuthProperties(true, CLIENT_ID), challenges, verifier, accounts);
        when(verifier.verify(eq(ID_TOKEN), anyString())).thenReturn(IDENTITY);
        when(accounts.login(eq(IDENTITY), nullable(String.class), any(Runnable.class))).thenAnswer(invocation -> {
            invocation.getArgument(2, Runnable.class).run();
            return SESSION;
        });
    }

    @Test
    void disabledChallengeAndLoginNeverTouchStateVerifierOrAccounts() {
        GoogleLoginChallengeStore untouchedChallenges = mock(GoogleLoginChallengeStore.class);
        GoogleAuthService disabled = new GoogleAuthService(new GoogleAuthProperties(false, CLIENT_ID),
                untouchedChallenges, verifier, accounts);

        assertError(disabled::challenge, HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_LOGIN_UNAVAILABLE");
        assertError(() -> disabled.login(new AuthGoogleRequest("unknown", ID_TOKEN, null)),
                HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_LOGIN_UNAVAILABLE");

        verifyNoInteractions(untouchedChallenges, verifier, accounts);
    }

    @Test
    void challengeCreationDoesNotInvokeVerifierOrAccountPersistence() {
        var challenge = service.challenge();

        assertThat(challenge.challengeId()).isNotBlank();
        assertThat(challenge.nonce()).isNotBlank();
        assertThat(challenge.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        verifyNoInteractions(verifier, accounts);
    }

    @Test
    void nullRequestIsRejectedBeforeVerificationAndPersistence() {
        assertError(() -> service.login(null), HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID");

        verifyNoInteractions(verifier, accounts);
    }

    @Test
    void invalidGoogleTokenConsumesChallengeAndReplayCannotReachVerifier() {
        var challenge = service.challenge();
        when(verifier.verify(ID_TOKEN, challenge.nonce())).thenThrow(GoogleAuthException.tokenInvalid());
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null);

        assertError(() -> service.login(request), HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID");
        assertError(() -> service.login(request), HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID");

        verify(verifier, times(1)).verify(ID_TOKEN, challenge.nonce());
        verifyNoInteractions(accounts);
    }

    @Test
    void accountLinkRequiredReturns409AndExactTokenPasswordRetryCanSucceed() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(GoogleAuthException.linkRequired());

        assertError(() -> service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null)),
                HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_LINK_REQUIRED");
        try (var pending = challenges.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(pending.alreadyVerified()).isTrue();
            assertThat(pending.identity()).isEqualTo(IDENTITY);
        }
        AuthSessionResponse response = service.login(
                new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, "existing-password"));

        assertThat(response).isSameAs(SESSION);
        verify(verifier, times(2)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts).login(eq(IDENTITY), isNull(), any(Runnable.class));
        verify(accounts).login(eq(IDENTITY), eq("existing-password"), any(Runnable.class));
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);
    }

    @Test
    void anotherTokenCannotReplaceTheTokenWaitingForAccountLinking() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(GoogleAuthException.linkRequired());
        assertError(() -> service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null)),
                HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_LINK_REQUIRED");

        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN + "-different");
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);

        verify(verifier, times(1)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
    }

    @Test
    void cachedIdentityDoesNotBypassTokenReverificationOnPasswordRetry() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(GoogleAuthException.linkRequired());
        when(verifier.verify(ID_TOKEN, challenge.nonce()))
                .thenReturn(IDENTITY).thenThrow(GoogleAuthException.tokenInvalid());
        assertError(() -> service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null)),
                HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_LINK_REQUIRED");

        assertError(() -> service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, "existing-password")),
                HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID");
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);

        verify(verifier, times(2)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
    }

    @Test
    void fifthWrongPasswordConsumesChallengeAndSixthAttemptCannotVerifyOrPersist() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), eq("wrong-password"), any(Runnable.class)))
                .thenThrow(GoogleAuthException.linkPasswordInvalid());
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, "wrong-password");

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertError(() -> service.login(request), HttpStatus.UNPROCESSABLE_ENTITY, "GOOGLE_LINK_PASSWORD_INVALID");
        }
        assertError(() -> service.login(request), HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID");

        verify(verifier, times(5)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(5)).login(eq(IDENTITY), eq("wrong-password"), any(Runnable.class));
    }

    @Test
    void accountConflictConsumesChallengeWithoutTreatingItAsWrongPassword() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), eq("existing-password"), any(Runnable.class)))
                .thenThrow(GoogleAuthException.accountConflict());
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, "existing-password");

        // wrongPassword() always throws 422, so retaining the 409 also guards against incrementing that branch.
        assertError(() -> service.login(request), HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_CONFLICT");
        assertError(() -> service.login(request), HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID");

        verify(verifier, times(1)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(1)).login(eq(IDENTITY), eq("existing-password"), any(Runnable.class));
    }

    @Test
    void successConsumesChallengeOnlyAfterAccountBoundaryReturns() {
        var challenge = service.challenge();
        AtomicBoolean accountCompleted = new AtomicBoolean();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class))).thenAnswer(invocation -> {
            // This would fail if orchestration had consumed the challenge before account persistence completed.
            invocation.getArgument(2, Runnable.class).run();
            accountCompleted.set(true);
            return SESSION;
        });

        AuthSessionResponse response = service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null));

        assertThat(accountCompleted).isTrue();
        assertThat(response).isSameAs(SESSION);
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);
        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
    }

    @Test
    void runtimeAccountFailurePreservesChallengeAndAllowsExactTokenRetry() {
        var challenge = service.challenge();
        IllegalStateException temporaryFailure = new IllegalStateException("fixture account failure");
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(temporaryFailure)
                .thenAnswer(invocation -> {
                    invocation.getArgument(2, Runnable.class).run();
                    return SESSION;
                });
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null);

        assertThatThrownBy(() -> service.login(request)).isSameAs(temporaryFailure);
        try (var pending = challenges.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(pending.alreadyVerified()).isTrue();
            assertThat(pending.identity()).isEqualTo(IDENTITY);
        }
        assertThat(service.login(request)).isSameAs(SESSION);

        verify(verifier, times(2)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(2)).login(eq(IDENTITY), isNull(), any(Runnable.class));
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);
    }

    @Test
    void runtimeAccountFailureStillPinsTheVerifiedTokenAndRejectsReplacement() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(new IllegalStateException("fixture account failure"));
        assertThatThrownBy(() -> service.login(new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null)))
                .isInstanceOf(IllegalStateException.class);

        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN + "-different");
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);

        verify(verifier, times(1)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
    }

    @Test
    void challengeExpiringDuringVerificationCannotReachAccountPersistence() {
        var challenge = service.challenge();
        when(verifier.verify(ID_TOKEN, challenge.nonce())).thenAnswer(invocation -> {
            clock.set(NOW.plus(Duration.ofMinutes(5)));
            return IDENTITY;
        });

        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);

        verify(verifier, times(1)).verify(ID_TOKEN, challenge.nonce());
        verifyNoInteractions(accounts);
    }

    @Test
    void accountBoundaryReceivesAnActiveCheckThatRejectsExpiryAfterLockWaits() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class))).thenAnswer(invocation -> {
            clock.set(NOW.plus(Duration.ofMinutes(5)));
            invocation.getArgument(2, Runnable.class).run();
            return SESSION;
        });

        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);

        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
    }

    @Test
    void transientVerifierUnavailabilityDoesNotConsumeChallenge() {
        var challenge = service.challenge();
        when(verifier.verify(ID_TOKEN, challenge.nonce()))
                .thenThrow(GoogleAuthException.unavailable()).thenReturn(IDENTITY);
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null);

        assertError(() -> service.login(request), HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_LOGIN_UNAVAILABLE");
        verifyNoInteractions(accounts);
        assertThat(service.login(request)).isSameAs(SESSION);

        verify(verifier, times(2)).verify(ID_TOKEN, challenge.nonce());
        verify(accounts, times(1)).login(eq(IDENTITY), isNull(), any(Runnable.class));
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);
    }

    @Test
    void uniquenessRaceReturnsGenericLinkRequiredAndKeepsSafeRetry() {
        var challenge = service.challenge();
        when(accounts.login(eq(IDENTITY), isNull(), any(Runnable.class)))
                .thenThrow(new DataIntegrityViolationException("private constraint diagnostics"))
                .thenAnswer(invocation -> {
                    invocation.getArgument(2, Runnable.class).run();
                    return SESSION;
                });
        AuthGoogleRequest request = new AuthGoogleRequest(challenge.challengeId(), ID_TOKEN, null);

        assertThatThrownBy(() -> service.login(request)).isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(exception.code()).isEqualTo("GOOGLE_ACCOUNT_LINK_REQUIRED");
            assertThat(exception.getMessage()).doesNotContain("private", "constraint", "diagnostics");
        });
        assertThat(service.login(request)).isSameAs(SESSION);
        assertChallengeInvalid(challenge.challengeId(), ID_TOKEN);
    }

    @Test
    void verificationOrchestrationDoesNotRunInsideAnOuterDatabaseTransaction() throws Exception {
        Transactional annotation = GoogleAuthService.class.getMethod("login", AuthGoogleRequest.class)
                .getAnnotation(Transactional.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
    }

    private void assertChallengeInvalid(String challengeId, String token) {
        assertError(() -> service.login(new AuthGoogleRequest(challengeId, token, null)),
                HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID");
    }

    private static void assertError(ThrowingCallable action, HttpStatus status, String code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(status);
            assertThat(exception.code()).isEqualTo(code);
        });
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
