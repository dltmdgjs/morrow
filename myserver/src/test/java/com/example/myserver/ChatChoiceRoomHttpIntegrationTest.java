package com.example.myserver;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.chatguard.ChatAttemptAudit;
import com.example.myserver.service.chatguard.ChatIntent;
import com.example.myserver.service.chatguard.ChatIntentDecision;
import com.example.myserver.service.chatguard.ChatScope;
import com.example.myserver.service.chatguard.SpringAiConversationalGenerator;
import com.example.myserver.service.chatguard.SpringAiGroundedDraftGenerator;
import com.example.myserver.service.chatguard.StructuredScopeClassifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real auth, HTTP, room persistence, scope guard and intent routing; only external AI is mocked. */
@SpringBootTest
@AutoConfigureMockMvc
class ChatChoiceRoomHttpIntegrationTest {
    private static final String MEAL_REQUEST = "오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘.";
    private static final String OFFERED_CHOICES = "지금 바로 고른다면 덮밥류, 샐러드와 단백질, 편의점 도시락을 고려해 보세요.\n"
            + "원하시면 제가 “한식 / 편의점 / 배달” 중 하나로 딱 정해서 3개만 더 골라드릴게요.";
    private static final String KOREAN_MEAL_REPLY = "한식으로 고르면 비빔밥, 생선구이 정식, 두부가 들어간 된장찌개를 고려해 보세요.";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ChatMessageRepository messages;
    @MockitoBean SpringAiConversationalGenerator conversation;
    @MockitoBean SpringAiGroundedDraftGenerator grounded;
    @MockitoBean StructuredScopeClassifier classifier;
    @MockitoBean HealthKnowledgeRetriever knowledge;

    private final List<ProviderAttempt> attempts = new ArrayList<>();

    @BeforeEach
    void deterministicExternalProvider() {
        when(conversation.generate(anyString(), anyList(), anyList(),
                any(ChatIntentDecision.class), any(ChatAttemptAudit.class)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    List<ChatMessageContext> history = invocation.getArgument(1);
                    List<ToolCallback> callbacks = invocation.getArgument(2);
                    attempts.add(new ProviderAttempt(invocation.getArgument(0), List.copyOf(history),
                            callbacks.stream().map(callback -> callback.getToolDefinition().name()).toList(),
                            invocation.getArgument(3)));
                    return history.get(history.size() - 1).content().equals("한식")
                            ? KOREAN_MEAL_REPLY : OFFERED_CHOICES;
                });
        // Ambiguous fragments outside a supported continuation stay blocked deterministically.
        when(classifier.classify(any())).thenReturn(new StructuredScopeClassifier.Classification(
                ChatScope.OUT_OF_SCOPE, 0, true));
    }

