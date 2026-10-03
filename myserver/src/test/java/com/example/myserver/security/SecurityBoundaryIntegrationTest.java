package com.example.myserver.security;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatStreamingGenerator;
import com.example.myserver.service.AiChatGenerator;
import com.example.myserver.service.AiFeedbackGenerator;
import com.example.myserver.service.AiHealthDataToolService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.Base64;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SecurityBoundaryIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JwtTokenService tokenService;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired EntityManagerFactory entityManagerFactory;
    @MockitoBean AiChatGenerator chatGenerator;
    @MockitoBean AiChatStreamingGenerator chatStreamingGenerator;
    @MockitoBean AiFeedbackGenerator feedbackGenerator;
    @MockitoBean AiHealthDataToolService healthDataTools;

    @Test
    void protectedRequestWithoutBearerTokenReturnsGenericJson401() throws Exception {
        mvc.perform(get("/api/members/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value(SecurityErrorWriter.UNAUTHORIZED_MESSAGE));
    }

    @Test
    void unauthenticatedAiEntryPointsStopBeforeQueriesPersistenceProvidersOrTools()
            throws Exception {
        long conversationsBefore = conversations.count();
        long messagesBefore = messages.count();
        Statistics statistics = entityManagerFactory
                .unwrap(SessionFactory.class)
                .getStatistics();
        boolean statisticsPreviouslyEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();

        try {
            var requests = List.of(
                    post("/api/members/1/ai-feedback"),
                    post("/api/members/1/chat/messages")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"message":"인증 없는 일반 채팅",
                                     "clientRequestId":"750e8400-e29b-41d4-a716-446655440000"}
                                    """),
                    post("/api/members/1/chat/messages/stream")
                            .accept(MediaType.TEXT_EVENT_STREAM)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"message":"인증 없는 스트리밍 채팅",
                                     "clientRequestId":"850e8400-e29b-41d4-a716-446655440000"}
                                    """));

            for (var request : requests) {
                mvc.perform(request)
                        .andExpect(status().isUnauthorized())
                        .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                        .andExpect(jsonPath("$.status").value(401))
                        .andExpect(jsonPath("$.message")
                                .value(SecurityErrorWriter.UNAUTHORIZED_MESSAGE));
            }

            assertThat(statistics.getPrepareStatementCount()).isZero();
            verifyNoInteractions(
                    feedbackGenerator,
                    chatGenerator,
                    chatStreamingGenerator,
                    healthDataTools);
        } finally {
            statistics.setStatisticsEnabled(statisticsPreviouslyEnabled);
        }

        assertThat(conversations.count()).isEqualTo(conversationsBefore);
        assertThat(messages.count()).isEqualTo(messagesBefore);
    }

    @Test
    void refreshTokenCannotAuthenticateAProtectedRequest() throws Exception {
        Member member = member("refresh-as-bearer");
        String refreshToken = tokenService.issueRefreshToken(member.getId()).value();

        mvc.perform(get("/api/members/{id}", member.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(refreshToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value(SecurityErrorWriter.UNAUTHORIZED_MESSAGE));
    }

    @Test
    void malformedTamperedAndExpiredAccessTokensReturnTheSameGeneric401() throws Exception {
        Member member = member("invalid-access");
        String valid = tokenService.issueAccessToken(member.getId()).value();
        String[] parts = valid.split("\\.");
        char first = parts[2].charAt(0);
        parts[2] = (first == 'A' ? 'B' : 'A') + parts[2].substring(1);
        String tampered = String.join(".", parts);

        String testSecret = Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes());
        JwtTokenService expiredIssuer = new JwtTokenService(
                testSecret, Duration.ofSeconds(1), Duration.ofDays(1),
                Clock.fixed(Instant.now().minusSeconds(120), ZoneOffset.UTC));
        String expired = expiredIssuer.issueAccessToken(member.getId()).value();

        for (String invalid : List.of("not-a-jwt", tampered, expired)) {
            mvc.perform(get("/api/members/{id}", member.getId())
                            .header(HttpHeaders.AUTHORIZATION, bearer(invalid)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401))
                    .andExpect(jsonPath("$.message")
                            .value(SecurityErrorWriter.UNAUTHORIZED_MESSAGE));
        }
    }

    @Test
    void accessTokenForDeletedOrUnknownMemberReturns401() throws Exception {
        String accessToken = tokenService.issueAccessToken(Long.MAX_VALUE).value();

        mvc.perform(get("/api/members/{id}", Long.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.message").value(SecurityErrorWriter.UNAUTHORIZED_MESSAGE));
    }

    @Test
    void matchingAccessTokenCanReachItsOwnMemberResource() throws Exception {
        Member member = member("self");
        String accessToken = tokenService.issueAccessToken(member.getId()).value();

        mvc.perform(get("/api/members/{id}", member.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(member.getId()));
    }

    @Test
    void memberPathMismatchStopsBeforeChatInsertOrAiProviderCall() throws Exception {
        Member authenticated = member("authenticated");
        Member requested = member("requested");
        String accessToken = tokenService.issueAccessToken(authenticated.getId()).value();
        long conversationsBefore = conversations.count();
        long messagesBefore = messages.count();

        mvc.perform(post("/api/members/{memberId}/chat/messages", requested.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"다른 회원의 기록을 알려줘",
                                 "clientRequestId":"550e8400-e29b-41d4-a716-446655440000"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value(SecurityErrorWriter.FORBIDDEN_MESSAGE));

        assertThat(conversations.count()).isEqualTo(conversationsBefore);
        assertThat(messages.count()).isEqualTo(messagesBefore);
        verifyNoInteractions(chatGenerator, healthDataTools);
    }

    @Test
    void streamingMemberPathMismatchStopsBeforeEmitterInsertOrAiProviderCall()
            throws Exception {
        Member authenticated = member("stream-authenticated");
        Member requested = member("stream-requested");
        String accessToken = tokenService.issueAccessToken(authenticated.getId()).value();
        long conversationsBefore = conversations.count();
        long messagesBefore = messages.count();

        mvc.perform(post("/api/members/{memberId}/chat/messages/stream", requested.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken))
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"다른 회원의 기록을 스트리밍해줘",
                                 "clientRequestId":"650e8400-e29b-41d4-a716-446655440000"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value(SecurityErrorWriter.FORBIDDEN_MESSAGE));

        assertThat(conversations.count()).isEqualTo(conversationsBefore);
        assertThat(messages.count()).isEqualTo(messagesBefore);
        verifyNoInteractions(chatStreamingGenerator, healthDataTools);
    }

    @Test
    void commonOwnershipGuardCoversProfileRecordAndHealthSummaryRoutes() throws Exception {
        Member authenticated = member("guard-authenticated");
        Member requested = member("guard-requested");
        String accessToken = tokenService.issueAccessToken(authenticated.getId()).value();
        List<String> getPaths = List.of(
                "/api/members/" + requested.getId(),
                "/api/members/" + requested.getId() + "/daily-records",
                "/api/members/" + requested.getId() + "/weights",
                "/api/members/" + requested.getId() + "/foods",
                "/api/members/" + requested.getId() + "/exercises",
                "/api/members/" + requested.getId() + "/health-summary");

        for (String path : getPaths) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, bearer(accessToken)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403));
        }
        mvc.perform(patch("/api/members/{memberId}/profile", requested.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(accessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void onlyExactAuthAndLegacySignupPostsArePublic() throws Exception {
        for (String publicAuthPath : List.of(
                "/api/auth/signup",
                "/api/auth/login",
                "/api/auth/refresh",
                "/api/auth/logout")) {
            mvc.perform(post(publicAuthPath)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest());
        }

        mvc.perform(post("/api/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/members/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));

        mvc.perform(post("/api/members/")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    private Member member(String label) {
        String email = label + "-" + UUID.randomUUID() + "@example.com";
        return members.saveAndFlush(new Member(email, "test-password-hash", label));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }
}
