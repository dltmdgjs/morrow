package com.example.myserver.security;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {
    private static final byte[] KEY_BYTES =
            "0123456789abcdef0123456789abcdef".getBytes();
    private static final String SECRET = Base64.getEncoder().encodeToString(KEY_BYTES);
    private static final Instant NOW = Instant.parse("2026-08-23T00:00:00Z");

    @Test
    void accessAndRefreshTokensHaveSeparatedPurposes() {
        MutableClock clock = new MutableClock(NOW);
        JwtTokenService service = service(SECRET, clock);

        var access = service.issueAccessToken(41L);
        var refresh = service.issueRefreshToken(41L);

        assertThat(service.parseAccessMemberId(access.value())).isEqualTo(41L);
        assertThat(service.parseRefreshMemberId(refresh.value())).isEqualTo(41L);
        assertThatThrownBy(() -> service.parseAccessMemberId(refresh.value()))
                .isInstanceOf(JwtException.class);
        assertThat(access.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
        assertThat(refresh.expiresAt()).isEqualTo(NOW.plus(Duration.ofDays(30)));
    }

    @Test
    void expiryUsesInjectedClockWithoutSleeping() {
        MutableClock clock = new MutableClock(NOW);
        JwtTokenService service = service(SECRET, clock);
        String access = service.issueAccessToken(7L).value();

        clock.set(NOW.plus(Duration.ofMinutes(31)));

        assertThatThrownBy(() -> service.parseAccessMemberId(access))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void tamperedTokenAndInvalidSubjectAreRejected() {
        MutableClock clock = new MutableClock(NOW);
        JwtTokenService service = service(SECRET, clock);
        String valid = service.issueAccessToken(9L).value();
        String[] parts = valid.split("\\.");
        char first = parts[2].charAt(0);
        parts[2] = (first == 'A' ? 'B' : 'A') + parts[2].substring(1);

        assertThatThrownBy(() -> service.parseAccessMemberId(String.join(".", parts)))
                .isInstanceOf(JwtException.class);

        String zeroSubject = Jwts.builder()
                .subject("0")
                .claim("tokenType", "ACCESS")
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(KEY_BYTES), Jwts.SIG.HS256)
                .compact();
        assertThatThrownBy(() -> service.parseAccessMemberId(zeroSubject))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void nonHs256TokenIsRejectedEvenWhenItsSignatureIsValid() {
        byte[] longKey = "0123456789abcdef0123456789abcdef0123456789abcdef".getBytes();
        String secret = Base64.getEncoder().encodeToString(longKey);
        MutableClock clock = new MutableClock(NOW);
        JwtTokenService service = service(secret, clock);
        String hs384 = Jwts.builder()
                .subject("5")
                .claim("tokenType", "ACCESS")
                .issuedAt(Date.from(NOW))
                .expiration(Date.from(NOW.plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(longKey), Jwts.SIG.HS384)
                .compact();

        assertThatThrownBy(() -> service.parseAccessMemberId(hs384))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void secretMustBeBase64AndAtLeast256Bits() {
        assertThatThrownBy(() -> service("not-base64", new MutableClock(NOW)))
                .isInstanceOf(IllegalArgumentException.class);
        String weak = Base64.getEncoder().encodeToString("too-short".getBytes());
        assertThatThrownBy(() -> service(weak, new MutableClock(NOW)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static JwtTokenService service(String secret, Clock clock) {
        return new JwtTokenService(
                secret,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                clock);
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
