package com.example.myserver.service.chatguard;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.retry.support.RetryTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real Spring AI request serialization against a loopback-only synthetic provider; no paid API or DB. */
class SpringAiRecordAnalysisTransportTest {
    private static final String MODEL = "loopback-configured-record-analysis-model";
    private static final String KEY = "loopback-fixture-not-a-credential";
    private static final String ANSWER = "{\"headline\":\"운동한 날의 식사 선택부터 살펴볼게요.\","
            + "\"meaning\":\"함께 남긴 식사와 운동이 다음 선택의 단서예요.\",\"evidenceIds\":[\"E1\"],"
            + "\"nextStep\":\"다음 식사는 기록했던 두부 메뉴를 선택지에 넣어보세요.\"}";
    private static final String DATA = "{\"record\":{\"startDate\":\"2026-10-05\",\"endDate\":\"2026-10-10\","
            + "\"totals\":{\"foodRecordCount\":2,\"exerciseRecordCount\":1,\"consumedCalories\":700,\"burnedCalories\":120},"
            + "\"syntheticFact\":\"PRIVATE_RECORD_FACT\"},"
            + "\"approvedEvidence\":[{\"id\":\"E1\",\"text\":\"저녁 식사에 두부가 기록됐어요.\"}],\"sparse\":true}";
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> requestPath = new AtomicReference<>();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private HttpServer server;
    private ExecutorService executor;
    private Logger rootLogger;
    private SpringAiConversationalGenerator generator;
    private volatile int status = 200;
    private volatile String responseBody;

    @BeforeEach @SuppressWarnings("unchecked")
    void startLoopbackProvider() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::respond);
        server.start();
        responseBody = json.writeValueAsString(Map.of("id", "loopback-record-completion", "object", "chat.completion",
                "created", 1, "model", MODEL, "choices", List.of(Map.of("index", 0, "finish_reason", "stop",
                        "message", Map.of("role", "assistant", "content", ANSWER)))));
        OpenAiApi api = OpenAiApi.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey(KEY).build();
        // Deliberately incompatible inherited defaults must be replaced, not merged into this route.
        OpenAiChatModel existing = OpenAiChatModel.builder().openAiApi(api)
                .defaultOptions(OpenAiChatOptions.builder().model("unrelated-global-model").temperature(0.2)
                        .maxTokens(600).toolChoice("auto").parallelToolCalls(true).build())
                .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
        ObjectProvider<OpenAiChatModel> models = mock(ObjectProvider.class);
        when(models.getIfAvailable()).thenReturn(existing);
        generator = new SpringAiConversationalGenerator(models,
                new ByteArrayResource("Synthetic natural-language policy".getBytes(StandardCharsets.UTF_8)),
                Clock.fixed(Instant.parse("2026-10-10T03:00:00Z"), ZoneOffset.UTC), MODEL, 900,
                new CasualAnswerValidator());
        rootLogger = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        logs.start();
        rootLogger.addAppender(logs);
    }

    @AfterEach void stopLoopbackProvider() throws Exception {
        if (rootLogger != null) rootLogger.detachAppender(logs);
        logs.stop();
        if (server != null) server.stop(0);
        if (executor != null) {
            executor.shutdownNow();
            executor.awaitTermination(1, TimeUnit.SECONDS);
        }
    }

    @Test void fixedPeriodWireRequestOmitsToolOnlyParametersAndInheritedUnsupportedOptions() throws Exception {
        ChatAttemptAudit audit = freshReadAudit();
        assertThat(generator.generateRecordAnalysis(DATA, history(), decision(), audit)).isEqualTo(ANSWER);
        assertThat(requests.get()).isOne();
        assertThat(requestPath.get()).isEqualTo("POST /v1/chat/completions");
        JsonNode body = json.readTree(requestBody.get());
        assertThat(body.path("model").asText()).isEqualTo(MODEL);
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(900);
        assertThat(body.path("stream").asBoolean()).isFalse();
        for (String field : List.of("tools", "tool_choice", "parallel_tool_calls", "temperature", "max_tokens", "response_format"))
            assertThat(body.hasNonNull(field)).as("wire parameter %s is omitted", field).isFalse();
        JsonNode messages = body.path("messages");
        assertThat(messages.size()).isEqualTo(4);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(1).path("content").asText()).contains("food AND exercise", "ALL matching rows");
        assertThat(messages.get(2).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(2).path("content").asText()).isEqualTo(history().get(0).content());
        assertThat(messages.get(3).path("role").asText()).isEqualTo("user");
        assertThat(messages.get(3).path("content").asText()).contains(DATA, "데이터");
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("healthToolCalls")).isOne();
        assertThat(audit.count("validationRejects")).isZero();
        assertNoPrivateLogs();
    }

    @Test void syntheticHttp400IsAttemptedOnceWithGenericErrorAndAllowlistedDiagnosticsOnly() {
        status = 400;
        responseBody = "{\"error\":{\"message\":\"PRIVATE_PROVIDER_BODY PRIVATE_RECORD_FACT " + KEY + "\","
                + "\"code\":\"unsupported_parameter\",\"param\":\"tool_choice\",\"unknown\":\"PRIVATE_UNKNOWN_FIELD\"}}";
        ChatAttemptAudit audit = freshReadAudit();
        assertThatThrownBy(() -> generator.generateRecordAnalysis(DATA, history(), decision(), audit))
                .isInstanceOf(AiChatProviderUnavailableException.class)
                .hasMessage("AI 코치와 통신할 수 없습니다. 잠시 후 다시 시도해주세요.");
        assertThat(requests.get()).isOne();
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("validationRejects")).isZero();
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage())
                .contains("Record analysis provider failure", "status=400", "code=unsupported_parameter", "parameter=tool_choice"));
        assertNoPrivateLogs();
    }

    private void respond(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        requestPath.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        } finally { exchange.close(); }
    }

    private static ChatAttemptAudit freshReadAudit() {
        ChatAttemptAudit audit = new ChatAttemptAudit();
        audit.increment("healthToolCalls");
        audit.healthTool("getRecordAnalysis");
        return audit;
    }

    private static List<ChatMessageContext> history() {
        return List.of(new ChatMessageContext(ChatMessageRole.USER,
                "2026-10-05부터 2026-10-10까지 식사와 운동 기록을 분석해줘."));
    }

    private static ChatIntentDecision decision() {
        return new ChatIntentDecision(ChatIntent.PERSONAL_RECORD_QUERY, ChatIntentDecision.RecordType.UNKNOWN,
                false, history().get(0).content());
    }

    private void assertNoPrivateLogs() {
        for (ILoggingEvent event : logs.list) {
            String logged = event.getFormattedMessage() + " " + (event.getThrowableProxy() == null ? ""
                    : ThrowableProxyUtil.asString(event.getThrowableProxy()));
            assertThat(logged).doesNotContain("PRIVATE_", KEY, DATA);
        }
    }
}
