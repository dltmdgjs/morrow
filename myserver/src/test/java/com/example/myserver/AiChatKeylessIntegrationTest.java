package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatKeylessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;

    @Test
    void defaultProfileStartsWithoutKeyAndChatReturnsRetryableUnavailableWithSavedUser()
            throws Exception {
        Member member = members.save(new Member(
                "ai-chat-keyless@example.com", "encoded", "키없는채팅회원"));

        mvc.perform(post("/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"이번 주 운동량은 어때?\","
                                + "\"clientRequestId\":\"550e8400-e29b-41d4-a716-446655440010\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.retryable").value(true))
                .andExpect(jsonPath("$.userMessage.id").isNumber())
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.userMessage.content").value("이번 주 운동량은 어때?"))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("FAILED"));
    }
}
