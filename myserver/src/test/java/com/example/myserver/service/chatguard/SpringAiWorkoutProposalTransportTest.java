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
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real provider serialization, but loopback fixtures only: no paid AI, private records or DB. */
class SpringAiWorkoutProposalTransportTest {
    private static final String MODEL = "loopback-workout-model";
    private static final String ANSWER = "걷기 20분을 가볍게 해보세요. 오늘의 운동으로 만들어 볼까요?";
    private static final String BATCH_ANSWER = "걷기 20분, 스쿼트 운동 5분, 스트레칭 5분을 차례로 해보세요. 오늘의 운동으로 만들어 볼까요?";
    private final ObjectMapper json = new ObjectMapper();
    private final List<JsonNode> requests = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private ExecutorService executor;
    private SpringAiConversationalGenerator generator;
    private ExerciseMasterService masters;
    private ChatPresentationAssembler.Attempt attempt;
    private volatile boolean tomorrow;
    private volatile boolean batchSearch;
    private volatile boolean personal;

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

    @Test void batchCatalogFiltersWalkingVariantsAndCyclingToOneCardioBeforeComplementaryFinalProse() throws Exception {
        batchSearch = true;
        when(masters.search("걷기")).thenReturn(candidates(91, "걷기", ExerciseCategory.CARDIO));
        when(masters.search("근력")).thenReturn(candidates(101, "근력", ExerciseCategory.STRENGTH));
        when(masters.search("스트레칭")).thenReturn(candidates(201, "스트레칭", ExerciseCategory.FLEXIBILITY));
        var audit = new ChatAttemptAudit(); String question = "오늘 걷기와 근력, 스트레칭으로 운동을 추천해줘";
        assertThat(generator.generate("PRIVATE_CONTEXT_MUST_NOT_BE_SENT", history(question), ChatWorkoutPresentationTools.callbacks(attempt, json),
                decision(question), audit)).isEqualTo(BATCH_ANSWER);
        assertThat(requests).hasSize(3);
        assertRequiredTool(requests.get(0), "searchWorkoutCatalog"); assertRequiredTool(requests.get(1), "showWorkoutOptions");
        assertProseOnly(requests.get(2));
        var searchSchema = requests.get(0).path("tools").get(0).path("function").path("parameters");
        assertThat(searchSchema.path("properties").path("keywords").path("type").asText()).isEqualTo("array");
        assertThat(searchSchema.path("properties").path("keywords").path("maxItems").asInt()).isEqualTo(3);
        JsonNode offered = toolResult(requests.get(1), "tool-1");
        assertThat(offered).hasSize(15);
        assertThat(offered).allSatisfy(candidate -> {
            assertThat(candidate.size()).isEqualTo(7);
            assertThat(candidate.path("movementFamily").asText()).isNotBlank();
            assertThat(candidate.path("workoutRole").asText()).isIn("CARDIO", "STRENGTH", "MOBILITY", "OTHER");
            assertThat(candidate.toString()).doesNotContain("bodyWeight", "caloriesBurned", "memberId");
        });
        assertThat(offered).extracting(candidate -> candidate.path("id").asLong()).doesNotHaveDuplicates();
        JsonNode selected = toolResult(requests.get(2), "tool-2");
        assertThat(selected).extracting(workout -> workout.path("exerciseMasterId").asLong()).containsExactly(91L, 101L, 201L);
        assertThat(selected).extracting(workout -> workout.path("durationMinutes").asInt()).containsExactly(20, 5, 5);
        assertThat(selected.toString()).doesNotContain("대체 걷기", "자전거", "다른 유산소 활동");
        assertThat(attempt.presentation().blocks()).singleElement().satisfies(block -> {
            assertThat(block.type()).isEqualTo("WORKOUT_OPTIONS");
            assertThat(block.workouts()).extracting(workout -> workout.exerciseMasterId()).containsExactly(91L, 101L, 201L);
        });
        assertThat(requests).allSatisfy(body -> assertThat(body.toString()).doesNotContain("PRIVATE_CONTEXT_MUST_NOT_BE_SENT"));
        assertThat(audit.count("mainProviderCalls")).isEqualTo(3); assertThat(audit.count("healthToolCalls")).isZero();
        verify(masters).search("걷기"); verify(masters).search("근력"); verify(masters).search("스트레칭"); verifyNoMoreInteractions(masters);
    }

