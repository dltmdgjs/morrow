package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiMealGuidanceGeneratorTest {
    private final OpenAiApi existing = mock(OpenAiApi.class), bounded = mock(OpenAiApi.class);
    private final OpenAiApi.Builder builder = mock(OpenAiApi.Builder.class);
    private final ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private SpringAiMealGuidanceGenerator generator;

    @BeforeEach void setup() {
        when(apis.getIfAvailable()).thenReturn(existing); when(existing.mutate()).thenReturn(builder);
        when(builder.webClientBuilder(any())).thenReturn(builder); when(builder.build()).thenReturn(bounded);
        generator = new SpringAiMealGuidanceGenerator(apis, json, "existing-configured-model", Duration.ofSeconds(1), 1000);
    }

    @Test void privateClosedSchemaRequestPreservesConfiguredModelAndDisablesToolsStorage() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, "stop")));
        assertThat(generator.generate(input())).isEqualTo("{\"directions\":[]}");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded).chatCompletionStream(request.capture());
        var sent = request.getValue();
        assertThat(sent.model()).isEqualTo("existing-configured-model");
        assertThat(sent.store()).isFalse(); assertThat(sent.tools()).isNull();
        assertThat(sent.maxCompletionTokens()).isEqualTo(1000);
        assertThat(sent.responseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(sent.messages()).hasSize(2);
        assertThat(sent.messages().get(0).content()).contains("No tools", "NOT zero intake", "Never use fixed", "vegetable/fiber", "No restaurant/menu facts");
        assertThat(sent.messages().get(0).content()).contains("recordContext.previousDay", "Never add yesterday's intake/burn to today",
                "not today's EXERCISE_RECOVERY");
        var schema = json.readTree(SpringAiMealGuidanceGenerator.SCHEMA);
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertThat(schema.at("/properties/directions/maxItems").asInt()).isEqualTo(2);
        assertThat(schema.at("/properties/directions/items/properties/directionId/enum").size()).isEqualTo(4);
    }

    @Test void requestIncludesTheSameDirectionSupportGroupsThatTheServerValidatorRequires() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, "stop")));
        generator.generate(input());
        var capture = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded).chatCompletionStream(capture.capture());
        String system = capture.getValue().messages().get(0).content();
        assertThat(system).contains("at least one evidenceId MUST come from its required support group",
                "Use only IDs actually present in the supplied evidence; other present IDs may be added.");
        for (var direction : MealGuidanceDirections.ALL.values()) {
            String required = direction.id() + ": " + direction.relevantEvidence().stream().sorted().collect(Collectors.joining(", "));
            assertThat(system.lines().toList()).contains(required);
        }
        assertThat(system.lines().filter(line -> line.startsWith("PROTEIN_OPTIONS: ")).reduce((first, second) -> second).orElseThrow())
                .doesNotContain("SAVED_GOAL", "WEIGHT_LOSS_GOAL");
        assertThat(system.lines().filter(line -> line.startsWith("FLEXIBLE_PORTION: ")).reduce((first, second) -> second).orElseThrow())
                .doesNotContain("TODAY_EXERCISE", "RECENT_EXERCISE");
    }

    @Test void timeoutCancelsOnceAndDoesNotRetry() {
        AtomicBoolean cancelled = new AtomicBoolean();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.<OpenAiApi.ChatCompletionChunk>never().doOnCancel(() -> cancelled.set(true)));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.TIMEOUT));
        assertThat(cancelled).isTrue(); verify(bounded).chatCompletionStream(any());
    }

    @Test void separateRoleContentAndStopChunksProduceOneCompleteStructuredResponse() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(
                chunk(null, null, null),
                chunk("{\"directions\":[", null, null),
                chunk("{\"directionId\":\"EXERCISE_RECOVERY\",", null, null),
                chunk("\"evidenceIds\":[\"TODAY_EXERCISE\"]}]}", null, null),
                chunk(null, null, "stop")));
        assertThat(generator.generate(input())).isEqualTo("{\"directions\":[{\"directionId\":\"EXERCISE_RECOVERY\",\"evidenceIds\":[\"TODAY_EXERCISE\"]}]}");
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void consentedV2DetailsWithinExistingByteBoundAreSentWithoutInventingOrZeroingUnknownValues() throws Exception {
        MealGuidanceInput detailed = detailedInput("PRIVATE_SYNTHETIC_FOOD", "PRIVATE_SYNTHETIC_EXERCISE");
        assertThat(json.writeValueAsString(detailed).getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(16384);
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, "stop")));
        assertThat(generator.generate(detailed)).isEqualTo("{\"directions\":[]}");
        var capture = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(capture.capture());
        var payload = json.readTree(capture.getValue().messages().get(1).content());
        assertThat(payload.path("recordContext").path("foodRecords").size()).isEqualTo(20);
        assertThat(payload.path("recordContext").path("exerciseRecords").size()).isEqualTo(12);
        assertThat(payload.path("recordContext").path("exerciseRecords").get(0).path("category").isNull()).isTrue();
        assertThat(payload.toString()).doesNotContain("latitude", "longitude", "memberId", "email", "placeId", "photo", "review");
    }

    @Test void legitimateMaximumCountAndNamesAboveSixteenKilobytesFitTheNewBoundAndAreSentIntact() throws Exception {
        // Each actual detail still respects the 80-code-point name cap and 20/12 detail counts.
        MealGuidanceInput detailed = detailedInput("🧠".repeat(78), "🧠".repeat(78));
        assertThat(json.writeValueAsString(detailed).getBytes(StandardCharsets.UTF_8).length).isBetween(16385, 32768);
        assertThat(detailed.recordContext().foodRecords()).hasSize(20).allSatisfy(food -> assertThat(food.foodName().codePointCount(0, food.foodName().length())).isLessThanOrEqualTo(80));
        assertThat(detailed.recordContext().exerciseRecords()).hasSize(12).allSatisfy(exercise -> assertThat(exercise.exerciseName().codePointCount(0, exercise.exerciseName().length())).isLessThanOrEqualTo(80));
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, "stop")));
        assertThat(generator.generate(detailed)).isEqualTo("{\"directions\":[]}");
        var capture = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(capture.capture());
        assertThat(capture.getValue().messages().get(1).content()).isEqualTo(json.writeValueAsString(detailed));
    }

    @Test void privateInputAboveThirtyTwoKilobytesIsClassifiedAndNeverCallsProviderOrReturnsItsContent() throws Exception {
        MealGuidanceInput oversized = oversizedInput();
        assertThat(json.writeValueAsString(oversized).getBytes(StandardCharsets.UTF_8).length).isGreaterThan(32768);
        assertThatThrownBy(() -> generator.generate(oversized)).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.INPUT_LIMIT));
        verifyNoInteractions(existing, builder, bounded);
    }
    @Test void maximumRecentPlusIndependentlyBoundedPreviousDayStillFitsTheExistingPrivateInputCap() throws Exception {
        var base = detailedInput("🧠".repeat(78), "🧠".repeat(78));
        var old = base.recordContext();
        var previous = new PreviousDayContext(true,30,900L,new BigDecimal("80"),new BigDecimal("25"),new BigDecimal("20"),
                true,20,90L,500L,IntStream.range(0,4).mapToObj(i -> new FoodObservation(1,"DINNER","🧠".repeat(80))).toList(),true,
                IntStream.range(0,4).mapToObj(i -> new ExerciseObservation(1,"🧠".repeat(80),30,150,null)).toList(),true);
        var details = new DiningRecordContext(old.targets(),old.foodRecords(),old.foodRecordCount(),old.foodDetailsTruncated(),
                old.exerciseRecords(),old.exerciseRecordCount(),old.exerciseDetailsTruncated(),old.todayMealTotals(),previous);
        var evidence = new java.util.ArrayList<>(base.evidence());
        evidence.add(new MealGuidanceInput.Evidence("PREVIOUS_DAY",PreviousDayDiningEvidence.describe(previous)));
        var input = new MealGuidanceInput(base.savedDailyCalorieGoal(),base.today(),base.recent(),base.weightGoalDirection(),List.copyOf(evidence),details);
        // Match the generator's actual message string encoded as UTF-8, not Jackson's escaped byte writer.
        assertThat(json.writeValueAsString(input).getBytes(StandardCharsets.UTF_8))
                .hasSizeLessThanOrEqualTo(SpringAiMealGuidanceGenerator.MAX_INPUT_BYTES);
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}",null,"stop")));
        assertThat(generator.generate(input)).isEqualTo("{\"directions\":[]}");
        verify(bounded,times(1)).chatCompletionStream(any());
    }

    @Test void providerErrorsRefusalIncompleteOutputAndOversizeExposeNoBodyOrCause() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.error(new IllegalStateException("PRIVATE_BODY")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.PROVIDER_ERROR));
        for (String finish : new String[]{null, "length", "content_filter", "tool_calls"}) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", null, finish)));
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                    .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.INCOMPLETE));
        }
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"directions\":[]}", "PRIVATE_REFUSAL", "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.REFUSAL));
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("x".repeat(4097), null, "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.OUTPUT_LIMIT));
        when(apis.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Meal guidance unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.NO_PROVIDER));
    }

    @Test void neverCallsProviderInsideActiveDatabaseTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Provider call inside transaction");
            verifyNoInteractions(apis, bounded);
        } finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
    }

    @Test void strictFiveSecondMaximumAndTokenBoundsAreEnforcedAtStartup() {
        for (Duration timeout : List.of(Duration.ZERO, Duration.ofMillis(999), Duration.ofMillis(5001)))
            assertThatThrownBy(() -> new SpringAiMealGuidanceGenerator(apis, json, "fixture", timeout, 1000))
                    .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SpringAiMealGuidanceGenerator(apis, json, "fixture", Duration.ofSeconds(5), 1601))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private OpenAiApi.ChatCompletionChunk chunk(String text, String refusal, String finish) throws Exception {
        var root = json.createObjectNode(); var choice = root.putArray("choices").addObject().put("index", 0);
        if (finish != null) choice.put("finish_reason", finish);
        var delta = choice.putObject("delta").put("role", "assistant");
        if (text != null) delta.put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return json.treeToValue(root, OpenAiApi.ChatCompletionChunk.class);
    }
    static MealGuidanceInput input() {
        return new MealGuidanceInput(2000,
                new MealGuidanceInput.Today(false, 0, null, null, null, null, true, 30L),
                new MealGuidanceInput.Recent(7, 0, null, null, null, null, 1, 30), "LOSE",
                List.of(new MealGuidanceInput.Evidence("SAVED_GOAL", "Saved daily calorie goal: 2000"),
                        new MealGuidanceInput.Evidence("TODAY_EXERCISE", "Recorded exercise: 30 minutes")));
    }

    static MealGuidanceInput detailedInput(String foodName, String exerciseName) {
        var base = MealGuidanceServiceTest.context(2000, true, true, "35");
        var details = new DiningRecordContext(new DailyTargets("SAVED_CALORIE_GOAL_PLAN", 2000,
                new BigDecimal("250"), new BigDecimal("100"), new BigDecimal("66.7")),
                IntStream.range(0, 20).mapToObj(index -> new FoodObservation(index % 7, "LUNCH", foodName + index)).toList(),
                25, true,
                IntStream.range(0, 12).mapToObj(index -> new ExerciseObservation(0, exerciseName + index, 20, 155, null)).toList(),
                15, true, List.of(new MealTotals("LUNCH", 1, 600L, new BigDecimal("60"), new BigDecimal("35"), new BigDecimal("20"))));
        var context = new Personalization(base.status(), base.asOfDate(), base.dailyCalorieGoal(), base.latestWeight(),
                base.latestWeightDate(), base.goalWeight(), base.today(), base.recent(), base.proteinComparisonBasis(),
                base.guidance(), base.limitations(), details);
        return MealGuidanceService.input(context, true);
    }

    static MealGuidanceInput oversizedInput() {
        var detailed = detailedInput("PRIVATE_SYNTHETIC_FOOD", "PRIVATE_SYNTHETIC_EXERCISE");
        return new MealGuidanceInput(detailed.savedDailyCalorieGoal(), detailed.today(), detailed.recent(), detailed.weightGoalDirection(),
                List.of(new MealGuidanceInput.Evidence("SAVED_GOAL", "PRIVATE_OVERSIZED_DATA" + "x".repeat(33000))), detailed.recordContext());
    }
}
