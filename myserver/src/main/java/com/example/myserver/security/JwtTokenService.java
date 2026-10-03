package com.example.myserver.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.MalformedJwtException;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtTokenService {
    private static final String TOKEN_TYPE_CLAIM = "tokenType";
    private static final String ACCESS = "ACCESS";
    private static final String REFRESH = "REFRESH";
    private static final String HS256 = "HS256";
    private static final int MINIMUM_HS256_KEY_BYTES = 32;

    private final SecretKey signingKey;
    private final JwtParser parser;
    private final Clock clock;
    private final Duration accessTokenTtl;
    private final Duration refreshTokenTtl;

    public JwtTokenService(
            @Value("${app.jwt.secret}") String base64Secret,
            @Value("${app.jwt.access-token-ttl}") Duration accessTokenTtl,
            @Value("${app.jwt.refresh-token-ttl}") Duration refreshTokenTtl,
            Clock clock) {
        this.signingKey = signingKey(base64Secret);
        this.clock = clock;
        this.accessTokenTtl = requirePositive(accessTokenTtl, "Access Token TTL");
        this.refreshTokenTtl = requirePositive(refreshTokenTtl, "Refresh Token TTL");
        this.parser = Jwts.parser()
                .verifyWith(signingKey)
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    public IssuedJwt issueAccessToken(long memberId) {
        return issue(memberId, ACCESS, accessTokenTtl);
    }

    public IssuedJwt issueRefreshToken(long memberId) {
        return issue(memberId, REFRESH, refreshTokenTtl);
    }

    /**
     * Parses an Access Token for the authentication filter. Refresh Tokens, malformed
     * subjects, expired tokens and tokens signed with another algorithm all fail here.
     */
    public long parseAccessMemberId(String rawToken) {
        return parseMemberId(rawToken, ACCESS);
    }

    public long parseRefreshMemberId(String rawToken) {
        return parseMemberId(rawToken, REFRESH);
    }

    private IssuedJwt issue(long memberId, String tokenType, Duration ttl) {
        if (memberId <= 0) throw new IllegalArgumentException("회원 식별자가 올바르지 않습니다.");
        // JWT NumericDate precision is seconds. Returning the same precision prevents
        // Android from considering a token valid fractionally longer than the JWT parser.
        Instant issuedAt = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = issuedAt.plus(ttl);
        String value = Jwts.builder()
                .subject(Long.toString(memberId))
                .claim(TOKEN_TYPE_CLAIM, tokenType)
                .id(UUID.randomUUID().toString())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey, Jwts.SIG.HS256)
                .compact();
        return new IssuedJwt(value, expiresAt);
    }

    private long parseMemberId(String rawToken, String expectedTokenType) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("JWT가 필요합니다.");
        }
        Jws<Claims> parsed = parser.parseSignedClaims(rawToken);
        if (!HS256.equals(parsed.getHeader().getAlgorithm())) {
            throw new MalformedJwtException("JWT signing algorithm is invalid.");
        }
        Claims claims = parsed.getPayload();
        if (!expectedTokenType.equals(claims.get(TOKEN_TYPE_CLAIM, String.class))) {
            throw new MalformedJwtException("JWT token type is invalid.");
        }
        if (claims.getIssuedAt() == null || claims.getExpiration() == null) {
            throw new MalformedJwtException("JWT time claims are missing.");
        }
        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new MalformedJwtException("JWT subject is missing.");
        }
        try {
            long memberId = Long.parseLong(subject);
            if (memberId <= 0 || !Long.toString(memberId).equals(subject)) {
                throw new MalformedJwtException("JWT subject is invalid.");
            }
            return memberId;
        } catch (NumberFormatException exception) {
            throw new MalformedJwtException("JWT subject is invalid.", exception);
        }
    }

    private static SecretKey signingKey(String base64Secret) {
        if (base64Secret == null || base64Secret.isBlank()) {
            throw new IllegalArgumentException("JWT_SECRET이 필요합니다.");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(base64Secret.strip());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("JWT_SECRET은 Base64 형식이어야 합니다.", exception);
        }
        if (decoded.length < MINIMUM_HS256_KEY_BYTES) {
            throw new IllegalArgumentException("JWT_SECRET은 Base64 decode 기준 32 bytes 이상이어야 합니다.");
        }
        return Keys.hmacShaKeyFor(decoded);
    }

    private static Duration requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + "은 양수여야 합니다.");
        }
        return value;
    }

    public record IssuedJwt(String value, Instant expiresAt) {}
}
