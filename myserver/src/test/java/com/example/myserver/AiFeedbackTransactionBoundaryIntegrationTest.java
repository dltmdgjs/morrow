package com.example.myserver;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.service.AiFeedbackGenerator;
import com.example.myserver.service.MemberService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiFeedbackTransactionBoundaryIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @MockitoBean AiFeedbackGenerator generator;

    @Test
    void providerIsCalledAfterReadOnlyContextTransactionHasEnded() throws Exception {
        Long memberId = members.create(new MemberRequest(
                "ai-transaction-boundary@example.com",
                "password",
                "트랜잭션회원",
                Gender.OTHER,
                30,
                new BigDecimal("170"),
                new BigDecimal("65"),
                2000,
                ActivityLevel.MODERATE)).id();
        when(generator.generate(anyString())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new AiFeedbackResponse("종합", "체중", "식단", "운동", "데이터 안내");
        });

        mvc.perform(post("/api/members/{memberId}/ai-feedback", memberId)
                        .with(asMember(memberId)))
                .andExpect(status().isOk());
    }
}
