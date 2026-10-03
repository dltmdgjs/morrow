package com.example.myserver.service;

import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.exception.AiFeedbackGenerationException;
import com.example.myserver.exception.AiProviderUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class SpringAiFeedbackGeneratorTest {
    @Test void parsesValidStructuredResponse() {
        var result = generator().parse("""
                {"summary":" 종합 ","weightFeedback":"체중","nutritionFeedback":"식단",
                 "exerciseFeedback":"운동","dataQualityMessage":"안내"}
                """);
        assertThat(result).isEqualTo(new AiFeedbackResponse("종합", "체중", "식단", "운동", "안내"));
    }

    @Test void malformedJsonIsGenerationFailure() {
        assertThatThrownBy(() -> generator().parse("not-json"))
                .isInstanceOf(AiFeedbackGenerationException.class);
    }

    @Test void missingRequiredFieldIsGenerationFailure() {
        assertThatThrownBy(() -> generator().parse("""
                {"summary":"종합","weightFeedback":"체중","nutritionFeedback":"식단",
                 "exerciseFeedback":"운동"}
                """))
                .isInstanceOf(AiFeedbackGenerationException.class);
    }

    @Test void blankResponseIsGenerationFailure() {
        assertThatThrownBy(() -> generator().parse("  "))
                .isInstanceOf(AiFeedbackGenerationException.class);
    }

    @Test void unavailableChatClientIsServiceUnavailable() {
        ObjectProvider<ChatClient.Builder> provider = provider();
        when(provider.getIfAvailable()).thenReturn(null);
        var generator = new SpringAiFeedbackGenerator(provider,
                new ByteArrayResource("system".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> generator.generate("context"))
                .isInstanceOf(AiProviderUnavailableException.class);
    }

    @Test void providerFailureIsServiceUnavailable() {
        ObjectProvider<ChatClient.Builder> provider = provider();
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec response = mock(ChatClient.CallResponseSpec.class);
        when(provider.getIfAvailable()).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.call()).thenReturn(response);
        when(response.content()).thenThrow(new RuntimeException("timeout"));

        var generator = new SpringAiFeedbackGenerator(provider,
                new ByteArrayResource("system".getBytes(StandardCharsets.UTF_8)));

        assertThatThrownBy(() -> generator.generate("context"))
                .isInstanceOf(AiProviderUnavailableException.class)
                .hasMessageContaining("AI 제공자");
    }

    @Test void formatInstructionsStayInSystemMessageAndContextIsDelimitedAsData() {
        ObjectProvider<ChatClient.Builder> provider = provider();
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec response = mock(ChatClient.CallResponseSpec.class);
        when(provider.getIfAvailable()).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.call()).thenReturn(response);
        when(response.content()).thenReturn("""
                {"summary":"종합","weightFeedback":"체중","nutritionFeedback":"식단",
                 "exerciseFeedback":"운동","dataQualityMessage":"안내"}
                """);

        new SpringAiFeedbackGenerator(provider,
                new ByteArrayResource("system policy".getBytes(StandardCharsets.UTF_8)))
                .generate("health context");

        var system = org.mockito.ArgumentCaptor.forClass(String.class);
        var user = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(request).system(system.capture());
        verify(request).user(user.capture());
        assertThat(system.getValue()).contains("system policy", "구조화 출력 형식", "summary");
        assertThat(user.getValue()).startsWith("[분석 데이터 시작]")
                .contains("health context")
                .endsWith("[분석 데이터 끝]")
                .doesNotContain("구조화 출력 형식");
    }

    private static SpringAiFeedbackGenerator generator() {
        return new SpringAiFeedbackGenerator(provider(),
                new ByteArrayResource("system".getBytes(StandardCharsets.UTF_8)));
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ChatClient.Builder> provider() {
        return mock(ObjectProvider.class);
    }
}
