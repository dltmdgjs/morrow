package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import com.example.myserver.service.ExerciseRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatFreshHealthContextIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired ExerciseRecordService exercises;
    @Autowired Clock clock;
    @MockitoBean AiChatGenerator generator;

    @Test
    void everyQuestionRebuildsSharedHealthContextAndSeesNewExerciseRecord() throws Exception {
        Member member = members.save(new Member(
                "ai-chat-fresh-context@example.com", "encoded", "최신컨텍스트회원"));
        List<String> capturedContexts = new ArrayList<>();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenAnswer(invocation -> {
            capturedContexts.add(invocation.getArgument(1, String.class));
            return "가짜 답변 " + capturedContexts.size();
        });

        send(member.getId(), "이번 주 운동 몇 번 했어?");
        exercises.create(member.getId(), new ExerciseRecordRequest(
                LocalDate.now(clock), "방금 추가한 운동", 30, 180));
        send(member.getId(), "방금 추가한 것까지 포함하면?");

        assertThat(capturedContexts).hasSize(2);
        assertThat(capturedContexts.get(0))
                .contains("[운동 종류 패턴]", "데이터 없음")
                .doesNotContain("방금 추가한 운동");
        assertThat(capturedContexts.get(1))
                .contains(
                        "[운동 종류 패턴]",
                        "방금 추가한 운동: 1회 / 30분 / 180kcal",
                        "운동: 기록 1일, 1회, 총 30분, 총 소모 180kcal");
    }

    private void send(Long memberId, String message) throws Exception {
        mvc.perform(post("/api/members/{memberId}/chat/messages", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"" + message
                                + "\",\"clientRequestId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated());
    }
}
