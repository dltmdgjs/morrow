package com.example.myserver;

import com.example.myserver.domain.auth.MemberSocialIdentity;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.auth.AuthGoogleRequest;
import com.example.myserver.exception.GoogleAuthException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.MemberSocialIdentityRepository;
import com.example.myserver.repository.RefreshTokenRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.security.JwtTokenService;
import com.example.myserver.service.AuthTokenService;
import com.example.myserver.service.GoogleAuthService;
import com.example.myserver.service.GoogleIdentityVerifier;
import com.example.myserver.service.GoogleIdentityVerifier.VerifiedGoogleIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Explicit ephemeral H2 database and mock Google identity verifier. Never uses real Google or production DB. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:google-auth-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.google-auth.enabled=true"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GoogleAuthHttpIntegrationTest {
    private static final String GOOGLE_TOKEN = "mock-google-id-token-never-sent-to-google";
    private static final String PASSWORD = "existing-password-123";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired MemberSocialIdentityRepository identities;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired WeightRecordRepository weights;
    @Autowired PasswordEncoder encoder;
    @Autowired JwtTokenService jwt;
    @Autowired GoogleAuthService google;
    @MockitoBean GoogleIdentityVerifier verifier;
    @MockitoSpyBean AuthTokenService tokens;

    @Test
    void publicChallengeReturnsNonceAndIsoExpiryWithoutAnExistingSession() throws Exception {
        JsonNode challenge = challenge();
        assertThat(challenge.path("challengeId").asText()).hasSize(43);
        assertThat(challenge.path("nonce").asText()).hasSize(43);
        assertThat(Instant.parse(challenge.path("expiresAt").asText()))
                .isAfter(Instant.now()).isBefore(Instant.now().plusSeconds(301));
        assertThat(challenge.has("accessToken")).isFalse();
        assertThat(challenge.has("refreshToken")).isFalse();
    }

    @Test
    void googlePublicPostsIgnoreAStaleMorrowBearerJustLikePasswordLogin() throws Exception {
        for (String stale : new String[]{"Bearer synthetic-invalid-old-session", "Bearer "}) {
            JsonNode challenge = json.readTree(mvc.perform(post("/api/auth/google/challenge")
                    .header("Authorization", stale)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsByteArray());
            mockVerified(challenge, identity());
            JsonNode session = json.readTree(mvc.perform(post("/api/auth/google")
                    .header("Authorization", stale).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(new AuthGoogleRequest(
                            challenge.path("challengeId").asText(), GOOGLE_TOKEN, null))))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(session.path("member").path("id").asLong()).isPositive();
        }
    }

    @Test
    void publicGooglePolicyDoesNotPermitOtherHttpMethodsOrProtectedRecordReads() throws Exception {
        for (String path : new String[]{"/api/auth/google", "/api/auth/google/challenge",
                "/api/members/1/daily-records?date=2026-10-08"}) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void newGoogleMemberReceivesExistingSessionAndNeedsInitialProfileSetup() throws Exception {
        JsonNode challenge = challenge();
        VerifiedGoogleIdentity identity = identity();
        mockVerified(challenge, identity);

        JsonNode session = googleLogin(challenge, GOOGLE_TOKEN, null, 200);
        long memberId = session.path("member").path("id").asLong();
        Member member = members.findById(memberId).orElseThrow();
        assertThat(member.isProfileCompleted()).isFalse();
        assertThat(session.path("member").path("profileCompleted").asBoolean()).isFalse();
        assertThat(session.path("member").path("gender").isNull()).isTrue();
        assertThat(session.path("member").path("password").isMissingNode()).isTrue();
        assertThat(session.path("accessToken").asText()).isNotBlank();
        assertThat(jwt.parseAccessMemberId(session.path("accessToken").asText())).isEqualTo(memberId);
        assertThat(jwt.parseRefreshMemberId(session.path("refreshToken").asText())).isEqualTo(memberId);
        assertThat(Instant.parse(session.path("refreshTokenExpiresAt").asText()))
                .isAfter(Instant.parse(session.path("accessTokenExpiresAt").asText()));
        assertThat(member.getPassword()).startsWith("$2");
        assertThat(identities.findByProviderAndProviderSubject(MemberSocialIdentity.GOOGLE, identity.subject()))
                .get().satisfies(link -> {
                    assertThat(link.getMember().getId()).isEqualTo(memberId);
                    assertThat(link.isLocalPasswordAuthDisabled()).isTrue();
                });
        googleLogin(challenge, GOOGLE_TOKEN, null, 401);
    }

    @Test
    void differentNewGoogleMembersNeverShareTheSamePlaceholderPasswordHash() throws Exception {
        String[] hashes = new String[2];
        for (int index = 0; index < 2; index++) {
            JsonNode challenge = challenge();
            mockVerified(challenge, identity());
            JsonNode session = googleLogin(challenge, GOOGLE_TOKEN, null, 200);
            hashes[index] = members.findById(session.path("member").path("id").asLong()).orElseThrow().getPassword();
        }
        assertThat(hashes[0]).startsWith("$2").isNotEqualTo(hashes[1]);
    }

    @Test
    void googleSessionUsesExistingProtectedEndpointsRefreshRotationAndLogoutContract() throws Exception {
        JsonNode challenge = challenge();
        mockVerified(challenge, identity());
        JsonNode session = googleLogin(challenge, GOOGLE_TOKEN, null, 200);
        long memberId = session.path("member").path("id").asLong();
        String originalRefresh = session.path("refreshToken").asText();

        mvc.perform(get("/api/members/{memberId}/daily-records", memberId)
                .header("Authorization", "Bearer " + session.path("accessToken").asText())
                .queryParam("date", LocalDate.now().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nutritionSummary.totalCalories").value(0))
                .andExpect(jsonPath("$.foods").isEmpty())
                .andExpect(jsonPath("$.exercises").isEmpty());
        JsonNode rotated = json.readTree(mvc.perform(post("/api/auth/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("refreshToken", originalRefresh))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        String rotatedRefresh = rotated.path("refreshToken").asText();
        assertThat(rotatedRefresh).isNotEqualTo(originalRefresh);
        assertThat(rotated.path("member").path("id").asLong()).isEqualTo(memberId);
        assertThat(jwt.parseAccessMemberId(rotated.path("accessToken").asText())).isEqualTo(memberId);
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("refreshToken", originalRefresh))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("refreshToken", rotatedRefresh))))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/refresh").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("refreshToken", rotatedRefresh))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void googleOnlyMemberCannotUseLocalPasswordAuthenticationEvenIfItsStoredHashIsLaterChanged() throws Exception {
        JsonNode challenge = challenge();
        mockVerified(challenge, identity());
        JsonNode session = googleLogin(challenge, GOOGLE_TOKEN, null, 200);
        Member member = members.findById(session.path("member").path("id").asLong()).orElseThrow();
        member.changePasswordHash(encoder.encode(PASSWORD));
        members.saveAndFlush(member);

        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", member.getEmail(), "password", PASSWORD))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void existingEmailDoesNotAutomaticallyLinkAndCorrectPasswordPreservesMemberAndHealthRecords() throws Exception {
        VerifiedGoogleIdentity identity = identity();
        Member old = members.saveAndFlush(new Member(identity.email().toUpperCase(java.util.Locale.ROOT),
                encoder.encode(PASSWORD), "기존 이름", Gender.MALE, 30, new BigDecimal("175"),
                new BigDecimal("70"), 2000, ActivityLevel.MODERATE));
        WeightRecord weight = weights.saveAndFlush(new WeightRecord(old, LocalDate.now(), new BigDecimal("74")));
        long sessionsBefore = refreshTokens.count();
        JsonNode challenge = challenge();
        mockVerified(challenge, identity);

        JsonNode required = googleLogin(challenge, GOOGLE_TOKEN, null, 409);
        assertError(required, "GOOGLE_ACCOUNT_LINK_REQUIRED", 409);
        assertThat(identities.findByProviderAndProviderSubject(MemberSocialIdentity.GOOGLE, identity.subject())).isEmpty();
        assertThat(refreshTokens.count()).isEqualTo(sessionsBefore);

        JsonNode incorrect = googleLogin(challenge, GOOGLE_TOKEN, "wrong-password", 422);
        assertError(incorrect, "GOOGLE_LINK_PASSWORD_INVALID", 422);
        assertThat(identities.findByProviderAndProviderSubject(MemberSocialIdentity.GOOGLE, identity.subject())).isEmpty();

        JsonNode linked = googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 200);
        assertThat(linked.path("member").path("id").asLong()).isEqualTo(old.getId());
        assertThat(linked.path("member").path("name").asText()).isEqualTo("기존 이름");
        assertThat(linked.path("member").path("profileCompleted").asBoolean()).isTrue();
        assertThat(weights.findById(weight.getId())).isPresent();
        assertThat(identities.findByMemberIdAndProvider(old.getId(), MemberSocialIdentity.GOOGLE))
                .get().satisfies(link -> assertThat(link.isLocalPasswordAuthDisabled()).isFalse());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("email", old.getEmail(), "password", PASSWORD))))
                .andExpect(status().isOk());
    }

    @Test
    void stableGoogleSubjectPreservesMemberWhenGoogleEmailAndNameChange() throws Exception {
        VerifiedGoogleIdentity first = identity();
        JsonNode initialChallenge = challenge();
        mockVerified(initialChallenge, first);
        JsonNode initialSession = googleLogin(initialChallenge, GOOGLE_TOKEN, null, 200);
        long memberId = initialSession.path("member").path("id").asLong();

        JsonNode nextChallenge = challenge();
        mockVerified(nextChallenge, new VerifiedGoogleIdentity(first.subject(),
                "changed-" + UUID.randomUUID() + "@example.com", "변경된 Google 이름"));
        JsonNode nextSession = googleLogin(nextChallenge, GOOGLE_TOKEN, null, 200);
        assertThat(nextSession.path("member").path("id").asLong()).isEqualTo(memberId);
        assertThat(nextSession.path("member").path("email").asText()).isEqualTo(first.email());
        assertThat(nextSession.path("member").path("name").asText()).isEqualTo(first.name());
    }

    @Test
    void anotherGoogleSubjectCannotReplaceAnExistingMemberGoogleMapping() throws Exception {
        VerifiedGoogleIdentity first = identity();
        Member member = members.saveAndFlush(new Member(first.email(), encoder.encode(PASSWORD), "기존회원"));
        identities.saveAndFlush(new MemberSocialIdentity(member, first.subject(), false));
        long sessionsBefore = refreshTokens.count();
        JsonNode challenge = challenge();
        VerifiedGoogleIdentity second = new VerifiedGoogleIdentity("other-" + UUID.randomUUID(), first.email(), "다른 계정");
        mockVerified(challenge, second);

        assertError(googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 409), "GOOGLE_ACCOUNT_CONFLICT", 409);
        assertThat(identities.findByMemberIdAndProvider(member.getId(), MemberSocialIdentity.GOOGLE))
                .get().satisfies(link -> assertThat(link.getProviderSubject()).isEqualTo(first.subject()));
        assertThat(identities.findByProviderAndProviderSubject(MemberSocialIdentity.GOOGLE, second.subject())).isEmpty();
        assertThat(refreshTokens.count()).isEqualTo(sessionsBefore);
    }

    @Test
    void fifthInvalidPasswordConsumesChallengeWithoutPersistingIdentityOrSession() throws Exception {
        VerifiedGoogleIdentity identity = identity();
        Member member = members.saveAndFlush(new Member(identity.email(), encoder.encode(PASSWORD), "회원"));
        JsonNode challenge = challenge();
        mockVerified(challenge, identity);
        for (int attempt = 0; attempt < 5; attempt++) {
            assertError(googleLogin(challenge, GOOGLE_TOKEN, "wrong-password", 422), "GOOGLE_LINK_PASSWORD_INVALID", 422);
        }
        assertError(googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 401), "GOOGLE_CHALLENGE_INVALID", 401);
        assertThat(identities.findByMemberIdAndProvider(member.getId(), MemberSocialIdentity.GOOGLE)).isEmpty();
    }

    @Test
    void invalidGoogleTokenConsumesChallengeAndErrorsNeverExposeCredentials() throws Exception {
        JsonNode challenge = challenge();
        when(verifier.verify(eq(GOOGLE_TOKEN), eq(challenge.path("nonce").asText())))
                .thenThrow(GoogleAuthException.tokenInvalid());

        assertError(googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 401), "GOOGLE_TOKEN_INVALID", 401);
        assertError(googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 401), "GOOGLE_CHALLENGE_INVALID", 401);
    }

    @Test
    void linkRetryCannotSwapTheAlreadyVerifiedGoogleToken() throws Exception {
        VerifiedGoogleIdentity identity = identity();
        members.saveAndFlush(new Member(identity.email(), encoder.encode(PASSWORD), "회원"));
        JsonNode challenge = challenge();
        mockVerified(challenge, identity);
        googleLogin(challenge, GOOGLE_TOKEN, null, 409);

        assertError(googleLogin(challenge, GOOGLE_TOKEN + "-swapped", PASSWORD, 401), "GOOGLE_CHALLENGE_INVALID", 401);
        assertError(googleLogin(challenge, GOOGLE_TOKEN, PASSWORD, 401), "GOOGLE_CHALLENGE_INVALID", 401);
    }

    @Test
    void failureAfterSessionIssuanceRollsBackMemberIdentityAndRefreshTokenThenAllowsSameChallengeRetry() throws Exception {
        VerifiedGoogleIdentity identity = identity();
        JsonNode challenge = challenge();
        mockVerified(challenge, identity);
        long membersBefore = members.count();
        long identitiesBefore = identities.count();
        long sessionsBefore = refreshTokens.count();
        doAnswer(invocation -> {
            invocation.callRealMethod();
            throw new IllegalStateException("isolated rollback fixture");
        }).doCallRealMethod().when(tokens).issue(any(Member.class));

        AuthGoogleRequest request = new AuthGoogleRequest(challenge.path("challengeId").asText(), GOOGLE_TOKEN, null);
        assertThatThrownBy(() -> google.login(request)).isInstanceOf(IllegalStateException.class);
        assertThat(members.count()).isEqualTo(membersBefore);
        assertThat(identities.count()).isEqualTo(identitiesBefore);
        assertThat(refreshTokens.count()).isEqualTo(sessionsBefore);
        assertThat(members.findByEmail(identity.email())).isEmpty();

        JsonNode retry = googleLogin(challenge, GOOGLE_TOKEN, null, 200);
        assertThat(retry.path("member").path("id").asLong()).isPositive();
    }

    private JsonNode challenge() throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/google/challenge"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    private void mockVerified(JsonNode challenge, VerifiedGoogleIdentity identity) {
        when(verifier.verify(eq(GOOGLE_TOKEN), eq(challenge.path("nonce").asText())))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    return identity;
                });
    }
    private JsonNode googleLogin(JsonNode challenge, String token, String password, int expectedStatus) throws Exception {
        byte[] body = mvc.perform(post("/api/auth/google").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new AuthGoogleRequest(challenge.path("challengeId").asText(), token, password))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body);
    }
    private void assertError(JsonNode body, String code, int status) {
        assertThat(body.path("status").asInt()).isEqualTo(status);
        assertThat(body.path("code").asText()).isEqualTo(code);
        assertThat(body.path("message").asText()).isNotBlank();
        assertThat(body.path("errors").isObject()).isTrue();
        assertThat(body.path("timestamp").asText()).isNotBlank();
        assertThat(body.toString()).doesNotContain(GOOGLE_TOKEN, PASSWORD, "existingPassword", "idToken");
        assertThat(body.has("accessToken")).isFalse();
        assertThat(body.has("refreshToken")).isFalse();
    }
    private VerifiedGoogleIdentity identity() {
        String id = UUID.randomUUID().toString();
        return new VerifiedGoogleIdentity("subject-" + id, "google-" + id + "@example.com", "Google 회원");
    }
}
