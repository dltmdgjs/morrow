package com.example.myserver.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class AiChatToolConfigurationTest {
    @Test
    void toolFailuresAreRethrownWithoutObservingHealthContent() throws IOException {
        Properties properties = new Properties();
        try (var input = new ClassPathResource("application-ai.properties").getInputStream()) {
            properties.load(input);
        }

        assertThat(properties.getProperty("spring.ai.tools.throw-exception-on-error"))
                .isEqualTo("true");
        assertThat(properties.getProperty("spring.ai.tools.observations.include-content"))
                .isEqualTo("false");
        assertThat(properties.getProperty("spring.ai.openai.api-key"))
                .isEqualTo("${OPENAI_API_KEY}");
        assertThat(properties.values())
                .allSatisfy(value -> assertThat(value.toString()).doesNotContain("sk-"));
    }
}
