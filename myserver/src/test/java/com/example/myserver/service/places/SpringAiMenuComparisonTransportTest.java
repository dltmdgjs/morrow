package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonRequest;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Real Spring AI API serialization/SSE transport; synthetic data and a loopback-only provider, never a paid API. */
class SpringAiMenuComparisonTransportTest {
    private static final String MODEL = "loopback-configured-model";
    private static final String LEGACY_VALID = "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],\"focus\":\"INFORMATION\",\"rationaleId\":null}]}";
    private static final String VALID = "{\"selections\":[{\"selectionId\":\"M0_R_INFORMATION_LIMITED\"}]}";
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> requestBody = new AtomicReference<>(), requestPath = new AtomicReference<>();
    private final CountDownLatch disconnected = new CountDownLatch(1);
    private final Entry menu = new Entry("GOOGLE_PLACE_ID_DO_NOT_SEND", "own-menu", "Official synthetic meal", "1 portion",
            "https://menus.example.com/private-source", LocalDate.of(2026, 10, 4), LocalDate.of(2026, 10, 11),
            new BigDecimal("500"), null, new BigDecimal("30"), null, "KNOWN", null, false);
    private final String ref = OfficialMenuCatalog.comparisonRef(menu);
    private HttpServer server;
    private ExecutorService executor;
    private OpenAiApi api;
    private volatile int status = 200;
    private volatile boolean holdOpen;
    private volatile String responseBody;
    private final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logs = new ch.qos.logback.core.read.ListAppender<>();
    private ch.qos.logback.classic.Logger rootLogger;

