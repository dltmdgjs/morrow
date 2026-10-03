package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.myserver.exception.AiChatProviderUnavailableException;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatTransactionBoundaryIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired ObjectMapper objectMapper;
    @MockitoBean AiChatGenerator generator;

    @Test
    void providerRunsAfterUserAndHealthContextTransactionsHaveEnded() throws Exception {
        Member member = members.save(new Member(
                "ai-chat-transaction@example.com", "encoded", "트랜잭션회원"));
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return "트랜잭션 밖에서 만든 답변";
        });

        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"트랜잭션 경계 확인\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440011\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void retryProviderAlsoRunsWithoutTransactionOrHeldClaimLock() throws Exception {
        Member member = members.save(new Member(
                "ai-chat-retry-transaction@example.com", "encoded", "재시도트랜잭션회원"));
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenThrow(new AiChatProviderUnavailableException())
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return "재시도도 트랜잭션 밖 답변";
                });

        String failure = mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"재시도 경계\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440012\"}"))
                .andExpect(status().isServiceUnavailable())
                .andReturn().getResponse().getContentAsString();
        long userMessageId = objectMapper.readTree(failure)
                .path("userMessage").path("id").asLong();

        mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry",
                        member.getId(), userMessageId)
                        .with(asMember(member.getId())))
                .andExpect(status().isOk());
    }
}
