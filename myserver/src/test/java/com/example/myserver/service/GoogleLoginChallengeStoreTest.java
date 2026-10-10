package com.example.myserver.service;

import com.example.myserver.exception.GoogleAuthException;
import com.example.myserver.service.GoogleIdentityVerifier.VerifiedGoogleIdentity;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** In-memory state-machine tests only; no Spring context, Google requests, database, or sleeping. */
class GoogleLoginChallengeStoreTest {
    private static final Instant NOW = Instant.parse("2026-10-08T00:00:00Z");
    private static final String ID_TOKEN = "exact-google-id-token";
    private static final VerifiedGoogleIdentity IDENTITY =
            new VerifiedGoogleIdentity("google-subject-123", "member@example.com", "Google Member");

    @Test
    void createsDistinctOpaqueChallengesWithFiveMinuteExpiry() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));

        var first = store.create();
        var second = store.create();

        assertThat(first.challengeId()).isNotBlank().isNotEqualTo(second.challengeId());
        assertThat(first.nonce()).isNotBlank().isNotEqualTo(second.nonce());
        assertThat(first.challengeId()).isNotEqualTo(first.nonce());
        assertThat(first.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(5)));
        try (var attempt = store.claim(first.challengeId(), ID_TOKEN)) {
            assertThat(attempt.nonce()).isEqualTo(first.nonce());
            assertThat(attempt.alreadyVerified()).isFalse();
        }
    }

    @Test
    void rejectsUnknownBlankAndNullChallengeIds() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));

        assertChallengeInvalid(() -> store.claim("unknown-challenge", ID_TOKEN));
        assertChallengeInvalid(() -> store.claim("", ID_TOKEN));
        assertChallengeInvalid(() -> store.claim(null, ID_TOKEN));
    }

    @Test
    void expiresAtExactFiveMinuteBoundaryWithoutSleeping() {
        MutableClock clock = new MutableClock(NOW);
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(clock);
        var challenge = store.create();

        clock.set(NOW.plus(Duration.ofMinutes(5)).minusSeconds(1));
        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(attempt.nonce()).isEqualTo(challenge.nonce());
        }
        clock.set(NOW.plus(Duration.ofMinutes(5)));

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void anInFlightAttemptCannotMarkIdentityVerifiedAfterChallengeExpires() {
        MutableClock clock = new MutableClock(NOW);
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(clock);
        var challenge = store.create();

        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            clock.set(NOW.plus(Duration.ofMinutes(5)));

            assertChallengeInvalid(() -> attempt.verified(IDENTITY));
        }
        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void defaultCapacityIsBoundedAt4096AndDoesNotEvictLiveChallenges() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var first = store.create();
        for (int i = 1; i < 4096; i++) {
            store.create();
        }

        assertUnavailable(store::create);
        try (var attempt = store.claim(first.challengeId(), ID_TOKEN)) {
            assertThat(attempt.nonce()).isEqualTo(first.nonce());
            attempt.success();
        }
        assertThat(store.create().challengeId()).isNotBlank();
    }

    @Test
    void expiredEntriesAreReclaimedBeforeCapacityCheck() {
        MutableClock clock = new MutableClock(NOW);
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(clock, new SecureRandom(), 1);
        var expired = store.create();
        assertUnavailable(store::create);

        clock.set(NOW.plus(Duration.ofMinutes(5)));
        var replacement = store.create();

        assertThat(replacement.challengeId()).isNotEqualTo(expired.challengeId());
        assertChallengeInvalid(() -> store.claim(expired.challengeId(), ID_TOKEN));
        try (var attempt = store.claim(replacement.challengeId(), ID_TOKEN)) {
            assertThat(attempt.nonce()).isEqualTo(replacement.nonce());
        }
    }

    @Test
    void closingAnUnfinishedAttemptReleasesClaimWithoutConsumingChallenge() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();

        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(attempt.alreadyVerified()).isFalse();
        }
        try (var retry = store.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(retry.alreadyVerified()).isFalse();
            assertThat(retry.nonce()).isEqualTo(challenge.nonce());
        }
    }

    @Test
    void concurrentDuplicateClaimIsRejectedWithoutConsumingActiveAttempt() throws Exception {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();
        var executor = Executors.newSingleThreadExecutor();

        try (var first = store.claim(challenge.challengeId(), ID_TOKEN)) {
            var duplicate = executor.submit(() -> {
                try (var ignored = store.claim(challenge.challengeId(), ID_TOKEN)) {
                    return (GoogleAuthException) null;
                } catch (GoogleAuthException exception) {
                    return exception;
                }
            });
            GoogleAuthException failure = duplicate.get(2, TimeUnit.SECONDS);
            assertThat(failure).isNotNull();
            assertThat(failure.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(failure.code()).isEqualTo("GOOGLE_CHALLENGE_INVALID");
            assertThat(first.nonce()).isEqualTo(challenge.nonce());
            first.verified(IDENTITY);
            first.success();
        } finally {
            executor.shutdownNow();
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void successfulAttemptCannotBeReplayed() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();

        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            attempt.verified(IDENTITY);
            attempt.success();
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void rejectedIdTokenConsumesChallenge() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();

        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            attempt.invalidToken();
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void linkRetryRetainsVerifiedIdentityOnlyForTheExactSameIdToken() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();

        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(attempt.alreadyVerified()).isFalse();
            attempt.verified(IDENTITY);
            attempt.linkRequired();
        }
        try (var retry = store.claim(challenge.challengeId(), ID_TOKEN)) {
            assertThat(retry.alreadyVerified()).isTrue();
            assertThat(retry.identity()).isEqualTo(IDENTITY);
            assertThat(retry.nonce()).isEqualTo(challenge.nonce());
            retry.success();
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void aDifferentIdTokenCannotReuseALinkPendingChallengeAndConsumesIt() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();
        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            attempt.verified(IDENTITY);
            attempt.linkRequired();
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN + "-different"));
        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void fifthWrongLinkPasswordConsumesChallengeAndBlocksFurtherRetries() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var challenge = store.create();
        try (var attempt = store.claim(challenge.challengeId(), ID_TOKEN)) {
            attempt.verified(IDENTITY);
            attempt.linkRequired();
        }

        for (int failure = 1; failure <= 5; failure++) {
            try (var retry = store.claim(challenge.challengeId(), ID_TOKEN)) {
                assertThat(retry.alreadyVerified()).isTrue();
                assertThat(retry.identity()).isEqualTo(IDENTITY);
                assertWrongPassword(retry::wrongPassword);
            }
        }

        assertChallengeInvalid(() -> store.claim(challenge.challengeId(), ID_TOKEN));
    }

    @Test
    void passwordRetryBudgetIsPerChallenge() {
        GoogleLoginChallengeStore store = new GoogleLoginChallengeStore(Clock.fixed(NOW, ZoneOffset.UTC));
        var first = store.create();
        try (var attempt = store.claim(first.challengeId(), ID_TOKEN)) {
            attempt.verified(IDENTITY);
            attempt.linkRequired();
        }
        for (int failure = 1; failure <= 5; failure++) {
            try (var retry = store.claim(first.challengeId(), ID_TOKEN)) {
                assertWrongPassword(retry::wrongPassword);
            }
        }

        var second = store.create();
        try (var attempt = store.claim(second.challengeId(), ID_TOKEN)) {
            assertThat(attempt.alreadyVerified()).isFalse();
            attempt.verified(IDENTITY);
            attempt.linkRequired();
            assertWrongPassword(attempt::wrongPassword);
        }
        try (var retry = store.claim(second.challengeId(), ID_TOKEN)) {
            assertThat(retry.identity()).isEqualTo(IDENTITY);
            retry.success();
        }
    }

    private static void assertChallengeInvalid(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
            assertThat(exception.code()).isEqualTo("GOOGLE_CHALLENGE_INVALID");
        });
    }

    private static void assertUnavailable(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(exception.code()).isEqualTo("GOOGLE_LOGIN_UNAVAILABLE");
        });
    }

    private static void assertWrongPassword(ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(GoogleAuthException.class, exception -> {
            assertThat(exception.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(exception.code()).isEqualTo("GOOGLE_LINK_PASSWORD_INVALID");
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