    @BeforeEach void startLoopbackProvider() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::respond);
        server.start();
        responseBody = event(Map.of("role", "assistant", "content", VALID.substring(0, 24)), null)
                + event(Map.of("content", VALID.substring(24)), null)
                + event(Map.of(), "stop") + "data: [DONE]\n\n";
        // This fixed loopback URL is the only transport destination. The key is an inert test fixture.
        api = OpenAiApi.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiKey("loopback-fixture-not-a-credential").build();
        rootLogger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        logs.start(); rootLogger.addAppender(logs);
    }

    @AfterEach void stopLoopbackProvider() throws Exception {
        if (rootLogger != null) rootLogger.detachAppender(logs);
        logs.stop();
        if (server != null) server.stop(0);
        if (executor != null) { executor.shutdownNow(); executor.awaitTermination(1, TimeUnit.SECONDS); }
    }

    @Test void actualWireRequestIsStrictBoundedPrivateAndStopChunksProduceValidatedSelection() throws Exception {
        MenuComparisonInput input = input();
        String output = generator(Duration.ofSeconds(5)).generate(input);
        JsonNode expanded = json.readTree(output).path("selections").get(0);
        assertThat(fields(expanded)).containsExactlyInAnyOrder("optionId", "evidenceIds", "focus", "rationaleId");
        assertThat(expanded.path("optionId").asText()).isEqualTo("M0");
        assertThat(expanded.path("focus").asText()).isEqualTo("MENU_NAME");
        assertThat(expanded.path("evidenceIds")).extracting(JsonNode::asText).containsExactly("C_GOAL", "M0_NAME");
        assertThat(expanded.path("rationaleId").isNull()).isTrue();
        assertThat(requests.get()).isEqualTo(1);
        assertThat(requestPath.get()).isEqualTo("POST /v1/chat/completions");
        JsonNode body = json.readTree(requestBody.get());
        assertThat(body.path("model").asText()).isEqualTo(MODEL);
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("store").isBoolean()).isTrue();
        assertThat(body.path("store").asBoolean()).isFalse();
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(1600);
        assertThat(body.has("max_tokens")).isFalse();
        assertThat(body.hasNonNull("tools")).isFalse();
        assertThat(body.hasNonNull("tool_choice")).isFalse();
        assertThat(body.path("response_format").path("type").asText()).isEqualTo("json_schema");
        JsonNode schema = body.path("response_format").path("json_schema");
        assertThat(schema.path("strict").asBoolean()).isTrue();
        JsonNode constraints = schema.path("schema");
        assertThat(constraints).isEqualTo(json.readTree(generator(Duration.ofSeconds(5)).selectionSchema(input)));
        assertThat(constraints.at("/properties/selections/maxItems").asInt()).isEqualTo(3);
        assertThat(constraints.at("/properties/selections/items/properties/selectionId/enum")).extracting(JsonNode::asText)
                .containsExactly("M0_R_INFORMATION_LIMITED");
        assertThat(constraints.at("/properties/selections/items/required")).extracting(JsonNode::asText)
                .containsExactly("selectionId");
        assertThat(constraints.at("/properties/selections/items/properties").size()).isEqualTo(1);
        assertThat(constraints.at("/properties/selections/items/additionalProperties").asBoolean()).isFalse();
        assertThat(constraints.toString()).doesNotContain("GOOGLE_PLACE", "private-source", "Official synthetic meal", ref);
        JsonNode messages = body.path("messages");
        assertThat(messages.size()).isEqualTo(2);
        assertThat(messages.get(0).path("role").asText()).isEqualTo("system");
        assertThat(messages.get(1).path("role").asText()).isEqualTo("user");
        JsonNode payload = json.readTree(messages.get(1).path("content").asText());
        assertThat(fields(payload)).containsExactlyInAnyOrder("savedDailyCalorieGoal", "today", "recent", "menus", "evidence", "rationaleChoices");
        assertThat(payload.path("rationaleChoices").isArray()).isTrue();
        assertThat(payload.path("rationaleChoices").size()).isZero();
        assertThat(payload.path("today").path("calories").isNull()).isTrue();
        assertThat(payload.path("menus").get(0).path("carbohydrate").isNull()).isTrue();
        assertThat(payload.toString()).contains("Official synthetic meal")
                .doesNotContain("memberId", "email", "latestWeight", "goalWeight", "exercise", "latitude", "longitude",
                        "rating", "photo", "placeId", "GOOGLE_PLACE", "private-source", "comparisonRef", ref);
        MenuComparisonService validator = new MenuComparisonService(mock(OfficialMenuCatalog.class),
                mock(PersonalDiningContextService.class), mock(MenuComparisonGenerator.class), json, true);
        var validated = validator.validate(output, input, List.of(ref), Map.of(ref, menu));
        assertThat(validated).hasSize(1);
        assertThat(validated.get(0).explanation().type()).isEqualTo("INFORMATION_LIMITED");
    }

    @Test void validEmptyProviderSelectionKeepsOrdinaryDiscoveryWithoutFailureRepairOrSecondAttempt() throws Exception {
        responseBody = event(Map.of("content", "{\"selections\":[]}"), "stop") + "data: [DONE]\n\n";
        var result = service(generator(Duration.ofSeconds(5))).compare(1L, new MenuComparisonRequest(List.of(ref), 1));
        assertThat(result.status()).isEqualTo("NO_USEFUL_SELECTION");
        assertThat(result.inputMenuCount()).isEqualTo(1);
        assertThat(result.comparedMenuCount()).isZero();
        assertThat(result.rankings()).isEmpty();
        assertThat(requests.get()).isEqualTo(1);
        assertNoProviderBodyLogs();
    }

    @Test void groundedRelationshipTravelsOverRealLocalTransportAndRendersItsSpecificPlanConnection() throws Exception {
        var input = MenuComparisonService.input(List.of(ref), Map.of(ref, menu), MenuComparisonServiceTest.context(true, 3, "READY"));
        String selected = "{\"selections\":[{\"selectionId\":\"M0_R_CALORIE_PLAN_FIT\"}]}";
        responseBody = event(Map.of("role", "assistant", "content", selected), "stop") + "data: [DONE]\n\n";
        String output = generator(Duration.ofSeconds(5)).generate(input);
        var result = MenuComparisonService.validate(output, input, List.of(ref), Map.of(ref, menu), json).get(0);
        assertThat(result.explanation().type()).isEqualTo("CALORIE_PLAN_FIT");
        assertThat(result.explanation().summary()).contains("하루 목표 안에서").doesNotContain("kcal", "900", "500", "1400", "2000");
        assertThat(result.explanation().details()).singleElement().asString().contains("900 kcal", "500 kcal", "1400 kcal", "2000 kcal");
        assertThat(result.explanation().tradeoffs()).contains(
                "입력하지 않은 식사는 비교에 포함하지 않았어요. 남은 섭취 가능량이나 영양 충족 여부를 뜻하지는 않아요.");
        JsonNode body = json.readTree(requestBody.get());
        JsonNode choices = json.readTree(body.path("messages").get(1).path("content").asText()).path("rationaleChoices");
        assertThat(choices).hasSize(1);
        assertThat(choices.get(0).path("requiredEvidenceIds")).extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("C_TODAY", "C_GOAL", "M0_CALORIES");
        assertThat(body.at("/response_format/json_schema/schema/properties/selections/items/properties/selectionId/enum"))
                .extracting(JsonNode::asText).containsExactly("M0_R_CALORIE_PLAN_FIT");
        var restored = json.readTree(output).path("selections").get(0);
        assertThat(restored.path("optionId").asText()).isEqualTo("M0");
        assertThat(restored.path("focus").asText()).isEqualTo("CALORIES");
        assertThat(restored.path("evidenceIds")).extracting(JsonNode::asText)
                .containsExactly("C_TODAY", "C_GOAL", "M0_CALORIES");
        assertThat(requests.get()).isEqualTo(1);
        assertNoProviderBodyLogs();
    }

    @Test void legacyInputKeepsTheOriginalFourFieldProviderContractOverActualTransport() throws Exception {
        var source = input();
        var legacy = new MenuComparisonInput(source.savedDailyCalorieGoal(), source.today(), source.recent(), source.menus(), source.evidence());
        responseBody = event(Map.of("content", LEGACY_VALID), "stop") + "data: [DONE]\n\n";
        assertThat(generator(Duration.ofSeconds(5)).generate(legacy)).isEqualTo(LEGACY_VALID);
        var body = json.readTree(requestBody.get());
        var constraints = body.at("/response_format/json_schema/schema");
        assertThat(constraints.at("/properties/selections/items/required")).extracting(JsonNode::asText)
                .containsExactlyInAnyOrder("optionId", "evidenceIds", "focus", "rationaleId");
        assertThat(constraints.at("/properties/selections/items/properties/optionId/enum")).extracting(JsonNode::asText).containsExactly("M0");
        assertThat(constraints.at("/properties/selections/items/properties/evidenceIds/items/enum")).extracting(JsonNode::asText)
                .containsExactlyInAnyOrderElementsOf(legacy.evidence().stream().map(MenuComparisonInput.Evidence::id).toList());
        assertThat(body.path("messages").get(0).path("content").asText()).isEqualTo(SpringAiMenuComparisonGenerator.LEGACY_SYSTEM);
        assertThat(json.readTree(body.path("messages").get(1).path("content").asText()).has("rationaleChoices")).isFalse();
        assertThat(MenuComparisonService.validate(LEGACY_VALID, legacy, List.of(ref), Map.of(ref, menu), json)).hasSize(1);
        assertThat(requests.get()).isEqualTo(1);
        assertNoProviderBodyLogs();
    }

    @Test void refusalEvenAlongsideValidContentLengthAndMalformedSseFailClosedWithoutTextLeakOrRetry() throws Exception {
        List<String> invalid = List.of(
                event(Map.of("role", "assistant", "refusal", "PRIVATE_PROVIDER_REFUSAL"), "stop") + "data: [DONE]\n\n",
                event(Map.of("role", "assistant", "content", VALID, "refusal", "PRIVATE_PROVIDER_REFUSAL"), "stop") + "data: [DONE]\n\n",
                event(Map.of("role", "assistant", "content", VALID), "length") + "data: [DONE]\n\n",
                "data: {malformed-PRIVATE_PROVIDER_BODY}\n\ndata: [DONE]\n\n",
                event(Map.of("role", "assistant", "content", "not-json-PRIVATE_MODEL_TEXT"), "stop") + "data: [DONE]\n\n");
        for (String fixture : invalid) {
            responseBody = fixture;
            int before = requests.get();
            var result = service(generator(Duration.ofSeconds(5))).compare(1L, new MenuComparisonRequest(List.of(ref), 1));
            assertThat(result.status()).as(fixture).isEqualTo("UNAVAILABLE");
            assertThat(result.rankings()).isEmpty();
            assertThat(result.toString()).doesNotContain("PRIVATE");
            assertThat(requests.get()).isEqualTo(before + 1);
            assertNoProviderBodyLogs();
        }
    }

    @Test void actualHttp429IsAttemptedOnceAndExposesOnlyGenericFailure() {
        status = 429;
        responseBody = "{\"error\":{\"message\":\"PRIVATE_RATE_LIMIT_BODY\",\"type\":\"rate_limit\"}}";
        assertThatThrownBy(() -> generator(Duration.ofSeconds(5)).generate(input()))
                .isInstanceOf(IllegalStateException.class).hasMessage("Menu comparison unavailable").hasNoCause();
        assertThat(requests.get()).isEqualTo(1);
        assertNoProviderBodyLogs();
    }

    @Test void oversizedSseResponseFailsClosedAndDoesNotLogProviderBytes() {
        responseBody = "data: " + "PRIVATE_MODEL_TEXT".repeat(18000) + "\n\n";
        assertThatThrownBy(() -> generator(Duration.ofSeconds(5)).generate(input()))
                .hasMessage("Menu comparison unavailable").hasNoCause();
        assertThat(requests.get()).isEqualTo(1); assertNoProviderBodyLogs();
    }

    @Test void absoluteOneSecondDeadlineCancelsActiveLoopbackStreamWithoutAnotherRequest() throws Exception {
        holdOpen = true;
        long started = System.nanoTime();
        assertThatThrownBy(() -> generator(Duration.ofSeconds(1)).generate(input()))
                .hasMessage("Menu comparison unavailable").hasNoCause();
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
        assertThat(elapsed).isBetween(Duration.ofMillis(700), Duration.ofSeconds(4));
        assertThat(requests.get()).isEqualTo(1);
        // The server continues sending heartbeat bytes: closure must come from cancellation, not EOF/teardown.
        assertThat(disconnected.await(3, TimeUnit.SECONDS)).as("loopback response socket closes on stream cancellation").isTrue();
        assertThat(requests.get()).isEqualTo(1);
    }

    private SpringAiMenuComparisonGenerator generator(Duration timeout) {
        ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
        when(apis.getIfAvailable()).thenReturn(api);
        return new SpringAiMenuComparisonGenerator(apis, json, MODEL, timeout, 1600);
    }

    private MenuComparisonService service(MenuComparisonGenerator generator) {
        OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
        PersonalDiningContextService contexts = mock(PersonalDiningContextService.class);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, menu));
        when(contexts.create(1L)).thenReturn(MenuComparisonServiceTest.context(false, 2, "READY"));
        return new MenuComparisonService(catalog, contexts, generator, json, true);
    }

    private MenuComparisonInput input() {
        return MenuComparisonService.input(List.of(ref), Map.of(ref, menu), MenuComparisonServiceTest.context(false, 2, "READY"));
    }

    private String event(Map<String, String> delta, String finish) throws IOException {
        ObjectNode choice = json.createObjectNode();
        choice.put("index", 0); choice.set("delta", json.valueToTree(delta));
        if (finish == null) choice.putNull("finish_reason"); else choice.put("finish_reason", finish);
        ObjectNode chunk = json.createObjectNode();
        chunk.put("id", "loopback-completion"); chunk.put("object", "chat.completion.chunk");
        chunk.put("created", 1); chunk.put("model", MODEL); chunk.putArray("choices").add(choice);
        return "data: " + json.writeValueAsString(chunk) + "\n\n";
    }

    private void respond(HttpExchange exchange) throws IOException {
        requests.incrementAndGet();
        requestPath.set(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
        requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        exchange.getResponseHeaders().set("Content-Type", status == 200 ? "text/event-stream; charset=UTF-8" : "application/json");
        try {
            if (!holdOpen) {
                byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
            } else {
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write(event(Map.of("role", "assistant", "content", "{"), null).getBytes(StandardCharsets.UTF_8));
                exchange.getResponseBody().flush();
                byte[] heartbeat = (": heartbeat " + "x".repeat(1024) + "\n\n").getBytes(StandardCharsets.UTF_8);
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                while (System.nanoTime() < deadline) {
                    exchange.getResponseBody().write(heartbeat); exchange.getResponseBody().flush();
                    try { Thread.sleep(40); }
                    catch (InterruptedException stopped) { Thread.currentThread().interrupt(); break; }
                }
            }
        } catch (IOException cancelled) {
            if (holdOpen) disconnected.countDown(); else throw cancelled;
        } finally { exchange.close(); }
    }

    private static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>(); node.fieldNames().forEachRemaining(names::add); return names;
    }
    private void assertNoProviderBodyLogs() {
        assertThat(logs.list).noneMatch(event -> (event.getFormattedMessage() + " "
                + (event.getThrowableProxy() == null ? "" : ch.qos.logback.classic.spi.ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .contains("PRIVATE"));
    }
}
