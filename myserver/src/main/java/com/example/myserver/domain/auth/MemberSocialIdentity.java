package com.example.myserver.domain.auth;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;

@Entity
@Table(name = "member_social_identities", uniqueConstraints = {
        @UniqueConstraint(name = "uk_social_provider_subject", columnNames = {"provider", "provider_subject"}),
        @UniqueConstraint(name = "uk_social_member_provider", columnNames = {"member_id", "provider"})
})
public class MemberSocialIdentity {
    public static final String GOOGLE = "GOOGLE";
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Column(nullable = false, length = 20) private String provider;
    @Column(name = "provider_subject", nullable = false, length = 255) private String providerSubject;
    // Disables local password authentication for newly-created Google-only members without changing members.
    @Column(name = "local_password_auth_disabled", nullable = false) private boolean localPasswordAuthDisabled;

    protected MemberSocialIdentity() {}
    public MemberSocialIdentity(Member member, String subject, boolean localPasswordAuthDisabled) {
        this.member = member;
        this.provider = GOOGLE;
        this.providerSubject = subject;
        this.localPasswordAuthDisabled = localPasswordAuthDisabled;
    }
    public Long getId() { return id; }
    public Member getMember() { return member; }
    public String getProviderSubject() { return providerSubject; }
    public boolean isLocalPasswordAuthDisabled() { return localPasswordAuthDisabled; }
}
