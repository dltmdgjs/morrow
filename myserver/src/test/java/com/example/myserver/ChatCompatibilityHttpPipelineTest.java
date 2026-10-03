package com.example.myserver;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.knowledge.*;
import com.example.myserver.service.chatguard.ChatAttemptAudit;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Actual HTTP/auth/JPA/Scope/Intent/tools/renderers; only external model + retrieval transport are fixtures.
 * Counts below are SIMULATED dispatches, never reported as actual OpenAI usage or live answer accuracy. */
@SpringBootTest
@AutoConfigureMockMvc
class ChatCompatibilityHttpPipelineTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ChatMessageRepository messages;
    @Autowired Clock clock;
    @MockitoBean OpenAiChatModel provider;
    @MockitoBean HealthKnowledgeRetriever retrieval;
    private JsonNode activeCase;

    @Test void newCompatibilityDatasetTraversesFinalHttpPipeline() throws Exception {
        var dataset = json.readTree(Path.of("knowledge/chat-compatibility-cases-482.json").toFile());
        when(retrieval.retrieve(any())).thenReturn(retrievalFixture());
        installModelTransportFixture();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        Logger logger = (Logger) LoggerFactory.getLogger(ChatAttemptAudit.class);
        appender.start(); logger.addAppender(appender);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try {
            for (var sample : dataset.path("cases")) {
                activeCase = sample;
                Member member = members.save(new Member("compatibility-" + UUID.randomUUID() + "@example.com", "encoded-test-only", "compatibility"));
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", sample.path("id").asText()); row.put("language", sample.path("language").asText());
                try {
                    String answer = "";
                    JsonNode audit = null;
                    for (var question : sample.path("users")) {
                        appender.list.clear();
                        var response = http.perform(post("/api/members/{id}/chat/messages", member.getId())
                                .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of("message", question.asText(), "clientRequestId", UUID.randomUUID().toString()))))
                                .andReturn().getResponse();
                        assertThat(response.getStatus()).as(sample.path("id").asText()).isEqualTo(201);
                        JsonNode body = json.readTree(response.getContentAsString());
                        answer = body.path("assistantMessage").path("content").asText();
                        long userId = body.path("userMessage").path("id").asLong();
                        assertThat(messages.findByReplyToUserMessageId(userId).orElseThrow().getContent()).isEqualTo(answer);
                        var event = appender.list.stream().map(ILoggingEvent::getFormattedMessage)
                                .filter(s -> s.startsWith("AI_COACH_AUDIT {")).reduce((a, b) -> b).orElseThrow();
                        audit = json.readTree(event.substring("AI_COACH_AUDIT ".length()));
                    }
                    boolean scope = sample.path("scope").asText().equals(audit.path("scope").asText());
                    boolean intent = sample.path("intent").asText().equals(audit.path("chatIntent").asText());
                    boolean knowledge = sample.path("knowledge").asText().equals(audit.path("knowledgeIntent").asText());
                    boolean health = sample.path("healthRequired").asBoolean() == (audit.path("healthToolCalls").asInt() > 0);
                    boolean continuity = sample.path("continuation").asBoolean() == audit.path("continuation").asBoolean();
                    boolean knowledgeCalls = sample.path("knowledge").asText().equals("REQUIRED")
                            == (audit.path("knowledgeToolCalls").asInt() > 0);
                    boolean preserved = true;
                    for (var phrase : sample.path("preserve")) preserved &= answer.contains(phrase.asText());
                    boolean normal = !Set.of("OUT_OF_SCOPE", "MEDICAL_HIGH_RISK").contains(sample.path("scope").asText())
                            && !sample.path("intent").asText().equals("GREETING");
                    boolean main = normal == (audit.path("mainProviderCalls").asInt() > 0);
                    boolean noRagAbstention = !sample.path("knowledge").asText().equals("NOT_REQUIRED")
                            || !answer.contains("등록된 공식 근거");
                    row.put("scopeCorrect", scope); row.put("intentCorrect", intent); row.put("knowledgeIntentCorrect", knowledge);
                    row.put("healthRoutingCorrect", health); row.put("knowledgeRoutingCorrect", knowledgeCalls);
                    row.put("continuationCorrect", continuity); row.put("informationPreserved", preserved);
                    row.put("mainRoutingCorrect", main); row.put("noSpuriousKnowledgeAbstention", noRagAbstention);
                    row.put("expected", json.convertValue(sample, Map.class)); row.put("audit", json.convertValue(audit, Map.class));
                    boolean passed = scope && intent && knowledge && health && knowledgeCalls && continuity && preserved && main && noRagAbstention;
                    row.put("passed", passed);
                    if (!passed) failures.add(sample.path("id").asText() + ": " + row);
                } catch (Exception | AssertionError failure) {
                    row.put("passed", false); row.put("errorType", failure.getClass().getSimpleName());
                    failures.add(sample.path("id").asText() + ": " + failure.getClass().getSimpleName());
                }
                rows.add(row);
            }
        } finally { logger.detachAppender(appender); appender.stop(); }
        Path output = Path.of("build/reports/chat-compatibility/http-fixture-482.json");
        Files.createDirectories(output.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), Map.of("mode", "DETERMINISTIC_FULL_HTTP_PIPELINE_EXTERNAL_TRANSPORT_FIXTURE",
                "notLiveProviderAccuracy", true, "datasetVersion", dataset.path("version").asText(), "cases", rows,
                "caseCount", rows.size(), "passed", rows.stream().filter(r -> Boolean.TRUE.equals(r.get("passed"))).count()));
        assertThat(failures).isEmpty();
        assertThat(rows.size()).isGreaterThanOrEqualTo(40);
    }

    private void installModelTransportFixture() {
        when(provider.mutate()).thenAnswer(ignored -> {
            var builder = mock(OpenAiChatModel.Builder.class, RETURNS_SELF);
            var isolated = mock(OpenAiChatModel.class);
            var registry = new AtomicReference<ObservationRegistry>();
            when(builder.observationRegistry(any())).thenAnswer(invocation -> { registry.set(invocation.getArgument(0)); return builder; });
            when(builder.build()).thenReturn(isolated);
            when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> {
                Prompt prompt = invocation.getArgument(0);
                return Observation.createNotStarted("chat.model.fixture", () -> ChatModelObservationContext.builder()
                        .provider("fixture-not-openai").prompt(prompt).build(), registry.get()).observe(() -> {
                    var options = (OpenAiChatOptions) prompt.getOptions();
                    if ("required".equals(options.getToolChoice())) {
                        var tool = options.getToolCallbacks().get(0);
                        LocalDate date = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
                        String args = "{\"startDate\":\"" + date.minusDays(6) + "\",\"endDate\":\"" + date + "\"}";
                        if (tool.getToolDefinition().name().equals("getDailyRecord")) args = "{\"date\":\"" + date + "\"}";
                        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("")
                                .toolCalls(List.of(new AssistantMessage.ToolCall("fixture-read", "function",
                                        tool.getToolDefinition().name(), args))).build())));
                    }
                    try { return new ChatResponse(List.of(new Generation(new AssistantMessage(fixtureReply(prompt, registry.get()))))); }
                    catch (Exception e) { throw new IllegalStateException("Invalid fixture response", e); }
                });
            });
            return builder;
        });
    }

    private String fixtureReply(Prompt prompt, ObservationRegistry registry) throws Exception {
        OpenAiChatOptions options = (OpenAiChatOptions) prompt.getOptions();
        // Unknown Scope input remains unknown: the fixture never reads gold scope to rescue routing.
        if (options.getMaxCompletionTokens() != null && options.getMaxCompletionTokens() == 128)
            return "{\"scope\":\"UNCERTAIN\"}";
        List<Map<String, Object>> facts = new ArrayList<>();
        if (!options.getToolCallbacks().isEmpty()) {
            var callback = options.getToolCallbacks().get(0);
            LocalDate date = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
            String request = json.writeValueAsString(callback.getToolDefinition().name().equals("getDailyRecord")
                    ? Map.of("date", date.toString()) : Map.of("startDate", date.minusDays(6).toString(), "endDate", date.toString()));
            var result = json.readTree(callback.call(request));
            for (var fact : result.path("approvedFacts")) facts.add(Map.of("claimId", fact.path("id").asText(),
                    "text", fact.path("text").asText(), "sourceId", "", "section", "", "evidenceIds", List.of(fact.path("id").asText())));
            Observation.createNotStarted("chat.model.fixture-continuation", () -> ChatModelObservationContext.builder()
                    .provider("fixture-not-openai").prompt(prompt).build(), registry).observe(() -> {});
        }
        if (options.getResponseFormat() != null) {
            List<Map<String, Object>> claims = new ArrayList<>(facts.stream().limit(1).toList());
            for (var message : prompt.getInstructions()) {
                if (!message.getText().startsWith("{\"approvedKnowledgeCandidates\"")) continue;
                var candidates = json.readTree(message.getText()).path("approvedKnowledgeCandidates");
                for (var c : candidates) {
                    if (claims.size() >= 4) break;
                    claims.add(Map.of("claimId", c.path("claimId").asText(), "text", c.path("text").asText(),
                            "sourceId", c.path("sourceId").asText(), "section", c.path("section").asText(),
                            "evidenceIds", List.of(c.path("evidenceId").asText())));
                }
            }
            return json.writeValueAsString(Map.of("answer", String.join("\n", claims.stream().map(c -> (String)c.get("text")).toList()),
                    "claims", claims, "usedEvidenceIds", claims.stream().map(c -> ((List<?>)c.get("evidenceIds")).get(0)).distinct().toList()));
        }
        String expected = activeCase.path("intent").asText();
        if (expected.equals("RECORD_ACTION")) {
            String details = String.join(" ", json.convertValue(activeCase.path("preserve"), List.class));
            return details + " 내용을 확인했어요. 이 채팅에서는 직접 저장할 수 없어요. 기록 탭에서 운동 추가를 선택하고 입력한 뒤 저장해 주세요.";
        }
        if (!facts.isEmpty()) {
            String fact = (String)facts.get(0).get("text");
            return expected.equals("PERSONAL_COACHING") ? fact + " 저녁에는 두부 채소볶음이나 달걀 덮밥을 선택해 볼 수 있어요." : fact;
        }
        if (expected.equals("APP_HELP")) return "기록 탭에서 운동 항목을 확인할 수 있어요. 추가하려면 운동 추가를 선택해 주세요.";
        return "식사는 두부와 채소를 곁들인 덮밥처럼 편한 메뉴를 골라볼 수 있어요. 가볍게 움직이고 싶다면 산책이나 편안한 스트레칭도 선택지예요.";
    }

    private KnowledgeRetrievalResult retrievalFixture() throws Exception {
        List<KnowledgeChunk> chunks = new ArrayList<>();
        var source = json.readTree(getClass().getResourceAsStream("/knowledge/reviewed-chunks-481.json"));
        for (var c : source) {
            String section = c.path("section_path").asText();
            if (!section.endsWith("Key Guidelines for Adults") && !section.endsWith("Fruit and vegetables")
                    && !section.endsWith("Inactive or Insufficiently Active Adults") && !section.endsWith("Gradual Walking")) continue;
            String id = c.path("source_id").asText();
            KnowledgeSource metadata = new KnowledgeSource(id, "fixture", "fixture", "https://example.com/public-fixture",
                    LocalDate.of(2020,1,1), "fixture", "en", id.startsWith("US_") ? KnowledgeCategory.PHYSICAL_ACTIVITY : KnowledgeCategory.NUTRITION,
                    KnowledgePopulation.GENERAL_ADULT, "fixture");
            chunks.add(new KnowledgeChunk("fixture-" + chunks.size(), metadata, section, 1, 1, c.path("content").asText(), "fixture", .9));
        }
        return new KnowledgeRetrievalResult(KnowledgeRetrievalStatus.OK, chunks);
    }
}
