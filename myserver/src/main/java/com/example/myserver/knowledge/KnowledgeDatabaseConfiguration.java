package com.example.myserver.knowledge;

import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Archived research infrastructure only; never enabled by the former knowledge profile alone. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = {"app.knowledge.enabled", "app.knowledge.archive.enabled"}, havingValue = "true")
public class KnowledgeDatabaseConfiguration {
    @Bean(defaultCandidate = false, destroyMethod = "close")
    @Qualifier("knowledge")
    HikariDataSource knowledgeDataSource(
            @Value("${app.knowledge.datasource.url:}") String url,
            @Value("${app.knowledge.datasource.username:}") String username,
            @Value("${app.knowledge.datasource.password:}") String password) {
        if (!url.startsWith("jdbc:postgresql:") || username.isBlank() || password.isBlank()) {
            throw new IllegalArgumentException("Configure KNOWLEDGE_DB_URL, KNOWLEDGE_DB_USERNAME and KNOWLEDGE_DB_PASSWORD");
        }
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setPoolName("knowledge-public-documents");
        dataSource.setJdbcUrl(url);
        dataSource.setUsername(username);
        dataSource.setPassword(password);
        dataSource.setDriverClassName("org.postgresql.Driver");
        dataSource.setMaximumPoolSize(3);
        dataSource.setMinimumIdle(0);
        dataSource.setConnectionTimeout(2000);
        dataSource.setValidationTimeout(1000);
        dataSource.setInitializationFailTimeout(-1);
        dataSource.addDataSourceProperty("connectTimeout", "2");
        dataSource.addDataSourceProperty("socketTimeout", "10");
        return dataSource;
    }

    @Bean(defaultCandidate = false)
    @Qualifier("knowledge")
    JdbcTemplate knowledgeJdbcTemplate(@Qualifier("knowledge") DataSource dataSource) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(10);
        return jdbc;
    }

    @Bean
    PgVectorKnowledgeStore knowledgeStore(@Qualifier("knowledge") JdbcTemplate jdbc) {
        // No connection, DDL, source parsing or embedding is performed during server startup.
        return new PgVectorKnowledgeStore(jdbc);
    }

    @Bean
    KnowledgeEmbeddingClient knowledgeEmbeddingClient(ObjectProvider<EmbeddingModel> models,
            @Value("${app.knowledge.embedding-model:text-embedding-3-small}") String model,
            @Value("${app.knowledge.embedding-dimensions:1536}") int dimensions) {
        return new SpringAiKnowledgeEmbeddingClient(models, model, dimensions);
    }
}
