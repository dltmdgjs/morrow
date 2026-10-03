package com.example.myserver.service;

import com.example.myserver.dto.ai.AiFeedbackResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
public class AiFeedbackService {
    private static final Logger log = LoggerFactory.getLogger(AiFeedbackService.class);

    private final AiHealthContextService healthContexts;
    private final AiHealthContextMapper contextMapper;
    private final AiFeedbackGenerator generator;

    public AiFeedbackService(
            AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper,
            AiFeedbackGenerator generator) {
        this.healthContexts = healthContexts;
        this.contextMapper = contextMapper;
        this.generator = generator;
    }

    public AiFeedbackResponse generate(Long memberId) {
        long startedAt = System.nanoTime();
        log.info("AI feedback request started memberId={}", memberId);

        try {
            var healthContext = healthContexts.create(memberId);
            String context = contextMapper.map(healthContext);
            AiFeedbackResponse response = generator.generate(context);
            log.info(
                    "AI feedback request succeeded memberId={} period={}~{} elapsedMs={}",
                    memberId,
                    healthContext.currentPeriod().period().startDate(),
                    healthContext.currentPeriod().period().endDate(),
                    elapsedMillis(startedAt));
            return response;
        } catch (RuntimeException e) {
            log.warn(
                    "AI feedback request failed memberId={} elapsedMs={} errorType={}",
                    memberId,
                    elapsedMillis(startedAt),
                    e.getClass().getSimpleName());
            throw e;
        }
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
