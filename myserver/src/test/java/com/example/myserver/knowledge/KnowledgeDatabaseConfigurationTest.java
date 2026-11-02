package com.example.myserver.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.EntityManagerFactoryInfo;
import org.springframework.orm.jpa.JpaTransactionManager;
import jakarta.persistence.EntityManagerFactory;

class KnowledgeDatabaseConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class, JdbcTemplateAutoConfiguration.class))
            .withUserConfiguration(KnowledgeDatabaseConfiguration.class)
            .withPropertyValues("spring.datasource.url=jdbc:h2:mem:knowledge-config-test", "spring.datasource.username=sa",
                    "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver");

    @Test void disabledByDefaultDoesNotCreateKnowledgeInfrastructure() {
        context.run(application -> {
            assertThat(application).hasSingleBean(DataSource.class).hasSingleBean(JdbcTemplate.class);
            assertThat(application).doesNotHaveBean(PgVectorKnowledgeStore.class);
            assertThat(application).doesNotHaveBean(KnowledgeEmbeddingClient.class);
        });
    }

    @Test void additionalKnowledgeBeansKeepDefaultDatasourceAndJdbcWithoutConnecting() {
        context.withPropertyValues("app.knowledge.enabled=true", "app.knowledge.archive.enabled=true",
                "app.knowledge.datasource.url=jdbc:postgresql://127.0.0.1:1/knowledge_not_connected",
                "app.knowledge.datasource.username=knowledge", "app.knowledge.datasource.password=test-only")
                .run(application -> {
                    assertThat(application).hasNotFailed();
                    HikariDataSource defaults = application.getBean("dataSource", HikariDataSource.class);
                    HikariDataSource knowledge = application.getBean("knowledgeDataSource", HikariDataSource.class);
                    assertThat(defaults.getJdbcUrl()).startsWith("jdbc:h2:");
                    assertThat(knowledge.getJdbcUrl()).startsWith("jdbc:postgresql:");
                    assertThat(knowledge.getHikariPoolMXBean()).isNull();
                    assertThat(application.getBean("jdbcTemplate", JdbcTemplate.class).getDataSource()).isSameAs(defaults);
                    assertThat(application.getBean("knowledgeJdbcTemplate", JdbcTemplate.class).getDataSource()).isSameAs(knowledge);
                    assertThat(application).hasSingleBean(PgVectorKnowledgeStore.class).hasSingleBean(KnowledgeEmbeddingClient.class);
                });
    }

    @Test void existingJpaPersistenceUnitAndTransactionManagerRemainOnDefaultDatasource() {
        context.withConfiguration(AutoConfigurations.of(HibernateJpaAutoConfiguration.class))
                .withInitializer(application -> AutoConfigurationPackages.register(
                        (BeanDefinitionRegistry) application.getBeanFactory(), "com.example.myserver.domain"))
                .withPropertyValues("app.knowledge.enabled=true", "app.knowledge.archive.enabled=true", "spring.jpa.hibernate.ddl-auto=none",
                        "app.knowledge.datasource.url=jdbc:postgresql://127.0.0.1:1/knowledge_not_connected",
                        "app.knowledge.datasource.username=knowledge", "app.knowledge.datasource.password=test-only")
                .run(application -> {
                    assertThat(application).hasNotFailed().hasSingleBean(EntityManagerFactory.class)
                            .hasSingleBean(JpaTransactionManager.class);
                    DataSource defaults = application.getBean("dataSource", DataSource.class);
                    EntityManagerFactoryInfo factory = (EntityManagerFactoryInfo) application.getBean(EntityManagerFactory.class);
                    assertThat(factory.getDataSource()).isSameAs(defaults);
                    assertThat(application.getBean(JpaTransactionManager.class).getDataSource()).isSameAs(defaults);
                    assertThat(application.getBean("knowledgeDataSource", HikariDataSource.class).getHikariPoolMXBean()).isNull();
                });
    }

    @Test void formerEnabledFlagAloneCannotCreateKnowledgeInfrastructure() {
        context.withPropertyValues("app.knowledge.enabled=true").run(application -> {
            assertThat(application).hasNotFailed().hasSingleBean(DataSource.class);
            assertThat(application).doesNotHaveBean("knowledgeDataSource")
                    .doesNotHaveBean(PgVectorKnowledgeStore.class).doesNotHaveBean(KnowledgeEmbeddingClient.class);
        });
    }

    @Test void legacyKnowledgeProfileIsKeylessAndKeepsEmbeddingsAndKnowledgeDatabaseOff() {
        context.withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=knowledge", "KNOWLEDGE_ENABLED=true")
                .run(application -> {
                    assertThat(application).hasNotFailed().hasSingleBean(DataSource.class);
                    assertThat(application.getEnvironment().getProperty("app.knowledge.enabled")).isEqualTo("false");
                    assertThat(application.getEnvironment().getProperty("app.knowledge.archive.enabled")).isEqualTo("false");
                    assertThat(application.getEnvironment().getProperty("spring.ai.model.embedding")).isEqualTo("none");
                    assertThat(application).doesNotHaveBean("knowledgeDataSource")
                            .doesNotHaveBean(PgVectorKnowledgeStore.class).doesNotHaveBean(KnowledgeEmbeddingClient.class);
                });
    }
}
