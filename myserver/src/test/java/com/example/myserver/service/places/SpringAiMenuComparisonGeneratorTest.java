package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SpringAiMenuComparisonGeneratorTest {
    private final OpenAiApi existing = mock(OpenAiApi.class), bounded = mock(OpenAiApi.class);
    private final OpenAiApi.Builder builder = mock(OpenAiApi.Builder.class);
    private final ObjectProvider<OpenAiApi> apis = mock(ObjectProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private SpringAiMenuComparisonGenerator generator;

    @BeforeEach void setup() {
        when(apis.getIfAvailable()).thenReturn(existing); when(existing.mutate()).thenReturn(builder);
        when(builder.webClientBuilder(any())).thenReturn(builder); when(builder.build()).thenReturn(bounded);
        generator = new SpringAiMenuComparisonGenerator(apis, json, "existing-configured-model", Duration.ofSeconds(1), 1600);
    }

    @Test void oneStructuredRequestUsesConfiguredModelAndNoToolsStorageOrFreeText() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", null, "stop")));
        assertThat(generator.generate(input())).isEqualTo("{\"selections\":[]}");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(request.capture());
        assertThat(request.getValue().model()).isEqualTo("existing-configured-model");
        assertThat(request.getValue().store()).isFalse(); assertThat(request.getValue().tools()).isNull();
        assertThat(request.getValue().maxCompletionTokens()).isEqualTo(1600);
        assertThat(request.getValue().responseFormat().getJsonSchema().getStrict()).isTrue();
        assertThat(request.getValue().messages()).hasSize(2);
        assertThat(request.getValue().messages().get(0).content()).contains("No tools", "NOT zero intake", "Do not use fixed");
        assertThat(request.getValue().messages().get(0).content()).contains("NAME_ONLY", "MUST use MENU_NAME", "do not assert");
        JsonNode schema = json.valueToTree(request.getValue().responseFormat().getJsonSchema().getSchema());
        assertThat(schema.path("additionalProperties").asBoolean()).isFalse();
        assertSchemaForInput(schema, input());
        assertThat(schema.at("/properties/selections/items/properties/focus/enum").toString())
                .contains("MENU_NAME").doesNotContain("MENU_VARIETY", "EXERCISE_MEAL");
    }

    @Test void recordSpecificFocusIsAddedOnlyWhenBothConsentedContextAndItsActualEvidenceArePresent() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", null, "stop")));
        var contextOnly = recordInput(false, false);
        var foodOnly = recordInput(true, false);
        var exerciseOnly = recordInput(false, true);
        var both = recordInput(true, true);
        var factsWithoutConsent = new MenuComparisonInput(both.savedDailyCalorieGoal(), both.today(), both.recent(), both.menus(), both.evidence());
        var inputs = List.of(contextOnly, foodOnly, exerciseOnly, both, factsWithoutConsent);
        for (var input : inputs) generator.generate(input);
        var capture = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(inputs.size())).chatCompletionStream(capture.capture());
        for (int index = 0; index < inputs.size(); index++) assertSchemaForInput(json.valueToTree(capture.getAllValues().get(index).responseFormat().getJsonSchema().getSchema()), inputs.get(index));
        assertThat(focusEnum(capture.getAllValues().get(0))).doesNotContain("MENU_VARIETY", "EXERCISE_MEAL");
        assertThat(focusEnum(capture.getAllValues().get(1))).contains("MENU_VARIETY").doesNotContain("EXERCISE_MEAL");
        assertThat(focusEnum(capture.getAllValues().get(2))).contains("EXERCISE_MEAL").doesNotContain("MENU_VARIETY");
        assertThat(focusEnum(capture.getAllValues().get(3))).contains("MENU_VARIETY", "EXERCISE_MEAL");
        assertThat(focusEnum(capture.getAllValues().get(4))).doesNotContain("MENU_VARIETY", "EXERCISE_MEAL");
    }

    @Test void relationshipSchemaExposesOnlyAtomicServerOwnedSelectorsNotIndependentFieldEnums() throws Exception {
        var enriched = relationshipInput();
        JsonNode schema = json.readTree(generator.selectionSchema(enriched));
        var property = schema.at("/properties/selections/items/properties/selectionId");
        assertThat(property.path("type").asText()).isEqualTo("string");
        assertThat(property.path("enum")).extracting(JsonNode::asText).containsExactlyInAnyOrderElementsOf(
                enriched.rationaleChoices().stream().map(MenuComparisonInput.RationaleChoice::rationaleId).toList());
        assertThat(schema.at("/properties/selections/items/required")).extracting(JsonNode::asText)
                .containsExactly("selectionId");
        assertThat(schema.at("/properties/selections/items/properties").size()).isEqualTo(1);
        assertThat(schema.toString()).doesNotContain("PRIVATE", "sourceUrl", "latitude", "memberId", "evidenceIds", "optionId", "focus");
        assertThat(SpringAiMenuComparisonGenerator.SYSTEM).contains("WHY this option", "ALL its requiredEvidenceIds", "Never return null",
                "not a medical deficiency", "not permission to eat or skip", "No useful grounded relationship means return empty");
        assertThat(SpringAiMenuComparisonGenerator.SYSTEM).contains("ACTIVITY_CALORIE_PLAN", "C_EXERCISES for today's activity or C_PREVIOUS_DAY for yesterday's activity",
                "Never subtract", "add it to the saved goal", "recorded burn estimate (which may be unknown)");
        assertThat(SpringAiMenuComparisonGenerator.SYSTEM).contains("recordContext.previousDay", "never combine day totals",
                "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY", "moves arithmetic/caveats into details");
        assertThat(SpringAiMenuComparisonGenerator.SYSTEM).contains("The server restores its exact option", "return only its supplied selectionId")
                .doesNotContain("Return JSON only, selections with optionId", "rationaleId may be null");
    }

    @Test void compactProviderChoiceIsExpandedBeforeTheUnchangedFactValidatorReceivesIt() throws Exception {
        var enriched = relationshipInput();
        String selected = "M1_R_PROTEIN_PLAN_PROGRESS";
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(
                "{\"selections\":[{\"selectionId\":\"" + selected + "\"}]}", null, "stop")));
        var output = json.readTree(generator.generate(enriched)).path("selections").get(0);
        assertThat(output.path("optionId").asText()).isEqualTo("M1");
        assertThat(output.path("focus").asText()).isEqualTo("PROTEIN");
        assertThat(output.path("rationaleId").asText()).isEqualTo(selected);
        assertThat(output.path("evidenceIds")).extracting(JsonNode::asText)
                .containsExactly("C_COMPOSITION", "C_PROTEIN_PLAN", "M1_PROTEIN");
        var request = org.mockito.ArgumentCaptor.forClass(OpenAiApi.ChatCompletionRequest.class);
        verify(bounded, times(1)).chatCompletionStream(request.capture());
        assertThat(request.getValue().messages().get(0).content()).isEqualTo(SpringAiMenuComparisonGenerator.SYSTEM);
        assertThat(request.getValue().model()).isEqualTo("existing-configured-model");
        assertThat(request.getValue().store()).isFalse(); assertThat(request.getValue().tools()).isNull();
    }

    @Test void malformedCompactOutputFailsClosedWithOneAttemptAndNoProviderBodyInException() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk(
                "{\"selections\":[{\"selectionId\":\"PRIVATE_UNKNOWN_CODE\"}]}", null, "stop")));
        assertThatThrownBy(() -> generator.generate(relationshipInput())).hasMessage("Menu comparison unavailable").hasNoCause()
                .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE));
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void malformedOrUnownedRelationshipChoicesFailBeforeSendingAnyProviderRequest() {
        var base = input();
        for (var choice : List.of(
                new MenuComparisonInput.RationaleChoice("M99_R_CALORIE_PLAN_FIT", "M99", "CALORIE_PLAN_FIT", List.of("C_GOAL", "M1_CALORIES"), null),
                new MenuComparisonInput.RationaleChoice("unbounded free prose", "M1", "CALORIE_PLAN_FIT", List.of("C_GOAL", "M1_CALORIES"), null),
                new MenuComparisonInput.RationaleChoice("M1_R_CALORIE_PLAN_FIT", "M1", "CALORIE_PLAN_FIT", List.of("C_GOAL", "M1_FAKE"), null))) {
            var malformed = new MenuComparisonInput(base.savedDailyCalorieGoal(), base.today(), base.recent(), base.menus(),
                    base.evidence(), null, null, List.of(choice));
            assertThatThrownBy(() -> generator.generate(malformed)).hasMessage("Menu comparison unavailable").hasNoCause()
                    .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.INVALID_INPUT));
        }
        verifyNoInteractions(bounded);
    }

    @Test void emptyMenuOrEvidenceInputsAreRejectedBeforeProviderWithoutLeakingData() {
        var base = input();
        for (var invalid : List.of(
                new MenuComparisonInput(base.savedDailyCalorieGoal(), base.today(), base.recent(), List.of(), base.evidence()),
                new MenuComparisonInput(base.savedDailyCalorieGoal(), base.today(), base.recent(), base.menus(), List.of()))) {
            assertThatThrownBy(() -> generator.generate(invalid)).hasMessage("Menu comparison unavailable").hasNoCause()
                    .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.INVALID_INPUT));
        }
        verifyNoInteractions(existing, builder, bounded);
    }

    @Test void timeoutCancelsPendingStreamAndDoesNotRetry() {
        AtomicBoolean cancelled = new AtomicBoolean();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.<OpenAiApi.ChatCompletionChunk>never().doOnCancel(() -> cancelled.set(true)));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        assertThat(cancelled).isTrue(); verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void providerFailureMissingApiAndOversizedOutputFailWithoutProviderBodyLeak() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.error(new IllegalStateException("SECRET_BODY")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable").hasNoCause();
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("x".repeat(12001), null, "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        when(apis.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
    }

    @Test void refusalCannotBePublishedEvenAlongsideOtherwiseValidJson() throws Exception {
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", "provider refusal", "stop")));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable").hasNoCause();
        verify(bounded, times(1)).chatCompletionStream(any());
    }

    @Test void missingOrNonStopCompletionAndMultipleChoicesFailClosed() throws Exception {
        for (String finish : new String[]{null, "length", "content_filter", "tool_calls"}) {
            when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(chunk("{\"selections\":[]}", null, finish)));
            assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
        }
        var multiple = json.readValue("{\"choices\":[{\"index\":0,\"delta\":{}},{\"index\":1,\"delta\":{}}]}", OpenAiApi.ChatCompletionChunk.class);
        when(bounded.chatCompletionStream(any())).thenReturn(Flux.just(multiple));
        assertThatThrownBy(() -> generator.generate(input())).hasMessage("Menu comparison unavailable");
    }

    @Test void invalidDeadlineAndTokenBoundsFailAtStartup() {
        assertThatThrownBy(() -> new SpringAiMenuComparisonGenerator(apis, json, "fixture", Duration.ofSeconds(21), 1600)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SpringAiMenuComparisonGenerator(apis, json, "fixture", Duration.ofSeconds(1), 4000)).isInstanceOf(IllegalArgumentException.class);
    }

    private OpenAiApi.ChatCompletionChunk chunk(String text, String refusal, String finish) throws Exception {
        var root = json.createObjectNode(); var choice = root.putArray("choices").addObject().put("index", 0);
        if (finish != null) choice.put("finish_reason", finish);
        var delta = choice.putObject("delta").put("role", "assistant").put("content", text);
        if (refusal != null) delta.put("refusal", refusal);
        return json.treeToValue(root, OpenAiApi.ChatCompletionChunk.class);
    }
    private static MenuComparisonInput input() { return new MenuComparisonInput(2000,
            new MenuComparisonInput.RecordSummary(false, 0, null, null, null, null),
            new MenuComparisonInput.RecentSummary(7, 0, null, null, null, null),
            List.of(new MenuComparisonInput.Menu("M0", "Confirmed name-only synthetic meal", null, null, null, null, null, "NAME_ONLY"),
                    new MenuComparisonInput.Menu("M1", "Confirmed numeric synthetic meal", "250 g", new BigDecimal("500"), new BigDecimal("50"), new BigDecimal("30"), new BigDecimal("15"), "NUTRITION_AVAILABLE")),
            List.of(new MenuComparisonInput.Evidence("C_GOAL", "", "Stored daily goal 2000"),
                    new MenuComparisonInput.Evidence("M0_NAME", "M0", "Confirmed name-only meal"),
                    new MenuComparisonInput.Evidence("M1_NAME", "M1", "Confirmed numeric meal"),
                    new MenuComparisonInput.Evidence("M1_PORTION", "M1", "250 g"),
                    new MenuComparisonInput.Evidence("M1_CALORIES", "M1", "500 kcal"),
                    new MenuComparisonInput.Evidence("M1_PROTEIN", "M1", "30 g"),
                    new MenuComparisonInput.Evidence("M1_MACROS", "M1", "50 g carbohydrate / 30 g protein / 15 g fat"))); }
    private static MenuComparisonInput recordInput(boolean food, boolean exercise) {
        var base = input();
        var facts = new ArrayList<>(base.evidence());
        if (food) facts.add(new MenuComparisonInput.Evidence("C_FOODS", "", "PRIVATE_OWN_FOOD"));
        if (exercise) facts.add(new MenuComparisonInput.Evidence("C_EXERCISES", "", "PRIVATE_OWN_EXERCISE"));
        var details = new DiningRecordContext(null, food ? List.of(new FoodObservation(0, "LUNCH", "PRIVATE_OWN_FOOD")) : List.of(),
                food ? 1 : 0, false, exercise ? List.of(new ExerciseObservation(0, "PRIVATE_OWN_EXERCISE", 30, 240, null)) : List.of(),
                exercise ? 1 : 0, false, List.of());
        return new MenuComparisonInput(base.savedDailyCalorieGoal(), base.today(), base.recent(), base.menus(), List.copyOf(facts), details, "LOSE");
    }
    private static MenuComparisonInput relationshipInput() {
        var base = recordInput(true, false);
        var facts = new ArrayList<>(base.evidence());
        facts.add(new MenuComparisonInput.Evidence("C_TODAY", "", "Synthetic today"));
        facts.add(new MenuComparisonInput.Evidence("C_COMPOSITION", "", "Synthetic composition"));
        var original = base.recordContext();
        var context = new DiningRecordContext(new DailyTargets("SAVED_GOAL_50_20_30", 2000,
                new BigDecimal("250"), new BigDecimal("100"), new BigDecimal("66.7")), original.foodRecords(),
                original.foodRecordCount(), false, original.exerciseRecords(), 0, false, List.of());
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(2000,
                new MenuComparisonInput.RecordSummary(true, 1, 700L, new BigDecimal("80"), new BigDecimal("20"), new BigDecimal("20")),
                base.recent(), base.menus(), List.copyOf(facts), context, "LOSE"));
    }
    private void assertSchemaForInput(JsonNode schema, MenuComparisonInput input) {
        assertThat(schema.at("/properties/selections/maxItems").asInt()).isEqualTo(3);
        assertThat(schema.at("/properties/selections/items/additionalProperties").asBoolean()).isFalse();
        var optionEnum = schema.at("/properties/selections/items/properties/optionId/enum");
        var evidenceEnum = schema.at("/properties/selections/items/properties/evidenceIds/items/enum");
        assertThat(optionEnum.isArray()).isTrue(); assertThat(evidenceEnum.isArray()).isTrue();
        assertThat(optionEnum).extracting(JsonNode::asText).containsExactlyInAnyOrderElementsOf(input.menus().stream().map(MenuComparisonInput.Menu::optionId).toList());
        assertThat(evidenceEnum).extracting(JsonNode::asText).containsExactlyInAnyOrderElementsOf(input.evidence().stream().map(MenuComparisonInput.Evidence::id).toList());
        assertThat(evidenceEnum.toString()).doesNotContain("M0_CALORIES", "M0_PORTION", "M0_PROTEIN", "M0_MACROS", "M99", "FAKE");
        assertThat(schema.at("/properties/selections/items/properties/evidenceIds/minItems").asInt()).isEqualTo(2);
        assertThat(schema.at("/properties/selections/items/properties/evidenceIds/maxItems").asInt()).isEqualTo(4);
        assertThat(schema.at("/properties/selections/items/required")).extracting(JsonNode::asText).contains("rationaleId");
        var rationaleEnum = schema.at("/properties/selections/items/properties/rationaleId/enum");
        assertThat(rationaleEnum).hasSize(1);
        assertThat(rationaleEnum.get(0).isNull()).isTrue();
        assertThat(schema.toString()).doesNotContain("PRIVATE", "Confirmed", "sourceUrl", "latitude", "longitude", "memberId");
    }
    private String focusEnum(OpenAiApi.ChatCompletionRequest request) {
        JsonNode schema = json.valueToTree(request.responseFormat().getJsonSchema().getSchema());
        return schema.at("/properties/selections/items/properties/focus/enum").toString();
    }
}
