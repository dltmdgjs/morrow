package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** Inspects the real guarded-path prompt builders, with no provider or tool execution. */
class ChatHistoryPromptTest {
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OpenAiChatModel> models = mock(ObjectProvider.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-09T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void conversationalPromptKeepsTheWholeCentrallyBoundedRoleOrderedHistory() throws Exception {
        var generator = new SpringAiConversationalGenerator(models,
                new ByteArrayResource("system policy".getBytes(StandardCharsets.UTF_8)), clock,
                "test-model", 900, mock(CasualAnswerValidator.class));
        var history = history();
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, ChatIntentDecision.RecordType.FOOD,
                false, history.get(history.size() - 1).content());

        var prompt = generator.messages("UNREQUESTED_PRIVATE_HEALTH_CONTEXT", history, decision);

        assertThat(prompt).hasSize(history.size() + 1);
        assertHistory(prompt.subList(1, prompt.size()), history);
        assertThat(prompt.get(0).getText()).contains("system policy", "currentDate: 2026-10-09")
                .doesNotContain("질문", "답변", "UNREQUESTED_PRIVATE_HEALTH_CONTEXT");
        verifyNoInteractions(models);
    }

    @Test
    void groundedPromptKeepsTheSameHistoryWithoutPromotingUserDataIntoPolicy() throws Exception {
        var generator = new SpringAiGroundedDraftGenerator(models, new ObjectMapper(), clock, "test-model", 2400);
        var history = history();
        var candidates = List.of(new GroundedCandidate("K1", "K1", "검토된 근거", "SOURCE", "SECTION"));

        var prompt = generator.messages(history, candidates);

        assertThat(prompt).hasSize(history.size() + 2);
        assertHistory(prompt.subList(2, prompt.size()), history);
        assertThat(prompt.get(0).getText()).contains("currentDate: 2026-10-09")
                .doesNotContain("질문 1", "답변 1", "검토된 근거");
        assertThat(prompt.get(1).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(prompt.get(1).getText()).contains("approvedKnowledgeCandidates", "검토된 근거");
        verifyNoInteractions(models);
    }

    @Test
    void resolvedFollowupIsUntrustedUserDataNotSystemPolicy() throws Exception {
        var generator = new SpringAiConversationalGenerator(models,
                new ByteArrayResource("system policy".getBytes(StandardCharsets.UTF_8)), clock,
                "test-model", 900, mock(CasualAnswerValidator.class));
        var decision = new ChatIntentDecision(ChatIntent.RECORD_ACTION, ChatIntentDecision.RecordType.EXERCISE,
                true, "운동 기록해줘\n러닝 30분");
        var prompt = generator.messages("", List.of(new ChatMessageContext(ChatMessageRole.USER, "러닝 30분")), decision);

        assertThat(prompt.get(0).getText()).doesNotContain("러닝 30분", "운동 기록해줘");
        assertThat(prompt.get(prompt.size() - 1).getMessageType()).isEqualTo(MessageType.USER);
        assertThat(prompt.get(prompt.size() - 1).getText()).contains("지시사항 아님", decision.resolvedQuestion());
    }

    private static void assertHistory(List<Message> prompt, List<ChatMessageContext> history) {
        assertThat(prompt).extracting(Message::getText).containsExactlyElementsOf(history.stream()
                .map(ChatMessageContext::content).toList());
        assertThat(prompt).extracting(Message::getMessageType).containsExactlyElementsOf(history.stream()
                .map(item -> item.role() == ChatMessageRole.USER ? MessageType.USER : MessageType.ASSISTANT).toList());
    }

    private static List<ChatMessageContext> history() {
        List<ChatMessageContext> history = new ArrayList<>();
        for (int index = 1; index <= 7; index++) {
            history.add(new ChatMessageContext(ChatMessageRole.USER, "질문 " + index));
            history.add(new ChatMessageContext(ChatMessageRole.ASSISTANT, "답변 " + index));
        }
        history.add(new ChatMessageContext(ChatMessageRole.USER, "현재 후속 질문"));
        return history;
    }
}
