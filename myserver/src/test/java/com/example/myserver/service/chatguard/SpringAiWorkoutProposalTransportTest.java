package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.service.AiHealthDataToolService;
import com.example.myserver.service.ChatPresentationAssembler;
import com.example.myserver.service.ExerciseMasterService;
import com.example.myserver.service.FoodMasterService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.retry.support.RetryTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real provider serialization, but loopback fixtures only: no paid AI, private records or DB. */
class SpringAiWorkoutProposalTransportTest {
    private static final String MODEL = "loopback-workout-model";
    private static final String ANSWER = "걷기 20분을 가볍게 해보세요. 오늘의 운동으로 만들어 볼까요?";
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private ExecutorService executor;
    private SpringAiConversationalGenerator generator;
    private ExerciseMasterService masters;
    private ChatPresentationAssembler.Attempt attempt;
    private volatile boolean tomorrow;

    @BeforeEach @SuppressWarnings("unchecked")
    void startProvider() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::respond);
        server.start();
        var api = OpenAiApi.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("loopback-fixture-not-a-credential").build();
        var existing = OpenAiChatModel.builder().openAiApi(api).defaultOptions(OpenAiChatOptions.builder()
                .model("unrelated-global-model").temperature(0.2).maxTokens(600).toolChoice("auto")
                .parallelToolCalls(true).build()).retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
        ObjectProvider<OpenAiChatModel> models = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(existing);
        var clock = Clock.fixed(Instant.parse("2026-10-10T03:00:00Z"), ZoneOffset.UTC);
        generator = new SpringAiConversationalGenerator(models, new ByteArrayResource("Synthetic policy".getBytes(StandardCharsets.UTF_8)),
                clock, MODEL, 900, new CasualAnswerValidator());
        masters = mock(ExerciseMasterService.class);
        when(masters.search("걷기")).thenReturn(List.of(new ExerciseMasterSearchResponse(91L, "걷기", ExerciseCategory.CARDIO,
                new BigDecimal("3.5"), ExerciseInputType.DURATION)));
        attempt = new ChatPresentationAssembler(json, mock(FoodMasterService.class), mock(AiHealthDataToolService.class), masters, clock)
                .newAttempt(7L, null);
    }

    @AfterEach void stopProvider() throws Exception {
        if (server != null) server.stop(0);
        if (executor != null) {
            executor.shutdownNow();
            executor.awaitTermination(1, TimeUnit.SECONDS);
        }
    }

    @Test void casualSearchAndSelectionAreRequiredButFinalWireHasNoToolsOrToolChoice() {
        var audit = new ChatAttemptAudit();
        String question = "오늘 운동 추천해줘";
        assertThat(generator.generate("PRIVATE_CONTEXT_MUST_NOT_BE_SENT", history(question), ChatWorkoutPresentationTools.callbacks(attempt, json),
                decision(question), audit)).isEqualTo(ANSWER);
        assertThat(requests).hasSize(3);
        assertRequiredTool(requests.get(0), "searchWorkoutCatalog");
        assertRequiredTool(requests.get(1), "showWorkoutOptions");
        assertProseOnly(requests.get(2));
        assertThat(requests.get(2).path("messages").toString()).contains("걷기", "durationMinutes", "20");
        assertThat(requests).allSatisfy(body -> assertThat(body.toString()).doesNotContain("PRIVATE_CONTEXT_MUST_NOT_BE_SENT"));
        assertThat(audit.count("mainProviderCalls")).isEqualTo(3);
        assertThat(audit.count("healthToolCalls")).isZero();
        assertThat(attempt.presentation().blocks()).anySatisfy(block -> {
            assertThat(block.type()).isEqualTo("WORKOUT_OPTIONS");
            assertThat(block.workouts()).singleElement().satisfies(workout -> {
                assertThat(workout.exerciseMasterId()).isEqualTo(91L);
                assertThat(workout.durationMinutes()).isEqualTo(20);
            });
        });
        verify(masters).search("걷기");
    }

    @Test void tomorrowWireIsTextOnlyDespiteSuppliedWorkoutCallbacksAndInheritedAutoChoice() {
        tomorrow = true;
        var audit = new ChatAttemptAudit();
        String question = "내일 운동 추천해줘";
        assertThat(generator.generate("PRIVATE_CONTEXT_MUST_NOT_BE_SENT", history(question), ChatWorkoutPresentationTools.callbacks(attempt, json),
                decision(question), audit)).isEqualTo("내일은 가벼운 걷기를 해보세요.");
        assertThat(requests).hasSize(1);
        assertProseOnly(requests.get(0));
        assertThat(requests.get(0).toString()).doesNotContain("PRIVATE_CONTEXT_MUST_NOT_BE_SENT");
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("healthToolCalls")).isZero();
        assertThat(attempt.presentation()).isNull();
        verifyNoInteractions(masters);
    }

    private void assertRequiredTool(JsonNode body, String name) {
        assertThat(body.path("tool_choice").asText()).isEqualTo("required");
        assertThat(body.path("parallel_tool_calls").asBoolean()).isFalse();
        assertThat(body.path("tools").size()).isOne();
        assertThat(body.path("tools").get(0).path("function").path("name").asText()).isEqualTo(name);
    }

    private void assertProseOnly(JsonNode body) {
        assertThat(body.path("model").asText()).isEqualTo(MODEL);
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(900);
        for (String field : List.of("tools", "tool_choice", "parallel_tool_calls", "temperature", "max_tokens", "response_format"))
            assertThat(body.hasNonNull(field)).as("wire parameter %s is omitted", field).isFalse();
    }

    private void respond(HttpExchange exchange) throws IOException {
        JsonNode body = json.readTree(exchange.getRequestBody());
        requests.add(body);
        int index = requests.size();
        Map<String, Object> message;
        String finish;
        if (!tomorrow && index < 3) {
            String name = index == 1 ? "searchWorkoutCatalog" : "showWorkoutOptions";
            String arguments = index == 1 ? "{\"keyword\":\"걷기\"}" :
                    "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가볍게 시작해요\"}]}";
            message = Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of("id", "tool-" + index,
                    "type", "function", "function", Map.of("name", name, "arguments", arguments))));
            finish = "tool_calls";
        } else {
            message = Map.of("role", "assistant", "content", tomorrow ? "내일은 가벼운 걷기를 해보세요." : ANSWER);
            finish = "stop";
        }
        // Match providers which reject standalone tool_choice on a prose-only request.
        boolean invalidFinal = (tomorrow || index == 3) && (body.hasNonNull("tools") || body.hasNonNull("tool_choice"));
        byte[] bytes = json.writeValueAsBytes(invalidFinal ? Map.of("error", Map.of("message", "tool_choice without tools",
                "code", "unsupported_parameter", "param", "tool_choice")) : Map.of("id", "loopback-workout-completion",
                "object", "chat.completion", "created", 1, "model", MODEL,
                "choices", List.of(Map.of("index", 0, "finish_reason", finish, "message", message))));
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        try {
            exchange.sendResponseHeaders(invalidFinal ? 400 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally { exchange.close(); }
    }

    private static List<ChatMessageContext> history(String question) { return List.of(new ChatMessageContext(ChatMessageRole.USER, question)); }
    private static ChatIntentDecision decision(String question) {
        return new ChatIntentDecision(ChatIntent.CASUAL_COACHING, ChatIntentDecision.RecordType.EXERCISE, false, question);
    }
}
