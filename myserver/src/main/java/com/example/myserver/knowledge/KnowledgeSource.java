package com.example.myserver.knowledge;

import java.time.LocalDate;

/** Public source metadata only. Never put member or conversation data here. */
public record KnowledgeSource(String sourceId, String title, String organization,
        String sourceUrl, LocalDate publishedAt, String version, String language,
        KnowledgeCategory category, KnowledgePopulation population, String license) {
}
