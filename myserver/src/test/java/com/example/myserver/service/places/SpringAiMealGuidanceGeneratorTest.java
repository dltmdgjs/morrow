package com.example.myserver.service.places;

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
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiMealGuidanceGeneratorTest {
    private final OpenAiApi existing = mock(OpenAiApi.class), bounded = mock(OpenAiApi.class);
    private final OpenAiApi.Builder builder = mock(OpenAiApi.Builder.class);
    private final ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private SpringAiMealGuidanceGenerator generator;

    @BeforeEach void setup() {
        when(apis.getIfAvailable()).thenReturn(existing); when(existing.mutate()).thenReturn(builder);
        when(builder.webClientBuilder(any())).thenReturn(builder); when(builder.build()).thenReturn(bounded);
        generator = new SpringAiMealGuidanceGenerator(apis, json, "existing-configured-model", Duration.ofSeconds(1), 1000);
    }

    @Test void privateClosedSchemaRequestPreservesConfiguredModelAndDisablesToolsStorage() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, "stop")));
        assertThat(generator.generate(input())).isEqualTo("{\"directions\":[]}");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded).chatCompletionStream(request.capture());
        var sent = request.getValue();
        assertThat(sent.model()).isEqualTo("existing-configured-model");
        assertThat(sent.store()).isFalse(); assertThat(sent.tools()).isNull();
        assertThat(sent.maxCompletionTokens()).isEqualTo(1000);
        assertThat(sent.responseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(sent.messages()).hasSize(2);
        assertThat(sent.messages().get(0).content()).contains("No tools", "NOT zero intake", "Never use fixed", "vegetable/fiber", "No restaurant/menu facts");
        var schema = json.readTree(SpringAiMealGuidanceGenerator.SCHEMA);
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.at("/properties/directions/maxItems").asInt()).isEqualTo(2);
        assertThat(schema.at("/properties/directions/items/properties/directionId/enum").size()).isEqualTo(4);
    }

    @Test void timeoutCancelsOnceAndDoesNotRetry() {
        AtomicBoolean cancelled = new AtomicBoolean();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.<OpenAiApi.ChatCompletionChunk>never().doOnCancel(() -> cancelled.set(true)));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause();
        assertThat(cancelled).isTrue(); verify(bounded).chatCompletionStream(any());
    }

    @Test void providerErrorsRefusalIncompleteOutputAndOversizeExposeNoBodyOrCause() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.error(new IllegalStateException("PRIVATE_BODY")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause();
        for (String finish : new String[]{null, "length", "content_filter", "tool_calls"}) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, finish)));
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause();
        }
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", "PRIVATE_REFUSAL", "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("x".repeat(4097), null, "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable");
        when(apis.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable");
    }

    @Test void neverCallsProviderInsideActiveDatabaseTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Provider call inside transaction");
            verifyNoInteractions(apis, bounded);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test void strictFiveSecondMaximumAndTokenBoundsAreEnforcedAtStartup() {
        for (Duration timeout : List.of(Duration.ZERO, Duration.ofMillis(999), Duration.ofMillis(5001)))
            assertThatThrownBy(() -> new SpringAiMealGuidanceGenerator(apis, json, "fixture", timeout, 1000))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SpringAiMealGuidanceGenerator(apis, json, "fixture", Duration.ofSeconds(5), 1601))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private OpenAiApi.ChatCompletionChunk chunk(String text, String refusal, String finish) throws Exception {
        var root = json.createObjectNode(); var choice = root.putArray("choices").addObject().put("index", 0);
        if (finish != null) choice.put("finish_reason", finish);
        var delta = choice.putObject("delta").put("role", "assistant").put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return json.treeToValue(root, OpenAiApi.ChatCompletionChunk.class);
    }
    static MealGuidanceInput input() {
        return new MealGuidanceInput(2000,
                new MealGuidanceInput.Today(false, 0, null, null, null, null, true, 30L),
                new MealGuidanceInput.Recent(7, 0, null, null, null, null, 1, 30), "LOSE",
                List.of(new MealGuidanceInput.Evidence("SAVED_GOAL", "Saved daily calorie goal: 2000"),
                        new MealGuidanceInput.Evidence("TODAY_EXERCISE", "Recorded exercise: 30 minutes")));
    }
}
