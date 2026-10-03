package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

/** Explicit opt-in classifier evaluation: no application startup, records, tools or embeddings. */
public final class ScopeEvaluationCommand {
    private ScopeEvaluationCommand() {}
    public static void main(String[] args) {
        try {
            if (args.length != 1) throw new IllegalArgumentException();
            String key = System.getenv("OPENAI_API_KEY");
            if (key == null || key.isBlank()) throw new IllegalArgumentException();
            String name = System.getenv().getOrDefault("OPENAI_MODEL", "gpt-5.4-mini");
            var http = new SimpleClientHttpRequestFactory(); http.setConnectTimeout(8000); http.setReadTimeout(15000);
            var api = OpenAiApi.builder().apiKey(key).restClientBuilder(RestClient.builder().requestFactory(http)).build();
            var model = OpenAiChatModel.builder().openAiApi(api).defaultOptions(OpenAiChatOptions.builder().model(name).build())
                    .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build();
            var beans = new StaticListableBeanFactory(); beans.addBean("model", model);
            var mapper = new ObjectMapper();
            var classifier = new SpringAiScopeClassifier(beans.getBeanProvider(OpenAiChatModel.class), mapper, name, 128);
            var dataset = ScopeEvaluation.read(mapper, Path.of("knowledge/scope-evaluation-cases.json"));
            var report = ScopeEvaluation.evaluate(dataset, new ChatScopeGuard(new FastChatScopeGuard(), classifier), "REAL_CLASSIFIER");
            Path target = Path.of(args[0]); Files.createDirectories(target.toAbsolutePath().getParent());
            try (var out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                mapper.writerWithDefaultPrettyPrinter().writeValue(out, report);
            }
            System.out.println("Scope evaluation recorded: " + target);
        } catch (Exception failure) {
            System.err.println("Scope evaluation failed: " + failure.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
