package com.example.myserver.domain.auth;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(
        name = "refresh_tokens",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_refresh_token_hash",
                columnNames = "token_hash"),
        indexes = {
                @Index(
                        name = "idx_refresh_token_member_state",
                        columnList = "member_id,revoked_at,expires_at"),
                @Index(
                        name = "idx_refresh_token_member_family_state",
                        columnList = "member_id,family_id,revoked_at")
        })
public class RefreshToken {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false, updatable = false)
    private Member member;

    /** SHA-256 hex digest of the raw token. The raw refresh token is never persisted. */
    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    /** Links every rotated descendant so logout can revoke the whole session atomically. */
    @Column(name = "family_id", length = 36)
    private String familyId;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected RefreshToken() {}

    public RefreshToken(
            Member member,
            String tokenHash,
            String familyId,
            Instant expiresAt,
            Instant createdAt) {
        this.member = Objects.requireNonNull(member, "회원이 필요합니다.");
        if (tokenHash == null || tokenHash.length() != 64) {
            throw new IllegalArgumentException("Refresh Token hash가 올바르지 않습니다.");
        }
        this.tokenHash = tokenHash;
        if (familyId == null || familyId.isBlank() || familyId.length() > 36) {
            throw new IllegalArgumentException("Refresh Token family ID가 올바르지 않습니다.");
        }
        this.familyId = familyId;
        this.expiresAt = Objects.requireNonNull(expiresAt, "만료 시간이 필요합니다.");
        this.createdAt = Objects.requireNonNull(createdAt, "생성 시간이 필요합니다.");
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("Refresh Token 만료 시간은 생성 시간보다 늦어야 합니다.");
        }
    }

    public boolean isActiveAt(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public void revoke(Instant now) {
        if (revokedAt == null) {
            revokedAt = Objects.requireNonNull(now, "폐기 시간이 필요합니다.");
        }
    }

    /** Assigns a family only when migrating a token issued before family tracking existed. */
    public void assignFamilyId(String familyId) {
        if (this.familyId != null) return;
        if (familyId == null || familyId.isBlank() || familyId.length() > 36) {
            throw new IllegalArgumentException("Refresh Token family ID가 올바르지 않습니다.");
        }
        this.familyId = familyId;
    }

    public Long getId() { return id; }
    public Member getMember() { return member; }
    public String getTokenHash() { return tokenHash; }
    public String getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
    public Instant getCreatedAt() { return createdAt; }
}
