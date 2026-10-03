package com.example.myserver.service;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.auth.AuthLoginRequest;
import com.example.myserver.dto.auth.AuthSessionResponse;
import com.example.myserver.dto.auth.AuthSignupRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {
    private final MemberService members;
    private final AuthTokenService tokens;

    public AuthService(MemberService members, AuthTokenService tokens) {
        this.members = members;
        this.tokens = tokens;
    }

    /** Signup also issues a session so Android can continue directly to profile setup. */
    @Transactional
    public AuthSessionResponse signup(AuthSignupRequest request) {
        Member member = members.createForAuthentication(
                request.email(), request.password(), request.name());
        return response(tokens.issue(member));
    }

    @Transactional
    public AuthSessionResponse login(AuthLoginRequest request) {
        Member member = members.authenticate(request.email(), request.password());
        return response(tokens.issue(member));
    }

    @Transactional
    public AuthSessionResponse refresh(String rawRefreshToken) {
        return response(tokens.rotate(rawRefreshToken));
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        tokens.logout(rawRefreshToken);
    }

    private AuthSessionResponse response(AuthTokenService.AuthTokens issued) {
        return new AuthSessionResponse(
                issued.accessToken(),
                issued.refreshToken(),
                issued.accessTokenExpiresAt(),
                issued.refreshTokenExpiresAt(),
                members.response(issued.member()));
    }
}
