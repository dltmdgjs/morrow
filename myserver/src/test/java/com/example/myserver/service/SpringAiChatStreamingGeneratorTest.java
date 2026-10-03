package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SpringAiChatStreamingGeneratorTest {
    @Test
    void delegatesTheSharedPromptAndReturnsIncrementalContent() {
        ObjectProvider<ChatClient.Builder> builders = provider();
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.StreamResponseSpec response = mock(ChatClient.StreamResponseSpec.class);
        AiChatToolCallbackFactory toolCallbacks = mock(AiChatToolCallbackFactory.class);
        List<ToolCallback> memberTools = List.of(mock(ToolCallback.class));
        List<ChatMessageContext> history = List.of(
                new ChatMessageContext(ChatMessageRole.USER, "질문"));
        when(builders.getIfAvailable()).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(request);
        when(request.system(org.mockito.ArgumentMatchers.anyString())).thenReturn(request);
        when(request.messages(org.mockito.ArgumentMatchers.anyList())).thenReturn(request);
        when(request.toolCallbacks(memberTools)).thenReturn(request);
        when(request.stream()).thenReturn(response);
        when(response.content()).thenReturn(Flux.just("첫", " 번째"));
        when(toolCallbacks.create(41L)).thenReturn(memberTools);

        Flux<String> stream = generator(builders, toolCallbacks)
                .stream(41L, "context", history);
        verifyNoInteractions(toolCallbacks);

        List<String> deltas = stream
                .collectList()
                .block();

        assertThat(deltas).containsExactly("첫", " 번째");
        verify(toolCallbacks).create(41L);
        verify(request).toolCallbacks(memberTools);
    }

    @Test
    void reactiveProviderFailureMapsToChatProviderUnavailable() {
        ObjectProvider<ChatClient.Builder> builders = provider();
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.StreamResponseSpec response = mock(ChatClient.StreamResponseSpec.class);
        when(builders.getIfAvailable()).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(request);
        when(request.system(org.mockito.ArgumentMatchers.anyString())).thenReturn(request);
        when(request.messages(org.mockito.ArgumentMatchers.anyList())).thenReturn(request);
        when(request.toolCallbacks(anyList())).thenReturn(request);
        when(request.stream()).thenReturn(response);
        when(response.content()).thenReturn(Flux.error(new IllegalStateException("provider")));

        assertThatThrownBy(() -> generator(builders)
                .stream(7L, "context", List.of())
                .blockLast())
                .isInstanceOf(AiChatProviderUnavailableException.class);
    }

    @Test
    void missingKeylessChatClientFailsWhenTheColdStreamIsSubscribed() {
        ObjectProvider<ChatClient.Builder> builders = provider();
        when(builders.getIfAvailable()).thenReturn(null);

        assertThatThrownBy(() -> generator(builders)
                .stream(7L, "context", List.of())
                .blockLast())
                .isInstanceOf(AiChatProviderUnavailableException.class)
                .hasMessageContaining("AI 코치 기능");
    }

    private static SpringAiChatStreamingGenerator generator(
            ObjectProvider<ChatClient.Builder> builders) {
        AiChatToolCallbackFactory toolCallbacks = mock(AiChatToolCallbackFactory.class);
        when(toolCallbacks.create(anyLong())).thenReturn(List.of());
        return generator(builders, toolCallbacks);
    }

    private static SpringAiChatStreamingGenerator generator(
            ObjectProvider<ChatClient.Builder> builders,
            AiChatToolCallbackFactory toolCallbacks) {
        return new SpringAiChatStreamingGenerator(
                builders,
                new ByteArrayResource("system policy".getBytes(StandardCharsets.UTF_8)),
                toolCallbacks,
                Clock.fixed(
                        Instant.parse("2026-08-22T16:00:00Z"),
                        ZoneId.of("UTC")));
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<ChatClient.Builder> provider() {
        return mock(ObjectProvider.class);
    }
}
