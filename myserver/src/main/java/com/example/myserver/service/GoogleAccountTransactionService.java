package com.example.myserver.service;

import com.example.myserver.domain.auth.MemberSocialIdentity;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.auth.AuthSessionResponse;
import com.example.myserver.exception.GoogleAuthException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.MemberSocialIdentityRepository;
import com.example.myserver.service.GoogleIdentityVerifier.VerifiedGoogleIdentity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/** No Google network calls here. Member, identity and refresh session commit or roll back together. */
@Service
public class GoogleAccountTransactionService {
    private final MemberRepository members;
    private final MemberSocialIdentityRepository identities;
    private final MemberService memberService;
    private final PasswordVerificationService passwords;
    private final AuthTokenService tokens;
    private final SecureRandom random = new SecureRandom();

    public GoogleAccountTransactionService(MemberRepository members, MemberSocialIdentityRepository identities,
            MemberService memberService, PasswordVerificationService passwords, AuthTokenService tokens) {
        this.members = members;
        this.identities = identities;
        this.memberService = memberService;
        this.passwords = passwords;
        this.tokens = tokens;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuthSessionResponse login(VerifiedGoogleIdentity identity, String existingPassword, Runnable stillActive) {
        MemberSocialIdentity linked = identities
                .findByProviderAndProviderSubject(MemberSocialIdentity.GOOGLE, identity.subject()).orElse(null);
        Member member;
        if (linked != null) {
            // Subject wins over mutable Google email/name. Preserve the member id, health history and profile state.
            member = members.findByIdForUpdate(linked.getMember().getId()).orElseThrow(GoogleAuthException::tokenInvalid);
        } else {
            List<Member> matching = members.findByEmailIgnoreCaseForUpdate(identity.email());
            if (matching.size() > 1) {
                // Legacy case-variant accounts cannot be safely disambiguated by a Google email claim.
                throw GoogleAuthException.accountConflict();
            }
            member = matching.isEmpty() ? null : matching.get(0);
            boolean googleOnly = member == null;
            if (googleOnly) {
                byte[] entropy = new byte[32];
                random.nextBytes(entropy);
                try {
                    // Per-member 256-bit, unguessable password, hashed by the existing creation flow.
                    // The temporary plaintext is never retained, returned, or logged.
                    member = memberService.createForAuthentication(identity.email(),
                            Base64.getUrlEncoder().withoutPadding().encodeToString(entropy), identity.name());
                } finally { Arrays.fill(entropy, (byte) 0); }
            } else {
                // An existing provider mapping must never be silently replaced or treated as a wrong password.
                if (identities.findByMemberIdAndProvider(member.getId(), MemberSocialIdentity.GOOGLE).isPresent()) {
                    throw GoogleAuthException.accountConflict();
                }
                if (existingPassword == null) throw GoogleAuthException.linkRequired();
                if (existingPassword.length() > 100
                        || identities.existsByMemberIdAndLocalPasswordAuthDisabledTrue(member.getId())
                        || !passwords.verifyAndUpgrade(member, existingPassword)) {
                    throw GoogleAuthException.linkPasswordInvalid();
                }
            }
            identities.saveAndFlush(new MemberSocialIdentity(member, identity.subject(), googleOnly));
        }
        // Includes expiry checks after any row-lock waits, but before issuing a persistent session.
        stillActive.run();
        AuthTokenService.AuthTokens issued = tokens.issue(member);
        return new AuthSessionResponse(issued.accessToken(), issued.refreshToken(),
                issued.accessTokenExpiresAt(), issued.refreshTokenExpiresAt(), memberService.response(member));
    }
}
