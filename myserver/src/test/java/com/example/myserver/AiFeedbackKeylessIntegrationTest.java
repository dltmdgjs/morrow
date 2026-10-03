package com.example.myserver;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AiFeedbackKeylessIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;

    @Test void applicationStartsWithoutKeyAndOnlyAiEndpointReturnsUnavailable() throws Exception {
        Long memberId = members.create(new MemberRequest(
                "keyless@example.com", "password", "키없는회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();

        mvc.perform(post("/api/members/{memberId}/ai-feedback", memberId)
                        .with(asMember(memberId)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value(
                        "AI 피드백 기능이 비활성화되어 있습니다. OpenAI API Key와 ai 프로필 설정을 확인해주세요."));
    }
}
