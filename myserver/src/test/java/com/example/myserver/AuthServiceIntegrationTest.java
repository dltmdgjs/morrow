package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.auth.AuthLoginRequest;
import com.example.myserver.dto.auth.AuthSignupRequest;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RefreshTokenRepository;
import com.example.myserver.security.JwtTokenService;
import com.example.myserver.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class AuthServiceIntegrationTest {
    @Autowired AuthService auth;
    @Autowired MemberRepository members;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtTokenService jwtTokens;

    @Test
    void signupHashesPasswordAndReturnsImmediatelyUsableSession() {
        var response = auth.signup(new AuthSignupRequest(
                "auth-signup@example.com", "password-1234", "인증회원"));

        Member stored = members.findByEmail("auth-signup@example.com").orElseThrow();
        assertThat(stored.getPassword()).startsWith("$2");
        assertThat(stored.getPassword()).doesNotContain("password-1234");
        assertThat(passwordEncoder.matches("password-1234", stored.getPassword())).isTrue();
        assertThat(response.member().id()).isEqualTo(stored.getId());
        assertThat(jwtTokens.parseAccessMemberId(response.accessToken())).isEqualTo(stored.getId());
        assertThat(response.refreshTokenExpiresAt()).isAfter(response.accessTokenExpiresAt());
        assertThat(refreshTokens.findAll()).singleElement().satisfies(token -> {
            assertThat(token.getTokenHash()).hasSize(64);
            assertThat(token.getTokenHash()).isNotEqualTo(response.refreshToken());
        });
    }

    @Test
    void successfulLegacyLoginMigratesPasswordAndIssuesTokens() {
        Member legacy = members.save(new Member(
                "legacy-login@example.com", "legacy-password", "Legacy"));

        var response = auth.login(new AuthLoginRequest(
                "legacy-login@example.com", "legacy-password"));

        assertThat(response.member().id()).isEqualTo(legacy.getId());
        assertThat(legacy.getPassword()).startsWith("$2");
        assertThat(passwordEncoder.matches("legacy-password", legacy.getPassword())).isTrue();
        assertThat(jwtTokens.parseRefreshMemberId(response.refreshToken())).isEqualTo(legacy.getId());
    }

    @Test
    void wrongCredentialsUseOneGenericUnauthorizedMessage() {
        members.save(new Member(
                "bad-login@example.com", passwordEncoder.encode("correct-password"), "회원"));

        assertThatThrownBy(() -> auth.login(new AuthLoginRequest(
                "bad-login@example.com", "wrong-password")))
                .isInstanceOf(ApiException.class)
                .hasMessage("이메일 또는 비밀번호가 올바르지 않습니다.");
        assertThatThrownBy(() -> auth.login(new AuthLoginRequest(
                "missing-login@example.com", "wrong-password")))
                .isInstanceOf(ApiException.class)
                .hasMessage("이메일 또는 비밀번호가 올바르지 않습니다.");
    }

    @Test
    void refreshRotatesOnceAndLogoutIsIdempotent() {
        var signup = auth.signup(new AuthSignupRequest(
                "rotate@example.com", "password-1234", "회전회원"));

        var rotated = auth.refresh(signup.refreshToken());

        assertThat(rotated.refreshToken()).isNotEqualTo(signup.refreshToken());
        assertThatThrownBy(() -> auth.refresh(signup.refreshToken()))
                .isInstanceOf(ApiException.class)
                .hasMessage("Refresh Token이 유효하지 않습니다.");

        auth.logout(rotated.refreshToken());
        auth.logout(rotated.refreshToken());
        assertThatThrownBy(() -> auth.refresh(rotated.refreshToken()))
                .isInstanceOf(ApiException.class)
                .hasMessage("Refresh Token이 유효하지 않습니다.");
    }
}
