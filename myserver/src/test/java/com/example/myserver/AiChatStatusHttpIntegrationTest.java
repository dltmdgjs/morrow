package com.example.myserver;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import com.example.myserver.service.AiChatStreamingService;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatStatusHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired Clock clock;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @MockitoBean AiChatGenerator generator;
    @MockitoBean AiChatStreamingService streamingService;

    @Test void freshPendingStatusDoesNotClaimOrWriteAnything() throws Exception {
        Fixture fixture = pending(LocalDateTime.now(clock));
        String token = fixture.user().getProcessingToken();
        LocalDateTime updatedAt = conversations.findById(fixture.conversation().getId())
                .orElseThrow().getUpdatedAt();

        for (int read = 0; read < 2; read++) {
            mvc.perform(get(path(fixture)).with(asMember(fixture.member().getId())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.userMessage.id").value(fixture.user().getId()))
                    .andExpect(jsonPath("$.userMessage.responseStatus").value("PENDING"))
                    .andExpect(jsonPath("$.assistantMessage").isEmpty())
                    .andExpect(jsonPath("$.userMessage.processingToken").doesNotExist());
        }
        ChatMessage stored = messages.findById(fixture.user().getId()).orElseThrow();
        assertThat(stored.getResponseStatus()).isEqualTo(ChatResponseStatus.PENDING);
        assertThat(stored.getProcessingToken()).isEqualTo(token);
        assertThat(messages.countByConversationId(fixture.conversation().getId())).isOne();
        assertThat(conversations.findById(fixture.conversation().getId()).orElseThrow()
                .getUpdatedAt()).isEqualTo(updatedAt);
        verifyNoInteractions(generator, streamingService);
    }

    @Test void expiredLeaseIsProjectedAsFailedWithoutPersistingOrRegenerating() throws Exception {
        Fixture fixture = pending(LocalDateTime.now(clock).minusMinutes(3));
        String token = fixture.user().getProcessingToken();

        mvc.perform(get(path(fixture)).with(asMember(fixture.member().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.responseStatus").value("FAILED"))
                .andExpect(jsonPath("$.assistantMessage").isEmpty());

        ChatMessage stored = messages.findById(fixture.user().getId()).orElseThrow();
        assertThat(stored.getResponseStatus()).isEqualTo(ChatResponseStatus.PENDING);
        assertThat(stored.getProcessingToken()).isEqualTo(token);
        assertThat(messages.countByConversationId(fixture.conversation().getId())).isOne();
        verifyNoInteractions(generator, streamingService);
    }

    @Test void exactOldMessageReturnsItsReplyWithoutLatestPageOrProvider() throws Exception {
        Fixture fixture = pending(LocalDateTime.now(clock).minusMinutes(5));
        fixture.user().complete(fixture.user().getProcessingToken());
        messages.saveAndFlush(fixture.user());
        ChatMessage reply = messages.saveAndFlush(ChatMessage.assistant(fixture.conversation(),
                fixture.user(), "이미 저장된 답변", LocalDateTime.now(clock).minusMinutes(4)));
        for (int index = 0; index < 35; index++) {
            messages.save(ChatMessage.user(fixture.conversation(), "뒤에 저장된 질문 " + index,
                    LocalDateTime.now(clock).minusSeconds(35 - index)));
        }

        mvc.perform(get(path(fixture)).with(asMember(fixture.member().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(fixture.user().getId()))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.assistantMessage.id").value(reply.getId()))
                .andExpect(jsonPath("$.assistantMessage.content").value("이미 저장된 답변"));
        assertThat(messages.countByConversationId(fixture.conversation().getId())).isEqualTo(37);
        verifyNoInteractions(generator, streamingService);
    }

    @Test void statusCannotReadAnotherMemberOrCreateMissingMessages() throws Exception {
        Fixture fixture = pending(LocalDateTime.now(clock));
        Member other = member();
        mvc.perform(get(path(fixture)).with(asMember(other.getId())))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/members/{memberId}/chat/messages/{userId}/status",
                        other.getId(), fixture.user().getId()).with(asMember(other.getId())))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/members/{memberId}/chat/messages/{userId}/status",
                        other.getId(), Long.MAX_VALUE).with(asMember(other.getId())))
                .andExpect(status().isNotFound());
        assertThat(conversations.countByMemberIdAndActiveTrue(other.getId())).isZero();
        assertThat(messages.countByConversationId(fixture.conversation().getId())).isOne();
        verifyNoInteractions(generator, streamingService);
    }

    private Fixture pending(LocalDateTime startedAt) {
        Member member = member();
        ChatConversation conversation = conversations.saveAndFlush(new ChatConversation(member, startedAt));
        ChatMessage user = messages.saveAndFlush(ChatMessage.pendingUser(conversation, "진행 중 질문",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), startedAt));
        return new Fixture(member, conversation, user);
    }

    private Member member() {
        return members.saveAndFlush(new Member("chat-status-" + UUID.randomUUID() + "@example.com",
                "encoded", "상태조회회원"));
    }

    private String path(Fixture fixture) {
        return "/api/members/" + fixture.member().getId() + "/chat/messages/"
                + fixture.user().getId() + "/status";
    }

    private record Fixture(Member member, ChatConversation conversation, ChatMessage user) { }
}