    @Test void personalBatchProposalKeepsOneFreshReadAndFourProviderCallsWithoutRestoringProposalTools() throws Exception {
        personal = true; batchSearch = true;
        when(masters.search("걷기")).thenReturn(candidates(91, "걷기", ExerciseCategory.CARDIO));
        when(masters.search("근력")).thenReturn(candidates(101, "근력", ExerciseCategory.STRENGTH));
        when(masters.search("스트레칭")).thenReturn(candidates(201, "스트레칭", ExerciseCategory.FLEXIBILITY));
        var audit = new ChatAttemptAudit();
        var readDefinition = ToolDefinition.builder().name("getDailyRecord").description("Synthetic read-only today fixture")
                .inputSchema("{\"type\":\"object\",\"properties\":{\"date\":{\"type\":\"string\"}},\"required\":[\"date\"],\"additionalProperties\":false}").build();
        ToolCallback read = new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() { return readDefinition; }
            @Override public String call(String input) {
                assertThat(input).isEqualTo("{\"date\":\"2026-10-10\"}");
                audit.increment("healthToolCalls");
                return "{\"data\":{\"date\":\"2026-10-10\",\"exerciseRecordCount\":1,\"exerciseReturnedCount\":1,"
                        + "\"exerciseTruncated\":false,\"exercises\":[{\"exerciseName\":\"걷기\",\"durationMinutes\":20,\"caloriesBurned\":82}]},"
                        + "\"semantics\":\"App records only; missing entries are NO_APP_RECORDS\"}";
            }
        };
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(read); callbacks.addAll(ChatWorkoutPresentationTools.callbacks(attempt, json));
        String question = "내 건강 목표와 오늘 기록을 참고해서 오늘 운동을 추천해줘";
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, ChatIntentDecision.RecordType.EXERCISE, false, question);
        assertThat(generator.generate("SYNTHETIC_CONTEXT_ONLY_NO_PERSONAL_DATA", history(question), callbacks, decision, audit)).isEqualTo(BATCH_ANSWER);
        assertThat(requests).hasSize(4);
        assertRequiredTool(requests.get(0), "getDailyRecord");
        assertRequiredTool(requests.get(1), "searchWorkoutCatalog"); assertRequiredTool(requests.get(2), "showWorkoutOptions");
        var finalRequest = requests.get(3);
        assertThat(finalRequest.path("tools")).hasSize(1);
        assertThat(finalRequest.path("tools").get(0).path("function").path("name").asText()).isEqualTo("getDailyRecord");
        assertThat(finalRequest.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(toolResult(requests.get(2), "tool-2")).hasSize(15);
        assertThat(toolResult(finalRequest, "tool-3")).extracting(workout -> workout.path("exerciseMasterId").asLong()).containsExactly(91L, 101L, 201L);
        assertThat(audit.count("healthToolCalls")).isOne(); assertThat(audit.count("mainProviderCalls")).isEqualTo(4);
        verify(masters).search("걷기"); verify(masters).search("근력"); verify(masters).search("스트레칭"); verifyNoMoreInteractions(masters);
    }

    private JsonNode toolResult(JsonNode request, String callId) throws IOException {
        for (JsonNode message : request.path("messages")) if ("tool".equals(message.path("role").asText())
                && callId.equals(message.path("tool_call_id").asText())) return json.readTree(message.path("content").asText());
        throw new AssertionError("A bounded tool response must be supplied to the following provider step");
    }

    private static List<ExerciseMasterSearchResponse> candidates(long firstId, String name, ExerciseCategory category) {
        List<String> aliases = name.equals("걷기") ? List.of("걷기", "천천히 걷기", "자전거", "편안한 걷기", "가벼운 걷기")
                : name.equals("근력") ? List.of("스쿼트 운동", "팔굽혀펴기", "플랭크", "근력 운동 일반", "웨이트 트레이닝")
                : List.of("스트레칭", "가벼운 스트레칭", "stretching", "light stretching", "Stretching");
        var result = new ArrayList<ExerciseMasterSearchResponse>();
        for (int index = 0; index < 5; index++) result.add(new ExerciseMasterSearchResponse(firstId + index,
                aliases.get(index), category, new BigDecimal("3.5"), ExerciseInputType.DURATION));
        return result;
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
        int proposalStep = personal ? index - 1 : index;
        Map<String, Object> message;
        String finish;
        if (personal && index == 1) {
            message = Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of("id", "tool-" + index,
                    "type", "function", "function", Map.of("name", "getDailyRecord", "arguments", "{\"date\":\"2026-10-10\"}"))));
            finish = "tool_calls";
        } else if (!tomorrow && proposalStep < 3) {
            String name = proposalStep == 1 ? "searchWorkoutCatalog" : "showWorkoutOptions";
            String arguments = proposalStep == 1 ? (batchSearch ? "{\"keywords\":[\"걷기\",\"근력\",\"스트레칭\"]}" : "{\"keyword\":\"걷기\"}") :
                    (batchSearch ? "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가벼운 걷기\"},{\"exerciseMasterId\":92,\"durationMinutes\":30,\"reason\":\"대체 걷기\"},{\"exerciseMasterId\":93,\"durationMinutes\":15,\"reason\":\"다른 유산소 활동\"},{\"exerciseMasterId\":101,\"durationMinutes\":5,\"reason\":\"근력 활동\"},{\"exerciseMasterId\":201,\"durationMinutes\":5,\"reason\":\"마무리 이완\"}]}" :
                    "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가볍게 시작해요\"}]}");
            message = Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of("id", "tool-" + index,
                    "type", "function", "function", Map.of("name", name, "arguments", arguments))));
            finish = "tool_calls";
        } else {
            message = Map.of("role", "assistant", "content", tomorrow ? "내일은 가벼운 걷기를 해보세요." : batchSearch ? BATCH_ANSWER : ANSWER);
            finish = "stop";
        }
        // Match providers which reject standalone tool_choice on a prose-only request.
        boolean invalidFinal = (tomorrow || proposalStep == 3) && !personal && (body.hasNonNull("tools") || body.hasNonNull("tool_choice"));
        if (personal && proposalStep == 3) for (JsonNode tool : body.path("tools")) {
            String name = tool.path("function").path("name").asText();
            if ("searchWorkoutCatalog".equals(name) || "showWorkoutOptions".equals(name)) invalidFinal = true;
        }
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
