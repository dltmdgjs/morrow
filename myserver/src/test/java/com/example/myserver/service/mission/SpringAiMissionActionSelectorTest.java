package com.example.myserver.service.mission;

import com.example.myserver.dto.ai.AiHealthContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;

import static com.example.myserver.service.mission.MissionPolicyFixtures.TODAY;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiMissionActionSelectorTest {
    private static final String VALID = "{\"selectedActionCodes\":[\"COMFORTABLE_WALK\",\"BALANCED_MEAL\"]}";
    private final OpenAiApi existing = mock(OpenAiApi.class), bounded = mock(OpenAiApi.class);
    private final OpenAiApi.Builder builder = mock(OpenAiApi.Builder.class);
    private final ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private final PersonalizedMissionPolicy policy = new PersonalizedMissionPolicy();
    private SpringAiMissionActionSelector selector;
    private MissionActionPlanningContext context;

    @BeforeEach void setup() {
        when(apis.getIfAvailable()).thenReturn(existing);
        when(existing.mutate()).thenReturn(builder);
        when(builder.webClientBuilder(any())).thenReturn(builder);
        when(builder.build()).thenReturn(bounded);
        selector = new SpringAiMissionActionSelector(apis, json, "configured-mission-model", Duration.ofSeconds(1), 1600);
        context = policy.create(MissionPolicyFixtures.snapshot().build(), TODAY, List.of("COMFORTABLE_WALK"));
    }

    @Test void oneStrictStreamingRequestUsesConfiguredModelWithoutToolsOrStorage() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(VALID, null, "stop")));
        assertThat(selector.select(context)).containsExactly("COMFORTABLE_WALK", "BALANCED_MEAL");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(request.capture());
        var actual = request.getValue();
        assertThat(actual.model()).isEqualTo("configured-mission-model");
        assertThat(actual.stream()).isTrue();
        assertThat(actual.store()).isFalse();
        assertThat(actual.tools()).isNull();
        assertThat(actual.maxCompletionTokens()).isEqualTo(1600);
        assertThat(actual.responseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(actual.messages()).hasSize(2);
        assertThat(actual.messages().get(0).content()).contains("untrusted DATA", "No tools", "NOT zero real activity", "Gender alone", "Never create or edit");
        assertThat(actual.messages().get(1).content()).contains("eligibleActions", "recentActionCodes", "COMFORTABLE_WALK");
        assertThat(json.readTree(SpringAiMissionActionSelector.SCHEMA).path("additionalProperties").asBoolean()).isFalse();
        verify(builder).webClientBuilder(any());
        verify(existing, never()).chatCompletionStream(any());
    }

    @Test void fragmentedContentIsCollectedOnlyUntilTheSingleStop() throws Exception {
        int split = VALID.length() / 2;
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(VALID.substring(0, split), null, null),
                chunk(VALID.substring(split), null, "stop")));
        assertThat(selector.select(context)).containsExactly("COMFORTABLE_WALK", "BALANCED_MEAL");
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void parserRejectsUnknownPropertiesDuplicateJsonKeysAndTrailingTokens() {
        for (String body : List.of("{\"selectedActionCodes\":[],\"title\":\"invented\"}",
                "{\"selectedActionCodes\":[],\"selectedActionCodes\":[]}",
                "{\"selectedActionCodes\":[]} {\"selectedActionCodes\":[]}")) {
            assertThatThrownBy(() -> selector.parse(body)).isInstanceOf(Exception.class);
        }
    }

    @Test void parserRejectsNullMissingInvalidAndOversizedSelections() {
        for (String body : List.of("null", "{}", "{\"selectedActionCodes\":null}", "{\"selectedActionCodes\":[null]}",
                "{\"selectedActionCodes\":[\" \" ]}", "{\"selectedActionCodes\":[\"A\",\"B\",\"C\",\"D\"]}",
                "{\"selectedActionCodes\":[\"" + "A".repeat(65) + "\"]}", "x".repeat(2001))) {
            assertThatThrownBy(() -> selector.parse(body)).isInstanceOf(Exception.class);
        }
        assertThatThrownBy(() -> selector.parse(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> selector.parse(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void unknownAndDuplicateActionValuesAreRejectedByTheAuthoritativePolicy() throws Exception {
        var unknown = selector.parse("{\"selectedActionCodes\":[\"UNKNOWN\",\"BALANCED_MEAL\"]}");
        var duplicate = selector.parse("{\"selectedActionCodes\":[\"COMFORTABLE_WALK\",\"COMFORTABLE_WALK\"]}");
        assertThatThrownBy(() -> policy.resolve(context, unknown)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.resolve(context, duplicate)).isInstanceOf(IllegalArgumentException.class);
        assertThat(selector.parse("{\"selectedActionCodes\":[]}")).isEmpty();
    }

    @Test void refusalAndToolCallsCannotPublishOtherwiseValidJson() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(VALID, "SECRET_REFUSAL", "stop")));
        assertUnavailable();
        var tool = json.readValue("{\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"delta\":{\"content\":\"{}\","
                + "\"tool_calls\":[{\"index\":0,\"id\":\"secret-id\",\"type\":\"function\",\"function\":{\"name\":\"SECRET_TOOL\",\"arguments\":\"{}\"}}]}}]}",
                OpenAiApi.ChatCompletionChunk.class);
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(tool));
        assertUnavailable();
    }

    @Test void incompleteEmptyAndNonStopStreamsFailClosed() throws Exception {
        for (String finish : new String[]{null, "length", "content_filter", "tool_calls"}) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(VALID, null, finish)));
            assertUnavailable();
        }
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.empty());
        assertUnavailable();
    }

    @Test void multipleEmptyWrongIndexAndPostStopChoicesFailClosed() throws Exception {
        for (String body : List.of("{\"choices\":[]}",
                "{\"choices\":[{\"index\":0,\"delta\":{}},{\"index\":1,\"delta\":{}}]}",
                "{\"choices\":[{\"index\":1,\"delta\":{},\"finish_reason\":\"stop\"}]}",
                "{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}")) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(json.readValue(body, OpenAiApi.ChatCompletionChunk.class)));
            assertUnavailable();
        }
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(VALID, null, "stop"), chunk("SECRET_EXTRA", null, null)));
        assertUnavailable();
    }

    @Test void providerErrorsInvalidJsonAndOversizedOutputHaveNoProviderOrHealthBodyLeak() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.error(new IllegalStateException("SECRET_PROVIDER_BODY")));
        assertUnavailable();
        for (String text : List.of("SECRET_NOT_JSON", "x".repeat(2001), "{\"selectedActionCodes\":null}")) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(text, null, "stop")));
            assertUnavailable();
        }
    }

    @Test void timeoutCancelsThePendingStreamAndMakesExactlyOneProviderCall() {
        var cancelled = new AtomicBoolean();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.<OpenAiApi.ChatCompletionChunk>never().doOnCancel(() -> cancelled.set(true)));
        assertUnavailable();
        assertThat(cancelled).isTrue();
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void missingProviderAndOversizedInputNeverStartANetworkStream() {
        when(apis.getIfAvailable()).thenReturn(null);
        assertUnavailable();
        when(apis.getIfAvailable()).thenReturn(existing);
        var h = context.health();
        var largeHealth = new AiHealthContext(h.profile(), h.currentPeriod(), h.previousPeriod(), h.comparison(), h.dailyTrend(),
                new AiHealthContext.MealPattern(0, 0, 0, 0, List.of(new AiHealthContext.FoodFrequency("x".repeat(131073), 1))), h.exercisePattern());
        var large = new MissionActionPlanningContext(TODAY, largeHealth, context.basicActions(), context.eligibleActions(),
                context.recentActionCodes(), context.personalCount(), context.latestKnownWeight());
        assertThatThrownBy(() -> selector.select(large)).hasMessage("Mission selection unavailable").hasNoCause();
        verify(bounded, never()).chatCompletionStream(any());
    }

    @Test void providerSelectionRejectsAnActiveDatabaseTransactionBeforeReadingProvider() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> selector.select(context)).hasMessage("Provider inside transaction");
            verifyNoInteractions(apis, bounded, existing);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void invalidConfigurationFailsBeforeAnyProviderCall() {
        for (String model : new String[]{null, "", " "}) {
            assertThatThrownBy(() -> new SpringAiMissionActionSelector(apis, json, model, Duration.ofSeconds(1), 1600))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (Duration timeout : new Duration[]{null, Duration.ofMillis(999), Duration.ofSeconds(21)}) {
            assertThatThrownBy(() -> new SpringAiMissionActionSelector(apis, json, "fixture", timeout, 1600))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (int tokens : new int[]{511, 2401}) {
            assertThatThrownBy(() -> new SpringAiMissionActionSelector(apis, json, "fixture", Duration.ofSeconds(1), tokens))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(apis, bounded, existing);
    }

    private void assertUnavailable() {
        assertThatThrownBy(() -> selector.select(context)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Mission selection unavailable").hasNoCause();
    }
    private OpenAiApi.ChatCompletionChunk chunk(String text, String refusal, String finish) throws Exception {
        var root = json.createObjectNode();
        var choice = root.putArray("choices").addObject().put("index", 0);
        if (finish != null) choice.put("finish_reason", finish);
        var delta = choice.putObject("delta").put("role", "assistant").put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return json.treeToValue(root, OpenAiApi.ChatCompletionChunk.class);
    }
}
