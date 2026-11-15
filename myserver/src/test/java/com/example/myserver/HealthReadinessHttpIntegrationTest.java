package com.example.myserver;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Inline test properties take precedence over operating-system database and provider settings. */
@SpringBootTest(properties = {
        "spring.config.name=application",
        "spring.config.location=optional:classpath:/",
        "spring.config.additional-location=",
        "spring.config.import=",
        "spring.profiles.active=health-readiness-test",
        "spring.profiles.include=",
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.jpa.open-in-view=false",
        "spring.sql.init.mode=never",
        "food-master.import.enabled=false",
        "exercise-master.import.enabled=false",
        "app.jwt.secret=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.jwt.access-token-ttl=30m",
        "app.jwt.refresh-token-ttl=30d",
        "app.google-auth.enabled=false",
        "app.google-auth.client-id=",
        "app.places.enabled=false",
        "GOOGLE_PLACES_API_KEY=",
        "app.exercise-guides.enabled=false",
        "app.exercise-guides.service-key=",
        "KSPO_API_KEY=",
        "spring.ai.model.chat=none",
        "spring.ai.chat.client.enabled=false",
        "spring.ai.model.embedding=none",
        "spring.ai.model.image=none",
        "spring.ai.model.audio.speech=none",
        "spring.ai.model.audio.transcription=none",
        "spring.ai.model.moderation=none",
        "OPENAI_API_KEY=",
        "app.ai.dining.enabled=false",
        "app.ai.dining-guidance.enabled=false",
        "app.ai.dining-record-menu.enabled=false",
        "app.dining.official-menu-catalog.catalog-path=",
        "app.dining.official-menu-catalog.development-preview-enabled=false",
        "app.knowledge.enabled=false",
        "app.knowledge.archive.enabled=false",
        "app.knowledge.datasource.url=",
        "app.knowledge.datasource.username=",
        "app.knowledge.datasource.password="
})
@AutoConfigureMockMvc
@ActiveProfiles(profiles = "health-readiness-test", inheritProfiles = false)
class HealthReadinessHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ApplicationAvailability availability;
    @Autowired ConfigurableApplicationContext context;
    @Autowired Environment environment;

    @Test
    void databaseAndProviderConfigurationRemainIsolatedFromInheritedEnvironment() {
        assertThat(environment.getActiveProfiles()).containsExactly("health-readiness-test");
        assertThat(environment.getProperty("spring.datasource.url")).startsWith("jdbc:h2:mem:");
        assertThat(environment.getProperty("spring.datasource.driver-class-name")).isEqualTo("org.h2.Driver");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("sa");
        assertThat(environment.getProperty("spring.datasource.password")).isEmpty();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("create-drop");
        assertThat(environment.getProperty("app.jwt.secret"))
                .isEqualTo("MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
        for (String property : new String[]{"food-master.import.enabled", "exercise-master.import.enabled",
                "app.google-auth.enabled", "app.places.enabled", "app.exercise-guides.enabled",
                "spring.ai.chat.client.enabled", "app.ai.dining.enabled", "app.ai.dining-guidance.enabled",
                "app.ai.dining-record-menu.enabled", "app.knowledge.enabled", "app.knowledge.archive.enabled"}) {
            assertThat(environment.getProperty(property)).isEqualTo("false");
        }
        for (String property : new String[]{"OPENAI_API_KEY", "GOOGLE_PLACES_API_KEY", "KSPO_API_KEY"}) {
            assertThat(environment.getProperty(property)).isEmpty();
        }
    }

    @Test
    void anonymousGetCanReadOnlyTheMinimalHealthStatus() throws Exception {
        mvc.perform(get("/healthz").param("details", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().json("{\"status\":\"UP\"}", true));
    }

    @Test
    void startupOrShutdownRefusalReturns503WithoutAdditionalInformation() throws Exception {
        ReadinessState previous = availability.getReadinessState();
        try {
            AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
            mvc.perform(get("/healthz"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(content().json("{\"status\":\"DOWN\"}", true));
        } finally {
            AvailabilityChangeEvent.publish(context, previous);
        }
    }

    @Test
    void healthExemptionDoesNotExposeOtherGetRoutesOrSubpaths() throws Exception {
        for (String path : new String[]{"/healthz/internal", "/healthz/", "/api/members/1"}) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void healthExemptionDoesNotPermitAnonymousPost() throws Exception {
        mvc.perform(post("/healthz")).andExpect(status().isUnauthorized());
    }

    @Test
    void healthExemptionDoesNotPermitAnonymousHead() throws Exception {
        mvc.perform(head("/healthz")).andExpect(status().isUnauthorized());
    }
}
