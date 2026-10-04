package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiMenuComparisonGeneratorTest {
    private final OpenAiApi existing = mock(OpenAiApi.class), bounded = mock(OpenAiApi.class);
    private final OpenAiApi.Builder builder = mock(OpenAiApi.Builder.class);
    private final ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private SpringAiMenuComparisonGenerator generator;

    @BeforeEach void setup() {
        when(apis.getIfAvailable()).thenReturn(existing); when(existing.mutate()).thenReturn(builder);
        when(builder.webClientBuilder(any())).thenReturn(builder); when(builder.build()).thenReturn(bounded);
        generator = new SpringAiMenuComparisonGenerator(apis, json, "existing-configured-model", Duration.ofSeconds(1), 1600);
    }

    @Test void oneStructuredRequestUsesConfiguredModelAndNoToolsStorageOrFreeText() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", null, "stop")));
        assertThat(generator.generate(input())).isEqualTo("{\"selections\":[]}");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(request.capture());
        assertThat(request.getValue().model()).isEqualTo("existing-configured-model");
        assertThat(request.getValue().store()).isFalse(); assertThat(request.getValue().tools()).isNull();
        assertThat(request.getValue().maxCompletionTokens()).isEqualTo(1600);
        assertThat(request.getValue().responseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(request.getValue().messages()).hasSize(2);
        assertThat(request.getValue().messages().get(0).content()).contains("No tools", "NOT zero intake", "Do not use fixed");
        assertThat(request.getValue().messages().get(0).content()).contains("NAME_ONLY", "MUST use MENU_NAME", "do not assert");
        assertThat(request.getValue().messages().get(0).content()).contains("user-confirmed names", "NOT proof", "catalog approval");
        assertThat(json.readTree(SpringAiMenuComparisonGenerator.SCHEMA).path("additionalProperties").asBoolean()).isFalse();
        assertThat(json.readTree(SpringAiMenuComparisonGenerator.SCHEMA).at("/properties/selections/items/properties/focus/enum").toString())
                .contains("MENU_NAME");
    }

    @Test void timeoutCancelsPendingStreamAndDoesNotRetry() {
        AtomicBoolean cancelled = new AtomicBoolean();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.<OpenAiApi.ChatCompletionChunk>never().doOnCancel(() -> cancelled.set(true)));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        assertThat(cancelled).isTrue(); verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void providerFailureMissingApiAndOversizedOutputFailWithoutProviderBodyLeak() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.error(new IllegalStateException("SECRET_BODY")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable").hasNoCause();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("x".repeat(12001), null, "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        when(apis.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
    }

    @Test void refusalCannotBePublishedEvenAlongsideOtherwiseValidJson() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", "provider refusal", "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable").hasNoCause();
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void missingOrNonStopCompletionAndMultipleChoicesFailClosed() throws Exception {
        for (String finish : new String[]{null, "length", "content_filter", "tool_calls"}) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", null, finish)));
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        }
        var multiple = json.readValue("{\"choices\":[{\"index\":0,\"delta\":{}},{\"index\":1,\"delta\":{}}]}", OpenAiApi.ChatCompletionChunk.class);
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(multiple));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
    }

    @Test void invalidDeadlineAndTokenBoundsFailAtStartup() {
        assertThatThrownBy(() -> new SpringAiMenuComparisonGenerator(apis, json, "fixture", Duration.ofSeconds(21), 1600)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SpringAiMenuComparisonGenerator(apis, json, "fixture", Duration.ofSeconds(1), 4000)).isInstanceOf(IllegalArgumentException.class);
    }

    private OpenAiApi.ChatCompletionChunk chunk(String text, String refusal, String finish) throws Exception {
        var root = json.createObjectNode(); var choice = root.putArray("choices").addObject().put("index", 0);
        if (finish != null) choice.put("finish_reason", finish);
        var delta = choice.putObject("delta").put("role", "assistant").put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return json.treeToValue(root, OpenAiApi.ChatCompletionChunk.class);
    }
    private static MenuComparisonInput input() { return new MenuComparisonInput(2000,
            new MenuComparisonInput.RecordSummary(false, 0, null, null, null, null),
            new MenuComparisonInput.RecentSummary(7, 0, null, null, null, null), List.of(), List.of()); }
}