    @Test
    void reopeningPersistedRoomRetainsAssistantChoicesAndPersonalMealPurpose() throws Exception {
        Member owner = member();
        long room = create(owner);
        JsonNode initial = send(owner, room, MEAL_REQUEST);
        assertThat(initial.path("assistantMessage").path("content").asText()).isEqualTo(OFFERED_CHOICES);

        // The list and history round trip is the app's leave -> list -> reopen path. It must
        // reconstruct context from persisted rows, not from an in-memory client transcript.
        JsonNode rooms = response(mvc.perform(get(path(owner)).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(rooms.path("rooms").findValues("id")).anyMatch(id -> id.asLong() == room);
        JsonNode reopened = history(owner, room);
        assertThat(reopened.path("conversationId").asLong()).isEqualTo(room);
        assertThat(reopened.path("messages").size()).isEqualTo(2);
        assertThat(reopened.path("messages").get(0).path("id"))
                .isEqualTo(initial.path("userMessage").path("id"));
        assertThat(reopened.path("messages").get(1).path("id"))
                .isEqualTo(initial.path("assistantMessage").path("id"));
        assertThat(reopened.path("messages").get(1).path("content").asText()).isEqualTo(OFFERED_CHOICES);
        assertThat(attempts).hasSize(1);

        JsonNode followup = send(owner, room, "한식");
        assertThat(followup.path("assistantMessage").path("content").asText()).isEqualTo(KOREAN_MEAL_REPLY);
        assertThat(followup.path("userMessage").path("responseStatus").asText()).isEqualTo("SUCCEEDED");
        assertThat(attempts).hasSize(2);
        ProviderAttempt continued = attempts.get(1);
        assertThat(continued.history()).containsExactly(
                new ChatMessageContext(ChatMessageRole.USER, MEAL_REQUEST),
                new ChatMessageContext(ChatMessageRole.ASSISTANT, OFFERED_CHOICES),
                new ChatMessageContext(ChatMessageRole.USER, "한식"));
        assertThat(continued.decision().intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(continued.decision().recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
        assertThat(continued.decision().continuation()).isTrue();
        assertThat(continued.decision().resolvedQuestion()).contains(MEAL_REQUEST, "한식");
        assertThat(continued.decision().requiresKnowledge()).isFalse();
        assertThat(continued.toolNames()).containsExactlyInAnyOrder(
                "getFoodRecords", "getDailyRecord", "getHealthSummary", "searchMealCatalog", "showMealOptions");
        assertThat(continued.healthContext()).contains("[AI Context]", "[사용자 프로필]");
        long userId = followup.path("userMessage").path("id").asLong();
        assertThat(messages.findByReplyToUserMessageId(userId).orElseThrow().getContent())
                .isEqualTo(KOREAN_MEAL_REPLY);
        assertThat(history(owner, room).path("messages").size()).isEqualTo(4);
        verifyNoInteractions(classifier, grounded, knowledge);

        mvc.perform(get(path(owner) + "/" + room + "/messages")).andExpect(status().isUnauthorized());
        Member other = member();
        mvc.perform(get(path(owner) + "/" + room + "/messages").with(asMember(other.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherRoomCannotBorrowOfferedChoicesFromTheMembersMealRoom() throws Exception {
        Member owner = member();
        long mealRoom = create(owner), unrelatedRoom = create(owner);
        send(owner, mealRoom, MEAL_REQUEST);
        history(owner, mealRoom);

        JsonNode isolated = send(owner, unrelatedRoom, "한식");
        assertThat(isolated.path("assistantMessage").path("content").asText())
                .startsWith("저는 건강 기록과 운동·영양");
        assertThat(attempts).hasSize(1);
        verify(classifier).classify(argThat(input -> input.message().equals("한식")
                && input.previousUserScopes().isEmpty()));
        assertThat(history(owner, unrelatedRoom).path("messages").get(0).path("content").asText())
                .isEqualTo("한식");
        assertThat(messages.countByConversationId(mealRoom)).isEqualTo(2);
        assertThat(messages.countByConversationId(unrelatedRoom)).isEqualTo(2);
        verifyNoInteractions(grounded, knowledge);
    }

    @Test
    void explicitNonHealthTopicBreaksAnOlderMealChoiceContinuation() throws Exception {
        Member owner = member();
        long room = create(owner);
        send(owner, room, MEAL_REQUEST);
        JsonNode topicChange = send(owner, room, "유클리드 기하학 알려줘.");
        assertThat(topicChange.path("assistantMessage").path("content").asText())
                .startsWith("저는 건강 기록과 운동·영양");

        JsonNode fragment = send(owner, room, "한식");
        assertThat(fragment.path("assistantMessage").path("content").asText())
                .startsWith("저는 건강 기록과 운동·영양");
        assertThat(attempts).hasSize(1);
        verify(classifier).classify(argThat(input -> input.message().equals("한식")));
        assertThat(messages.countByConversationId(room)).isEqualTo(6);
        verifyNoInteractions(grounded, knowledge);
    }

    private Member member() {
        return members.save(new Member("choice-room-" + UUID.randomUUID() + "@example.invalid",
                "encoded", "메뉴 대화 검증 회원"));
    }

    private String path(Member member) {
        return "/api/members/" + member.getId() + "/chat/rooms";
    }

    private long create(Member owner) throws Exception {
        return response(mvc.perform(post(path(owner)).with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }

    private JsonNode send(Member owner, long room, String text) throws Exception {
        return response(mvc.perform(post(path(owner) + "/" + room + "/messages").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                        "message", text, "clientRequestId", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode history(Member owner, long room) throws Exception {
        return response(mvc.perform(get(path(owner) + "/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode response(String body) throws Exception {
        return json.readTree(body);
    }

    private record ProviderAttempt(String healthContext, List<ChatMessageContext> history,
            List<String> toolNames, ChatIntentDecision decision) {}
}
