package com.example.myserver.service;

import com.example.myserver.domain.auth.RefreshToken;
import com.example.myserver.domain.member.Member;
import com.example.myserver.exception.InvalidRefreshTokenException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RefreshTokenRepository;
import com.example.myserver.security.JwtTokenService;
import io.jsonwebtoken.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class AuthTokenService {
    private final RefreshTokenRepository refreshTokens;
    private final MemberRepository members;
    private final JwtTokenService jwtTokens;
    private final Clock clock;

    public AuthTokenService(
            RefreshTokenRepository refreshTokens,
            MemberRepository members,
            JwtTokenService jwtTokens,
            Clock clock) {
        this.refreshTokens = refreshTokens;
        this.members = members;
        this.jwtTokens = jwtTokens;
        this.clock = clock;
    }

    @Transactional
    public AuthTokens issue(Member member) {
        if (member == null || member.getId() == null || member.getId() <= 0) {
            throw new IllegalArgumentException("저장된 회원이 필요합니다.");
        }
        return issueAndPersist(member, UUID.randomUUID().toString());
    }

    /**
     * Rotates one refresh token under a pessimistic row lock. Concurrent requests for
     * the same token serialize; only the first can observe it as active.
     */
    @Transactional
    public AuthTokens rotate(String rawRefreshToken) {
        long tokenMemberId = parseRefreshMemberId(rawRefreshToken);
        // Every rotate/logout operation for one member takes this lock first. It closes the
        // R1 logout vs R2 rotation gap where locking only individual token rows is insufficient.
        members.findByIdForUpdate(tokenMemberId)
                .orElseThrow(InvalidRefreshTokenException::new);
        Instant now = clock.instant();
        RefreshToken current = refreshTokens
                .findByTokenHashForUpdate(hash(rawRefreshToken))
                .orElseThrow(InvalidRefreshTokenException::new);
        if (!current.getMember().getId().equals(tokenMemberId)
                || !current.isActiveAt(now)) {
            throw new InvalidRefreshTokenException();
        }

        current.revoke(now);
        String familyId = current.getFamilyId();
        if (familyId == null) {
            familyId = UUID.randomUUID().toString();
            current.assignFamilyId(familyId);
        }
        return issueAndPersist(current.getMember(), familyId);
    }

    /**
     * Logout is idempotent for an already-revoked or no-longer-persisted valid token.
     * A malformed, expired, or wrong-type JWT is still rejected as an invalid request.
     */
    @Transactional
    public void logout(String rawRefreshToken) {
        long tokenMemberId = parseRefreshMemberId(rawRefreshToken);
        members.findByIdForUpdate(tokenMemberId)
                .orElseThrow(InvalidRefreshTokenException::new);
        RefreshToken stored = refreshTokens
                .findByTokenHashForUpdate(hash(rawRefreshToken))
                .orElse(null);
        if (stored == null) return;
        if (!stored.getMember().getId().equals(tokenMemberId)) {
            throw new InvalidRefreshTokenException();
        }
        Instant now = clock.instant();
        if (stored.getFamilyId() == null) {
            // Safe migration path for a token created before family tracking was introduced.
            stored.revoke(now);
            return;
        }
        refreshTokens.revokeActiveFamily(
                stored.getFamilyId(), stored.getMember().getId(), now);
    }

    private AuthTokens issueAndPersist(Member member, String familyId) {
        JwtTokenService.IssuedJwt access = jwtTokens.issueAccessToken(member.getId());
        JwtTokenService.IssuedJwt refresh = jwtTokens.issueRefreshToken(member.getId());
        Instant now = clock.instant();
        refreshTokens.save(new RefreshToken(
                member,
                hash(refresh.value()),
                familyId,
                refresh.expiresAt(),
                now));
        return new AuthTokens(
                member,
                access.value(),
                refresh.value(),
                access.expiresAt(),
                refresh.expiresAt());
    }

    private long parseRefreshMemberId(String rawRefreshToken) {
        try {
            return jwtTokens.parseRefreshMemberId(rawRefreshToken);
        } catch (JwtException | IllegalArgumentException exception) {
            throw new InvalidRefreshTokenException();
        }
    }

    static String hash(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", impossible);
        }
    }

    public record AuthTokens(
            Member member,
            String accessToken,
            String refreshToken,
            Instant accessTokenExpiresAt,
            Instant refreshTokenExpiresAt) {}
}
