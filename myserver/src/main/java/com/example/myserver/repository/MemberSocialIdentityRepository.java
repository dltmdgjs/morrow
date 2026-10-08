package com.example.myserver.repository;

import com.example.myserver.domain.auth.MemberSocialIdentity;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface MemberSocialIdentityRepository extends JpaRepository<MemberSocialIdentity, Long> {
    Optional<MemberSocialIdentity> findByProviderAndProviderSubject(String provider, String providerSubject);
    Optional<MemberSocialIdentity> findByMemberIdAndProvider(Long memberId, String provider);
    boolean existsByMemberIdAndLocalPasswordAuthDisabledTrue(Long memberId);
}
