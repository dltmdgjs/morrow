package com.example.myserver;

import com.example.myserver.domain.auth.RefreshToken;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RefreshTokenRepository;
import com.example.myserver.security.JwtTokenService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired PasswordEncoder passwordEncoder;
    @Value("${app.jwt.secret}") String jwtSecret;

    @Test
    void signupLoginRefreshRotationAndLogoutKeepOneHttpContract() throws Exception {
        String email = "http-auth-" + UUID.randomUUID() + "@example.com";
        String password = "password-1234";

        JsonNode signup = response(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email, "password", password, "name", "HTTP 회원"))),
                201);
        assertThat(signup.path("accessToken").asText()).isNotBlank();
        assertThat(signup.path("refreshToken").asText()).isNotBlank();
        assertThat(signup.path("accessTokenExpiresAt").asText()).isNotBlank();
        assertThat(signup.path("refreshTokenExpiresAt").asText()).isNotBlank();
        assertThat(signup.path("member").path("email").asText()).isEqualTo(email);
        assertThat(signup.path("member").path("id").asLong()).isPositive();
        assertThat(passwordEncoder.matches(password,
                members.findByEmail(email).orElseThrow().getPassword())).isTrue();

        JsonNode login = response(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email, "password", password))),
                200);
        String loginRefresh = login.path("refreshToken").asText();

        JsonNode rotated = response(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("refreshToken", loginRefresh))),
                200);
        String rotatedRefresh = rotated.path("refreshToken").asText();
        assertThat(rotatedRefresh).isNotEqualTo(loginRefresh);

        mvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("refreshToken", loginRefresh))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mvc.perform(post("/api/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("refreshToken", rotatedRefresh))))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("refreshToken", rotatedRefresh))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void wrongAndUnknownLoginShareOneGeneric401Message() throws Exception {
        String email = "http-wrong-" + UUID.randomUUID() + "@example.com";
        members.save(new com.example.myserver.domain.member.Member(
                email, passwordEncoder.encode("correct-password"), "회원"));

        for (String candidate : new String[]{email, "missing-" + email}) {
            mvc.perform(post("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of(
                                    "email", candidate, "password", "wrong-password"))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.message")
                            .value("이메일 또는 비밀번호가 올바르지 않습니다."));
        }
    }

    @Test
    void expiredPersistedRefreshTokenAlwaysReturns401AndCannotIssueAnotherSession()
            throws Exception {
        Member member = members.saveAndFlush(new Member(
                "expired-refresh-" + UUID.randomUUID() + "@example.com",
                passwordEncoder.encode("password-1234"),
                "만료 회원"));
        Instant issuedAt = Instant.now()
                .minus(Duration.ofMinutes(2))
                .truncatedTo(ChronoUnit.SECONDS);
        JwtTokenService expiredIssuer = new JwtTokenService(
                jwtSecret,
                Duration.ofMinutes(30),
                Duration.ofSeconds(1),
                Clock.fixed(issuedAt, ZoneOffset.UTC));
        JwtTokenService.IssuedJwt expired = expiredIssuer.issueRefreshToken(member.getId());
        RefreshToken stored = refreshTokens.saveAndFlush(new RefreshToken(
                member,
                sha256(expired.value()),
                UUID.randomUUID().toString(),
                expired.expiresAt(),
                issuedAt));

        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(post("/api/auth/refresh")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(Map.of(
                                    "refreshToken", expired.value()))))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.message")
                            .value("Refresh Token이 유효하지 않습니다."))
                    .andExpect(jsonPath("$.accessToken").doesNotExist())
                    .andExpect(jsonPath("$.refreshToken").doesNotExist());
        }

        assertThat(refreshTokens.findAll()).singleElement().satisfies(token -> {
            assertThat(token.getId()).isEqualTo(stored.getId());
            assertThat(token.getRevokedAt()).isNull();
            assertThat(token.isActiveAt(Instant.now())).isFalse();
        });
    }

    @Test
    void signupRejectsPasswordOverBcryptUtf8ByteLimitWithoutCreatingMember()
            throws Exception {
        String email = "http-long-" + UUID.randomUUID() + "@example.com";
        String over72Bytes = "가".repeat(25);

        mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of(
                                "email", email, "password", over72Bytes, "name", "회원"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message")
                        .value("비밀번호는 UTF-8 기준 72바이트 이하여야 합니다."));
        assertThat(members.findByEmail(email)).isEmpty();
    }

    private JsonNode response(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            int expectedStatus) throws Exception {
        byte[] body = mvc.perform(request)
                .andExpect(status().is(expectedStatus))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
