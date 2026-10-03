package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiScopeClassifierTest {
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OpenAiChatModel> models = mock(ObjectProvider.class);
    private final SpringAiScopeClassifier classifier = new SpringAiScopeClassifier(models, new ObjectMapper(), "gpt-5.4-mini", 128);

    @AfterEach void clearTransaction() { TransactionSynchronizationManager.clear(); }

    @Test
    void keylessModeAndTransactionCannotCallProvider() {
        assertThat(classifier.classify(input())).isEqualTo(StructuredScopeClassifier.Classification.unavailable(0));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        clearInvocations(models);
        assertThat(classifier.classify(input()).providerCalls()).isZero();
        verifyNoInteractions(models);
    }

    @Test
    void exactlyOneStrictStructuredCallWithNoToolsOrRawHistory() {
        OpenAiChatModel existing = mock(OpenAiChatModel.class);
        OpenAiChatModel.Builder builder = mock(OpenAiChatModel.Builder.class);
        OpenAiChatModel isolated = mock(OpenAiChatModel.class);
        when(models.getIfAvailable()).thenReturn(existing);
        when(existing.mutate()).thenReturn(builder);
        when(builder.defaultOptions(any())).thenReturn(builder);
        when(builder.retryTemplate(any())).thenReturn(builder);
        AtomicReference<ObservationRegistry> observations = new AtomicReference<>();
        when(builder.observationRegistry(any())).thenAnswer(invocation -> {
            observations.set(invocation.getArgument(0));
            return builder;
        });
        when(builder.build()).thenReturn(isolated);
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> Observation.createNotStarted("chat.model",
                () -> ChatModelObservationContext.builder().provider("openai").prompt(invocation.getArgument(0)).build(),
                observations.get()).observe(() -> new ChatResponse(List.of(
                new Generation(new AssistantMessage("{\"scope\":\"HEALTH_GENERAL\"}"))))));

        var result = classifier.classify(input());

        assertThat(result).isEqualTo(new StructuredScopeClassifier.Classification(ChatScope.HEALTH_GENERAL, 1, true));
        var options = org.mockito.ArgumentCaptor.forClass(OpenAiChatOptions.class);
        verify(builder).defaultOptions(options.capture());
        assertThat(options.getValue().getResponseFormat().getType()).isEqualTo(ResponseFormat.Type.JSON_SCHEMA);
        assertThat(options.getValue().getResponseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(options.getValue().getMaxCompletionTokens()).isEqualTo(128);
        assertThat(options.getValue().getInternalToolExecutionEnabled()).isFalse();
        assertThat(options.getValue().getToolChoice()).isNull();
        assertThat(options.getValue().getToolCallbacks()).isEmpty();
        assertThat(options.getValue().getToolCallbacks()).isEmpty();
        var prompt = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(isolated, times(1)).call(prompt.capture());
        assertThat(prompt.getValue().getInstructions()).hasSize(2);
        assertThat(prompt.getValue().getInstructions().get(0).getText()).contains("Do not solve", "Do not produce health advice", "OUT_OF_SCOPE");
        assertThat(prompt.getValue().getInstructions().get(1).getText()).contains("previousUserScopesMostRecentFirst", "이것부터");
        var retry = org.mockito.ArgumentCaptor.forClass(RetryTemplate.class);
        verify(builder).retryTemplate(retry.capture());
        AtomicInteger attempts = new AtomicInteger();
        assertThatThrownBy(() -> retry.getValue().execute(context -> { attempts.incrementAndGet(); throw new IllegalStateException("fixture"); }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(attempts).hasValue(1);
        verify(existing, never()).call(any(Prompt.class));
    }

    @Test
    void beanResolutionAndModelSetupFailureHaveZeroDispatchAttempts() {
        when(models.getIfAvailable()).thenThrow(new IllegalStateException("private configuration"));
        assertThat(classifier.classify(input())).isEqualTo(StructuredScopeClassifier.Classification.unavailable(0));
        OpenAiChatModel existing = mock(OpenAiChatModel.class);
        doReturn(existing).when(models).getIfAvailable();
        when(existing.mutate()).thenThrow(new IllegalStateException("model setup failure"));
        assertThat(classifier.classify(input())).isEqualTo(StructuredScopeClassifier.Classification.unavailable(0));
        verify(existing, never()).call(any(Prompt.class));
    }

    @Test
    void observedProviderFailureCountsOnceAndFailsClosed() {
        OpenAiChatModel existing = mock(OpenAiChatModel.class);
        OpenAiChatModel.Builder builder = mock(OpenAiChatModel.Builder.class, RETURNS_SELF);
        OpenAiChatModel isolated = mock(OpenAiChatModel.class);
        when(models.getIfAvailable()).thenReturn(existing);
        when(existing.mutate()).thenReturn(builder);
        AtomicReference<ObservationRegistry> observations = new AtomicReference<>();
        when(builder.observationRegistry(any())).thenAnswer(invocation -> {
            observations.set(invocation.getArgument(0)); return builder;
        });
        when(builder.build()).thenReturn(isolated);
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> Observation.createNotStarted("chat.model",
                () -> ChatModelObservationContext.builder().provider("openai").prompt(invocation.getArgument(0)).build(),
                observations.get()).observe(() -> { throw new IllegalStateException("private provider error"); }));
        assertThat(classifier.classify(input())).isEqualTo(StructuredScopeClassifier.Classification.unavailable(1));
        verify(isolated, times(1)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HEALTH_GENERAL", "{\"scope\":\"HEALTH_GENERAL\",\"answer\":\"150분\"}",
            "{\"scope\":null}", "[]", "{\"scope\":\"GENERAL\"}", "{\"scope\":\"OUT_OF_SCOPE\"} trailing",
            "{\"scope\":\"OUT_OF_SCOPE\",\"scope\":\"HEALTH_GENERAL\"}"})
    void rejectsMalformedExtraFieldsAndNonEnums(String json) {
        assertThatThrownBy(() -> classifier.parse(json)).isInstanceOf(Exception.class);
    }

    @Test
    void explicitUncertainScopeIsValidButNeverAuthorizesMainChat() throws Exception {
        assertThat(classifier.parse("{\"scope\":\"UNCERTAIN\"}")).isEqualTo(ChatScope.UNCERTAIN);
        assertThat(new ScopeDecision(ChatScope.UNCERTAIN, ScopeDecision.Source.CLASSIFIER,
                ScopeDecision.ReasonCode.CLASSIFIED, 1, 0, 0).shortCircuit()).isTrue();
    }

    private static ScopeClassifierInput input() { return new ScopeClassifierInput("이것부터 시작해도 돼?", List.of(ChatScope.HEALTH_GENERAL)); }
}
