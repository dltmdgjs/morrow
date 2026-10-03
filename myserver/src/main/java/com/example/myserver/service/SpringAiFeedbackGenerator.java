package com.example.myserver.service;

import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.exception.AiFeedbackGenerationException;
import com.example.myserver.exception.AiProviderUnavailableException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Service
public class SpringAiFeedbackGenerator implements AiFeedbackGenerator {
    private final ObjectProvider<ChatClient.Builder> builders;
    private final Resource systemPromptResource;
    private final BeanOutputConverter<AiFeedbackResponse> converter =
            new BeanOutputConverter<>(AiFeedbackResponse.class);

    public SpringAiFeedbackGenerator(
            ObjectProvider<ChatClient.Builder> builders,
            @Value("classpath:prompts/ai-health-feedback-system.txt") Resource systemPromptResource) {
        this.builders = builders;
        this.systemPromptResource = systemPromptResource;
    }

    @Override
    public AiFeedbackResponse generate(String healthContext) {
        ChatClient.Builder builder = builders.getIfAvailable();
        if (builder == null) throw new AiProviderUnavailableException();

        String systemPrompt;
        try {
            systemPrompt = systemPromptResource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AiFeedbackGenerationException(e);
        }

        String content;
        try {
            content = builder.build()
                    .prompt()
                    .system(systemPrompt + "\n\n[구조화 출력 형식]\n" + converter.getFormat())
                    .user("[분석 데이터 시작]\n" + healthContext + "\n[분석 데이터 끝]")
                    .call()
                    .content();
        } catch (RuntimeException e) {
            throw new AiProviderUnavailableException(e);
        }

        return parse(content);
    }

    AiFeedbackResponse parse(String content) {
        if (content == null || content.isBlank()) throw new AiFeedbackGenerationException();

        final AiFeedbackResponse response;
        try {
            response = converter.convert(content);
        } catch (RuntimeException e) {
            throw new AiFeedbackGenerationException(e);
        }
        if (response == null
                || blank(response.summary())
                || blank(response.weightFeedback())
                || blank(response.nutritionFeedback())
                || blank(response.exerciseFeedback())
                || blank(response.dataQualityMessage())) {
            throw new AiFeedbackGenerationException();
        }
        return new AiFeedbackResponse(
                response.summary().trim(),
                response.weightFeedback().trim(),
                response.nutritionFeedback().trim(),
                response.exerciseFeedback().trim(),
                response.dataQualityMessage().trim());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
