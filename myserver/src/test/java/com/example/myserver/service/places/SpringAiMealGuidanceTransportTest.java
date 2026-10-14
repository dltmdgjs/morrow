package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real typed Spring AI wire contract with synthetic health data; only loopback, never live providers. */
class SpringAiMealGuidanceTransportTest {
    private static final String VALID = "{\"directions\":[{\"directionId\":\"EXERCISE_RECOVERY\",\"evidenceIds\":[\"TODAY_EXERCISE\"]}]}";
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> request = new AtomicReference<>();
    private final CountDownLatch disconnected = new CountDownLatch(1);
    private final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs = new ch.qos.logback.core.read.ListAppender<>();
    private ch.qos.logback.classic.Logger rootLogger;
    private HttpServer server;
    private ExecutorService executor;
    private OpenAiApi api;
    private volatile int status = 200;
    private volatile boolean holdOpen;
    private volatile boolean fragmentWrites;
    private volatile String response;

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool(); server.setExecutor(executor);
        server.createContext("/", this::respond); server.start();
        response = event(Map.of("content", VALID), "stop") + "data: [DONE]\n\n";
        api = OpenAiApi.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("loopback-fixture-not-a-credential").build();
        rootLogger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs.start(); rootLogger.addAppender(logs);
    }
    @AfterEach void cleanup() throws Exception {
        if (rootLogger != null) rootLogger.detachAppender(logs); logs.stop();
        if (server != null) server.stop(0);
        if (executor != null) { executor.shutdownNow(); executor.awaitTermination(1, TimeUnit.SECONDS); }
    }

    @Test void actualWireContainsOnlyAllowedOwnSummaryNoGoogleGpsOrIdentity() throws Exception {
        assertThat(generator(Duration.ofSeconds(5)).generate(SpringAiMealGuidanceGeneratorTest.input())).isEqualTo(VALID);
        var body = json.readTree(request.get());
        assertThat(calls.get()).isEqualTo(1);
        assertThat(body.path("model").asText()).isEqualTo("configured-fixture-model");
        assertThat(body.path("store").asBoolean()).isFalse();
        assertThat(body.hasNonNull("tools")).isFalse(); assertThat(body.hasNonNull("tool_choice")).isFalse();
        var schema = body.path("response_format").path("json_schema");
        assertThat(schema.path("strict").asBoolean()).isTrue();
        assertThat(schema.path("schema")).isEqualTo(json.readTree(SpringAiMealGuidanceGenerator.SCHEMA));
        String system = body.path("messages").get(0).path("content").asText();
        assertThat(system).contains(SpringAiMealGuidanceGenerator.evidencePolicy());
        var payload = json.readTree(body.path("messages").get(1).path("content").asText());
        var fields = new ArrayList<String>(); payload.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("savedDailyCalorieGoal", "today", "recent", "weightGoalDirection", "evidence");
        assertThat(payload.path("today").path("calories").isNull()).isTrue();
        assertThat(payload.path("recent").path("averageCaloriesPerRecordedDay").isNull()).isTrue();
        assertThat(payload.toString()).doesNotContain("memberId", "email", "name", "latitude", "longitude", "placeId",
                "restaurant", "types", "rating", "photo", "googleMapsUri", "url", "latestWeight", "goalWeight", "\"age\"", "gender");
        assertThat(request.get()).doesNotContain("PRIVATE_ACCOUNT_NAME", "PRIVATE_ACCOUNT_EMAIL", "PRIVATE_GOOGLE_PLACE_ID",
                "PRIVATE_PHOTO_NAME", "37.567891", "127.123456", "PRIVATE_REVIEW_TEXT");
    }

    @Test void errorRefusalMalformedAndOversizeAreOneAttemptAndNeverLeakProviderContent() throws Exception {
        for (String fixture : new String[]{
                event(Map.of("content", VALID, "refusal", "PRIVATE_REFUSAL"), "stop") + "data: [DONE]\n\n",
                event(Map.of("content", VALID), "length") + "data: [DONE]\n\n",
                "data: {malformed-PRIVATE_BODY}\n\ndata: [DONE]\n\n",
                "data: " + "PRIVATE_BODY".repeat(30000) + "\n\n"}) {
            response = fixture; int before = calls.get();
            assertThatThrownBy(() -> generator(Duration.ofSeconds(5)).generate(SpringAiMealGuidanceGeneratorTest.input()))
                    .hasMessage("Meal guidance unavailable").hasNoCause();
            assertThat(calls.get()).isEqualTo(before + 1); assertPrivateLogs();
        }
        status = 429; response = "{\"error\":{\"message\":\"PRIVATE_RATE_LIMIT\"}}";
        int before = calls.get();
        assertThatThrownBy(() -> generator(Duration.ofSeconds(5)).generate(SpringAiMealGuidanceGeneratorTest.input()))
                .hasMessage("Meal guidance unavailable").hasNoCause();
        assertThat(calls.get()).isEqualTo(before + 1); assertPrivateLogs();
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo(DiningAiDiagnostics.class.getName());
            assertThat(event.getFormattedMessage()).contains("HTTP status=429");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test void realTransportAssemblesRoleContentAndStopEventsAcrossSeveralNativeWrites() throws Exception {
        fragmentWrites = true;
        response = event(Map.of("role", "assistant"), null)
                + event(Map.of("content", "{\"directions\":["), null)
                + event(Map.of("content", "{\"directionId\":\"EXERCISE_RECOVERY\","), null)
                + event(Map.of("content", "\"evidenceIds\":[\"TODAY_EXERCISE\"]}]}"), null)
                + event(Map.of(), "stop") + "data: [DONE]\n\n";
        assertThat(generator(Duration.ofSeconds(5)).generate(SpringAiMealGuidanceGeneratorTest.input())).isEqualTo(VALID);
        assertThat(calls.get()).isEqualTo(1);
        assertPrivateLogs();
    }

    @Test void legitimateV2InputAboveSixteenKilobytesCrossesNativeHttpWithoutChangingItsAllowedData() throws Exception {
        var detailed = SpringAiMealGuidanceGeneratorTest.detailedInput("🧠".repeat(78), "🧠".repeat(78));
        assertThat(json.writeValueAsString(detailed).getBytes(StandardCharsets.UTF_8).length).isBetween(16385, 32768);
        assertThat(generator(Duration.ofSeconds(5)).generate(detailed)).isEqualTo(VALID);
        assertThat(calls.get()).isEqualTo(1);
        var body = json.readTree(request.get());
        var payload = json.readTree(body.path("messages").get(1).path("content").asText());
        assertThat(body.path("messages").get(1).path("content").asText()).isEqualTo(json.writeValueAsString(detailed));
        assertThat(payload.path("recordContext").path("foodRecords").size()).isEqualTo(20);
        assertThat(payload.path("recordContext").path("exerciseRecords").size()).isEqualTo(12);
        assertPrivateLogs();
    }

    @Test void privateInputAboveThirtyTwoKilobytesIsRejectedBeforeNativeHttpWithoutOriginalContentLogs() throws Exception {
        var oversized = SpringAiMealGuidanceGeneratorTest.oversizedInput();
        assertThat(json.writeValueAsString(oversized).getBytes(StandardCharsets.UTF_8).length).isGreaterThan(32768);
        assertThatThrownBy(() -> generator(Duration.ofSeconds(5)).generate(oversized))
                .hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.INPUT_LIMIT));
        assertThat(calls.get()).isZero();
        assertThat(request.get()).isNull();
        assertPrivateLogs();
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo(DiningAiDiagnostics.class.getName());
            assertThat(event.getFormattedMessage()).contains("operation=MEAL_GUIDANCE", "reason=INPUT_LIMIT");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    @Test void completeResponseDeadlineCancelsNativeSocketWithoutRetry() throws Exception {
        holdOpen = true; long start = System.nanoTime();
        assertThatThrownBy(() -> generator(Duration.ofSeconds(1)).generate(SpringAiMealGuidanceGeneratorTest.input()))
                .hasMessage("Meal guidance unavailable").hasNoCause();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(700), Duration.ofSeconds(4));
        assertThat(disconnected.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(calls.get()).isEqualTo(1);
    }

    private SpringAiMealGuidanceGenerator generator(Duration timeout) {
        ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class); when(apis.getIfAvailable()).thenReturn(api);
        return new SpringAiMealGuidanceGenerator(apis, json, "configured-fixture-model", timeout, 1000);
    }
    private String event(Map<String, String> delta, String finish) throws IOException {
        var chunk = json.createObjectNode().put("id", "loopback-fixture").put("object", "chat.completion.chunk");
        chunk.put("created", 1).put("model", "fixture");
        var choice = chunk.putArray("choices").addObject().put("index", 0);
        choice.set("delta", json.valueToTree(delta));
        if (finish == null) choice.putNull("finish_reason"); else choice.put("finish_reason", finish);
        return "data: " + json.writeValueAsString(chunk) + "\n\n";
    }
    private void respond(HttpExchange exchange) throws IOException {
        calls.incrementAndGet(); request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        exchange.getResponseHeaders().set("Content-Type", status == 200 ? "text/event-stream; charset=UTF-8" : "application/json");
        try {
            if (!holdOpen) {
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                if (!fragmentWrites) exchange.getResponseBody().write(bytes);
                else // Split even within event/UTF-8 boundaries; no reliance on one event per native buffer.
                    for (int offset = 0; offset < bytes.length; offset += 37) {
                        exchange.getResponseBody().write(bytes, offset, Math.min(37, bytes.length - offset));
                        exchange.getResponseBody().flush();
                    }
            } else {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(event(Map.of("content", "{"), null).getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                byte[] heartbeat = (": heartbeat " + "x".repeat(1024) + "\n\n").getBytes(StandardCharsets.UTF_8);
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                while (System.nanoTime() < end) {
                    exchange.getResponseBody().write(heartbeat); exchange.getResponseBody().flush();
                    try { Thread.sleep(40); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
                }
            }
        } catch (IOException cancelled) {
            if (holdOpen) disconnected.countDown(); else throw cancelled;
        } finally { exchange.close(); }
    }
    private void assertPrivateLogs() {
        assertThat(logs.list).noneMatch(event -> {
            String rendered = event.getFormattedMessage() + " "
                    + (event.getThrowableProxy() == null ? "" : ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(event.getThrowableProxy()));
            return rendered.contains("PRIVATE") || rendered.contains("🧠");
        });
        assertThat(logs.list.stream().filter(event -> event.getLoggerName().equals(DiningAiDiagnostics.class.getName())))
                .allSatisfy(event -> assertThat(event.getThrowableProxy()).isNull());
    }
}
