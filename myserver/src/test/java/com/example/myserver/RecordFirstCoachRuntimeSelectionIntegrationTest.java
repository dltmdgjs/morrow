package com.example.myserver;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.knowledge.KnowledgeEmbeddingClient;
import com.example.myserver.knowledge.KnowledgeVectorSearch;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import com.example.myserver.service.AiChatStreamingGenerator;
import com.example.myserver.service.AiChatToolCallbackFactory;
import com.example.myserver.service.chatguard.AiChatPreflight;
import com.example.myserver.service.chatguard.AiCoachGuardedGenerator;
import com.example.myserver.service.chatguard.ChatAttemptAudit;
import com.example.myserver.service.chatguard.ChatIntent;
import com.example.myserver.service.chatguard.ChatIntentDecision;
import com.example.myserver.service.chatguard.RecordFirstCoachGenerator;
import com.example.myserver.service.chatguard.SpringAiConversationalGenerator;
import com.example.myserver.service.chatguard.StructuredScopeClassifier;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** The former knowledge profile must still select record-first coaching without a vector DB.
 * All records below belong to an isolated H2 fixture; model transport is never called. */
@SpringBootTest
@ActiveProfiles("knowledge")
class RecordFirstCoachRuntimeSelectionIntegrationTest {
    @Autowired ApplicationContext application;
    @Autowired Environment environment;
    @Autowired AiChatGenerator generator;
    @Autowired AiChatStreamingGenerator streaming;
    @Autowired AiChatPreflight preflight;
    @Autowired AiChatToolCallbackFactory tools;
    @Autowired MemberRepository members;
    @MockitoBean SpringAiConversationalGenerator conversation;
    @MockitoBean HealthKnowledgeRetriever knowledge;
    @MockitoBean StructuredScopeClassifier classifier;

    @Test
    void legacyKnowledgeProfileDoesNotRegisterArchivedGeneratorOrVectorInfrastructure() {
        assertThat(generator).isInstanceOf(RecordFirstCoachGenerator.class).isSameAs(streaming).isSameAs(preflight);
        assertThat(application.getBeansOfType(AiCoachGuardedGenerator.class)).isEmpty();
        assertThat(application.getBeansOfType(KnowledgeVectorSearch.class)).isEmpty();
        assertThat(application.getBeansOfType(KnowledgeEmbeddingClient.class)).isEmpty();
        assertThat(application.containsBean("knowledgeDataSource")).isFalse();
        assertThat(environment.getProperty("app.knowledge.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("app.knowledge.archive.enabled", Boolean.class)).isFalse();
        assertThat(tools.create(17L)).extracting(tool -> tool.getToolDefinition().name())
                .containsExactly("getWeightHistory", "getFoodRecords", "getExerciseRecords", "getDailyRecord", "getHealthSummary")
                .doesNotContain("searchHealthKnowledge");
        verifyNoInteractions(knowledge, conversation, classifier);
    }

    @Test
    void officialQuestionsAndComparisonsNeverSelectKnowledgeOrAnUnrequestedWorkoutPlan() {
        var official = preflight.prepare(history("성인 근력운동의 공식 권장량을 알려줘."));
        assertThat(official.chat().intent()).isEqualTo(ChatIntent.GENERAL_HEALTH_CHAT);
        assertThat(official.chat().requiresKnowledge()).isFalse();
        assertThat(official.intent().shouldSearch()).isFalse();
        assertThat(official.offersWorkoutPlan()).isFalse();

        var comparison = preflight.prepare(history("내 이번 주 운동 기록을 공식 기준과 비교해줘."));
        assertThat(comparison.chat().intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
        assertThat(comparison.chat().needsHealthTools()).isTrue();
        assertThat(comparison.chat().requiresKnowledge()).isFalse();
        assertThat(comparison.intent().shouldSearch()).isFalse();
        assertThat(comparison.offersWorkoutPlan()).isFalse();
        assertThat(comparison.audit().snapshot("TEST")).containsEntry("knowledgeIntent", "NOT_REQUIRED")
                .containsEntry("chatRoute", "RECORD_FIRST");
        verifyNoInteractions(knowledge, conversation, classifier);
    }

    @Test
    void activeGeneratorUsesServerRecordsButNeverRetrievesDocuments() {
        Member member = members.save(new Member("record-first-" + UUID.randomUUID() + "@example.com", "encoded-test-only", "fixture"));
        when(conversation.generate(anyString(), anyList(), anyList(), any(ChatIntentDecision.class), any(ChatAttemptAudit.class)))
                .thenReturn("확인한 기록을 바탕으로 설명할게요.");

        var generalHistory = history("성인 근력운동의 공식 권장량을 알려줘.");
        var general = preflight.prepare(generalHistory);
        assertThat(generator.generate(member.getId(), "PRIVATE_CONTEXT", generalHistory, general))
                .isEqualTo("확인한 기록을 바탕으로 설명할게요.");
        verify(conversation).generate(eq(""), eq(generalHistory), eq(List.of()), eq(general.chat()), eq(general.audit()));

        var personalHistory = history("내 이번 주 운동 기록을 보고 운동 추천해줘.");
        var personal = preflight.prepare(personalHistory);
        generator.generate(member.getId(), "PRIVATE_CONTEXT", personalHistory, personal);
        @SuppressWarnings("unchecked")
        var callbacks = (org.mockito.ArgumentCaptor<List<ToolCallback>>) (org.mockito.ArgumentCaptor<?>) org.mockito.ArgumentCaptor.forClass(List.class);
        var context = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(conversation).generate(context.capture(), eq(personalHistory), callbacks.capture(), eq(personal.chat()), eq(personal.audit()));
        assertThat(context.getValue()).contains("PRIVATE_CONTEXT", "SERVER_CONFIRMED_APP_RECORDS", "selectedPeriod", "timezone")
                .doesNotContain("sourceId", "embedding", "encoded-test-only", member.getEmail());
        assertThat(callbacks.getValue()).extracting(tool -> tool.getToolDefinition().name())
                .containsExactly("getExerciseRecords", "getDailyRecord", "getHealthSummary");
        assertThat(personal.audit().count("healthToolCalls")).isEqualTo(1);
        assertThat(personal.audit().snapshot("TEST")).containsEntry("knowledgeToolCalls", 0)
                .containsEntry("embeddingCalls", 0).containsEntry("vectorSearchCalls", 0);
        verifyNoInteractions(knowledge, classifier);
    }

    private static List<ChatMessageContext> history(String question) {
        return List.of(new ChatMessageContext(ChatMessageRole.USER, question));
    }
}
