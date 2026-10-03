package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.service.AiHealthContextService;
import com.example.myserver.service.chatguard.SpringAiGroundedDraftGenerator;
import com.example.myserver.service.chatguard.StructuredScopeClassifier;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercises the real @Primary guarded generator, auth, claim/persistence and unchanged SSE wire format. */
@SpringBootTest
@AutoConfigureMockMvc
class AiChatGuardedHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ChatMessageRepository messages;
    @MockitoBean AiHealthContextService healthContexts;
    @MockitoBean SpringAiGroundedDraftGenerator mainProvider;
    @MockitoBean StructuredScopeClassifier classifier;
    @MockitoBean HealthKnowledgeRetriever knowledge;

    @Test void fixedOodReplyPersistsOnceAndDuplicateRequestReturnsSameRowsWithoutPrivateContext() throws Exception {
        var member = member(); String request = request("유클리드 기하학 알려줘.");
        String first = mvc.perform(post("/api/members/{id}/chat/messages", member.getId()).with(asMember(member.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(request)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String duplicate = mvc.perform(post("/api/members/{id}/chat/messages", member.getId()).with(asMember(member.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(request)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var original = json.readTree(first); var replay = json.readTree(duplicate);
        assertThat(original.path("assistantMessage").path("id")).isEqualTo(replay.path("assistantMessage").path("id"));
        assertThat(original.path("userMessage").path("id")).isEqualTo(replay.path("userMessage").path("id"));
        assertThat(original.path("assistantMessage").path("content").asText()).startsWith("저는 건강 기록과 운동·영양");
        assertThat(original.path("userMessage").path("responseStatus").asText()).isEqualTo("SUCCEEDED");
        verifyNoInteractions(healthContexts, mainProvider, classifier, knowledge);
    }

    @Test void guardedSseDeltasCompletedAndStoredReplyAreExactlyEqual() throws Exception {
        var member = member();
        var started = mvc.perform(post("/api/members/{id}/chat/messages/stream", member.getId()).with(asMember(member.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(request("다익스트라 알고리즘 설명해줘.")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted()).andReturn();
        started.getAsyncResult(10000);
        String body = mvc.perform(asyncDispatch(started)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("event:accepted", "event:delta", "event:completed").doesNotContain("event:failed");
        StringBuilder deltas = new StringBuilder(); String completed = null; long userId = -1;
        for (String block : body.split("\\n\\n")) {
            String payload = block.lines().filter(l -> l.startsWith("data:")).map(l -> l.substring(5)).findFirst().orElse("");
            if (payload.isEmpty()) continue;
            var event = json.readTree(payload);
            if (block.contains("event:delta")) deltas.append(event.path("delta").asText());
            if (block.contains("event:completed")) {
                completed = event.path("assistantMessage").path("content").asText();
                userId = event.path("userMessage").path("id").asLong();
            }
        }
        assertThat(deltas.toString()).isNotEmpty().isEqualTo(completed);
        assertThat(messages.findByReplyToUserMessageId(userId).orElseThrow().getContent()).isEqualTo(completed);
        verifyNoInteractions(healthContexts, mainProvider, classifier, knowledge);
    }

    @Test void guardedFixedReplyDoesNotBypassMemberOwnershipOrAuthentication() throws Exception {
        var owner = member(); var other = member();
        mvc.perform(post("/api/members/{id}/chat/messages", owner.getId()).contentType(MediaType.APPLICATION_JSON)
                .content(request("안녕"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/members/{id}/chat/messages", owner.getId()).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(request("안녕"))).andExpect(status().isForbidden());
        verifyNoInteractions(healthContexts, mainProvider, classifier, knowledge);
    }
    private Member member() { return members.save(new Member("guard-" + UUID.randomUUID() + "@example.com", "encoded", "guard-test")); }
    private String request(String message) throws Exception { return json.writeValueAsString(Map.of("message", message, "clientRequestId", UUID.randomUUID().toString())); }
}
