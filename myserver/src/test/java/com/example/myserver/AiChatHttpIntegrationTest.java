package com.example.myserver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.myserver.domain.member.Member;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatHttpIntegrationTest {
    private static final AtomicInteger EMAIL_SEQUENCE = new AtomicInteger();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MemberRepository members;
    @Autowired ChatMessageRepository messages;
    @MockitoBean AiChatGenerator generator;

    @Test
    void historyEntryIsIdempotentAndSuccessfulSendReturnsPersistedPair() throws Exception {
        Member member = member();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn("  최근 기록을 바탕으로 한 답변  ");

        String firstHistory = mvc.perform(get("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        long conversationId = objectMapper.readTree(firstHistory).get("conversationId").asLong();
        mvc.perform(get("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(conversationId))
                .andExpect(jsonPath("$.messages.length()").value(0));

        String sent = mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"이번 주 운동량은 어때?\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440000\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.userMessage.content").value("이번 주 운동량은 어때?"))
                .andExpect(jsonPath("$.userMessage.clientRequestId")
                        .value("550e8400-e29b-41d4-a716-446655440000"))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.userMessage.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.assistantMessage.role").value("ASSISTANT"))
                .andExpect(jsonPath("$.assistantMessage.content").value("최근 기록을 바탕으로 한 답변"))
                .andExpect(jsonPath("$.assistantMessage.createdAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        JsonNode sentJson = objectMapper.readTree(sent);
        LocalDateTime userCreatedAt = LocalDateTime.parse(
                sentJson.get("userMessage").get("createdAt").asText());
        LocalDateTime assistantCreatedAt = LocalDateTime.parse(
                sentJson.get("assistantMessage").get("createdAt").asText());
        assertThat(userCreatedAt).isBeforeOrEqualTo(assistantCreatedAt);

        mvc.perform(get("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(conversationId))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[0].role").value("USER"))
                .andExpect(jsonPath("$.messages[0].content").value("이번 주 운동량은 어때?"))
                .andExpect(jsonPath("$.messages[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$.messages[1].content").value("최근 기록을 바탕으로 한 답변"));

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<com.example.myserver.dto.chat.ChatMessageContext>> historyCaptor =
                org.mockito.ArgumentCaptor.forClass(List.class);
        verify(generator).generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), historyCaptor.capture());
        assertThat(historyCaptor.getValue()).singleElement().satisfies(message -> {
            assertThat(message.role().name()).isEqualTo("USER");
            assertThat(message.content()).isEqualTo("이번 주 운동량은 어때?");
        });
        assertThat(messages.countByConversationId(conversationId)).isEqualTo(2);
    }

    @Test
    void providerFailureReturnsFullPersistedUserAndRetryDoesNotDuplicateIt() throws Exception {
        Member member = member();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenThrow(new AiChatProviderUnavailableException(new RuntimeException("timeout")))
                .thenReturn("재시도 답변");

        String failure = mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"지난주랑 비교하면?\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440001\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.userMessage.id").isNumber())
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.userMessage.content").value("지난주랑 비교하면?"))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("FAILED"))
                .andExpect(jsonPath("$.userMessage.createdAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        JsonNode failedUser = objectMapper.readTree(failure).get("userMessage");
        long userMessageId = failedUser.get("id").asLong();

        String retry = mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry",
                        member.getId(), userMessageId)
                        .with(asMember(member.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(userMessageId))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.assistantMessage.content").value("재시도 답변"))
                .andReturn().getResponse().getContentAsString();
        long assistantId = objectMapper.readTree(retry).get("assistantMessage").get("id").asLong();

        mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry",
                        member.getId(), userMessageId)
                        .with(asMember(member.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(userMessageId))
                .andExpect(jsonPath("$.assistantMessage.id").value(assistantId));

        long conversationId = objectMapper.readTree(mvc.perform(
                        get("/api/members/{memberId}/chat/messages", member.getId())
                                .with(asMember(member.getId())))
                .andReturn().getResponse().getContentAsString()).get("conversationId").asLong();
        assertThat(messages.countByConversationId(conversationId)).isEqualTo(2);
        verify(generator, times(2)).generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());
    }

    @Test
    void validationAndMalformedProviderOutputUse400And502Contracts() throws Exception {
        Member member = member();

        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.message").isNotEmpty());
        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                java.util.Map.of("message", "가".repeat(2_001)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.message").isNotEmpty());
        verifyNoInteractions(generator);

        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn("   ")
                .thenReturn("답".repeat(2_001));
        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"빈 응답 테스트\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440002\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.userMessage.content").value("빈 응답 테스트"));
        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"긴 응답 테스트\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440003\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.userMessage.content").value("긴 응답 테스트"));
    }

    @Test
    void retryCannotReadAnotherMembersUserMessageAndMissingMemberSkipsProvider() throws Exception {
        Member owner = member();
        Member other = member();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenThrow(new AiChatProviderUnavailableException());
        String failure = mvc.perform(post("/api/members/{memberId}/chat/messages", owner.getId())
                        .with(asMember(owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"소유자 질문\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440004\"}"))
                .andReturn().getResponse().getContentAsString();
        long userMessageId = objectMapper.readTree(failure).get("userMessage").get("id").asLong();

        mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry",
                        other.getId(), userMessageId)
                        .with(asMember(other.getId())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("채팅 메시지가 존재하지 않습니다."));
        mvc.perform(post("/api/members/{memberId}/chat/messages", Long.MAX_VALUE)
                        .with(asMember(Long.MAX_VALUE))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"없는 회원 질문\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440005\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("회원이 존재하지 않습니다."));
        verify(generator, times(1)).generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());
    }

    @Test
    void clientRequestIdIsCanonicalIdempotentScopedPerConversationAndContentBound() throws Exception {
        Member firstMember = member();
        Member secondMember = member();
        String requestId = "550e8400-e29b-41d4-a716-446655440099";
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn("첫 회원 답변", "둘째 회원 답변");

        String first = mvc.perform(post("/api/members/{memberId}/chat/messages", firstMember.getId())
                        .with(asMember(firstMember.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"같은 의도\",\"clientRequestId\":\""
                                + requestId.toUpperCase() + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userMessage.clientRequestId").value(requestId))
                .andReturn().getResponse().getContentAsString();
        long userId = objectMapper.readTree(first).path("userMessage").path("id").asLong();
        long assistantId = objectMapper.readTree(first).path("assistantMessage").path("id").asLong();

        mvc.perform(post("/api/members/{memberId}/chat/messages", firstMember.getId())
                        .with(asMember(firstMember.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"같은 의도\",\"clientRequestId\":\""
                                + requestId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(userId))
                .andExpect(jsonPath("$.assistantMessage.id").value(assistantId));
        mvc.perform(post("/api/members/{memberId}/chat/messages", firstMember.getId())
                        .with(asMember(firstMember.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"다른 질문\",\"clientRequestId\":\""
                                + requestId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("같은 clientRequestId에 다른 메시지를 사용할 수 없습니다."));

        mvc.perform(post("/api/members/{memberId}/chat/messages", secondMember.getId())
                        .with(asMember(secondMember.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"다른 회원 질문\",\"clientRequestId\":\""
                                + requestId + "\"}"))
                .andExpect(status().isCreated());
        verify(generator, times(2)).generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());
    }

    @Test
    void missingBlankInvalidAndOversizedClientRequestIdsAreRejectedBeforeProvider() throws Exception {
        Member member = member();
        for (String body : List.of(
                "{\"message\":\"질문\"}",
                "{\"message\":\"질문\",\"clientRequestId\":\"\"}",
                "{\"message\":\"질문\",\"clientRequestId\":\"not-a-uuid\"}",
                "{\"message\":\"질문\",\"clientRequestId\":\""
                        + "a".repeat(200) + "\"}")) {
            mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                            .with(asMember(member.getId()))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.clientRequestId").isNotEmpty());
        }
        verifyNoInteractions(generator);
    }

    private Member member() {
        int sequence = EMAIL_SEQUENCE.incrementAndGet();
        return members.save(new Member(
                "ai-chat-http-" + sequence + "@example.com", "encoded", "채팅회원"));
    }
}
