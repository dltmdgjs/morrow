package com.example.myserver.service;

import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import org.springframework.stereotype.Service;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.util.List;

@Service
public class SpringAiChatStreamingGenerator implements AiChatStreamingGenerator {
    private final ObjectProvider<ChatClient.Builder> builders;
    private final Resource systemPromptResource;
    private final AiChatToolCallbackFactory toolCallbacks;
    private final Clock clock;

    public SpringAiChatStreamingGenerator(
            ObjectProvider<ChatClient.Builder> builders,
            @Value("classpath:prompts/ai-health-chat-system.txt") Resource systemPromptResource,
            AiChatToolCallbackFactory toolCallbacks,
            Clock clock) {
        this.builders = builders;
        this.systemPromptResource = systemPromptResource;
        this.toolCallbacks = toolCallbacks;
        this.clock = clock;
    }

    @Override
    public Flux<String> stream(
            Long memberId,
            String healthContext,
            List<ChatMessageContext> history) {
        return Flux.defer(() -> SpringAiChatGenerator.request(
                                builders,
                                systemPromptResource,
                                toolCallbacks,
                                clock,
                                memberId,
                                healthContext,
                                history)
                        .stream()
                        .content())
                .onErrorMap(
                        error -> !(error instanceof AiChatGenerationException)
                                && !(error instanceof AiChatProviderUnavailableException),
                        AiChatProviderUnavailableException::new);
    }
}
