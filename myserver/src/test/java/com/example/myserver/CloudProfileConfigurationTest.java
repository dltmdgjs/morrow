package com.example.myserver;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/** Configuration loading only: no DataSource, application startup, secrets or provider calls. */
class CloudProfileConfigurationTest {
    @Test
    void cloudProfileRequiresExplicitDatabaseSettingsInsteadOfLocalFallbacks() throws Exception {
        Properties properties = cloudProperties();
        assertThat(properties.getProperty("spring.datasource.url")).isEqualTo("${DB_URL}");
        assertThat(properties.getProperty("spring.datasource.username")).isEqualTo("${DB_USERNAME}");
        assertThat(properties.getProperty("spring.datasource.password")).isEqualTo("${DB_PASSWORD}");
        assertThat(properties).doesNotContainKey("app.jwt.secret");
        assertThat(properties).doesNotContainKey("spring.ai.openai.api-key");
    }

    @Test
    void explicitCloudProfileLoadsDeploymentSafetyAndPortWithoutStartingTheApplication() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues(
                        "spring.profiles.active=cloud",
                        "DB_URL=jdbc:h2:mem:cloud-profile-only",
                        "DB_USERNAME=synthetic-cloud-user",
                        "DB_PASSWORD=synthetic-cloud-password",
                        "PORT=18085")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var environment = context.getEnvironment();
                    assertThat(environment.getProperty("server.address")).isEqualTo("0.0.0.0");
                    assertThat(environment.getProperty("server.port")).isEqualTo("18085");
                    assertThat(environment.getProperty("spring.datasource.url")).isEqualTo("jdbc:h2:mem:cloud-profile-only");
                    assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("synthetic-cloud-user");
                    assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("synthetic-cloud-password");
                    assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
                    assertThat(environment.getProperty("food-master.import.enabled")).isEqualTo("false");
                    assertThat(environment.getProperty("exercise-master.import.enabled")).isEqualTo("false");
                    assertThat(environment.getProperty("spring.jpa.show-sql")).isEqualTo("false");
                    assertThat(environment.getProperty("spring.jpa.properties.hibernate.format_sql")).isEqualTo("false");
                    assertThat(environment.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
                    assertThat(environment.getProperty("spring.datasource.hikari.maximum-pool-size")).isEqualTo("5");
                    assertThat(environment.getProperty("spring.datasource.hikari.minimum-idle")).isEqualTo("1");
                    assertThat(environment.getProperty("spring.datasource.hikari.connection-timeout")).isEqualTo("3000");
                    assertThat(environment.getProperty("spring.datasource.hikari.validation-timeout")).isEqualTo("2000");
                    assertThat(environment.getProperty("server.error.include-exception")).isEqualTo("false");
                    for (String property : new String[]{"server.error.include-message", "server.error.include-binding-errors",
                            "server.error.include-stacktrace"}) {
                        assertThat(environment.getProperty(property)).isEqualTo("never");
                    }
                });
    }

    private static Properties cloudProperties() throws Exception {
        Properties properties = new Properties();
        try (var input = new ClassPathResource("application-cloud.properties").getInputStream()) {
            properties.load(input);
        }
        return properties;
    }
}
