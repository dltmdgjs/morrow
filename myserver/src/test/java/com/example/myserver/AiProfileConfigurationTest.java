package com.example.myserver;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "spring.ai.openai.api-key=test-key-for-context-only")
@ActiveProfiles("ai")
class AiProfileConfigurationTest {
    @Autowired ObjectProvider<ChatClient.Builder> builders;

    @Test void aiProfileCreatesChatClientWithoutCallingOpenAi() throws Exception {
        assertThat(builders.getIfAvailable()).isNotNull();
        Properties properties = new Properties();
        try (var input = new ClassPathResource("application-ai.properties").getInputStream()) {
            properties.load(input);
        }
        assertThat(properties.getProperty("app.ai.food-vision.model"))
                .isEqualTo("${OPENAI_VISION_MODEL:${OPENAI_MODEL:gpt-5.4-mini}}");
    }
}
