package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.service.chatguard.ChatIntentDecision.RecordType;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.service.ChatPresentationAssembler;
import com.example.myserver.service.ExerciseMasterService;
import com.example.myserver.service.FoodMasterService;
import com.example.myserver.service.AiHealthDataToolService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.observation.ChatModelObservationContext;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Local model doubles only: no OpenAI, health repository or database calls. */
class SpringAiConversationalGeneratorTest {
    @SuppressWarnings("unchecked")
    private final ObjectProvider<OpenAiChatModel> models = mock(ObjectProvider.class);
    private final OpenAiChatModel existing = mock(OpenAiChatModel.class);
    private final OpenAiChatModel.Builder builder = mock(OpenAiChatModel.Builder.class, RETURNS_SELF);
    private final OpenAiChatModel isolated = mock(OpenAiChatModel.class);
    private final AtomicReference<ObservationRegistry> observations = new AtomicReference<>();
    private final SpringAiConversationalGenerator generator = new SpringAiConversationalGenerator(models,
            new ByteArrayResource("legacy-natural-language-policy".getBytes(StandardCharsets.UTF_8)),
            Clock.fixed(Instant.parse("2026-09-22T16:00:00Z"), ZoneOffset.UTC),
            "gpt-5.4-mini", 900, new CasualAnswerValidator());

    @AfterEach void clearTransaction() { TransactionSynchronizationManager.clear(); }

    @Test void fixedPeriodAnalysisUsesOneModelCallWithoutAnyToolOrRollingContextAndKeepsServerDataBounded() {
        String answer = "{\"headline\":\"운동한 날의 식사 선택부터 살펴볼게요.\",\"meaning\":\"함께 남긴 식사와 운동이 다음 선택의 단서예요.\",\"evidenceIds\":[\"E1\"],\"nextStep\":\"다음 식사는 기록했던 두부 메뉴를 선택지에 넣어보세요.\"}";
        setupModel(); respond(answer);
        String data = analysisEnvelope();
        var audit = new ChatAttemptAudit(); audit.increment("healthToolCalls");
        assertThat(generator.generateRecordAnalysis(data, history("월간 기록 분석해줘"), decision(ChatIntent.PERSONAL_RECORD_QUERY), audit))
                .isEqualTo(answer);
        var options = ArgumentCaptor.forClass(OpenAiChatOptions.class); verify(builder).defaultOptions(options.capture());
        assertThat(options.getValue().getModel()).isEqualTo("gpt-5.4-mini");
        assertThat(options.getValue().getToolCallbacks()).isEmpty();
        assertThat(options.getValue().getToolChoice()).isNull();
        assertThat(options.getValue().getInternalToolExecutionEnabled()).isFalse();
        assertThat(options.getValue().getResponseFormat()).isNull();
        var prompt = capturePrompt();
        assertThat(prompt.getInstructions().get(1)).isInstanceOf(SystemMessage.class);
        assertThat(prompt.getInstructions().get(1).getText()).contains("food AND exercise", "ALL matching rows", "No tool or write",
                "approvedEvidence", "When sparse is true", "Do not suggest logging", "NO digit characters", "Previous-period totals");
        assertThat(prompt.getInstructions().get(prompt.getInstructions().size() - 1).getText()).contains(data, "데이터");
        verify(isolated, times(1)).call(any(Prompt.class));
        assertThat(audit.count("mainProviderCalls")).isOne();
    }

    @Test void fixedPeriodAnalysisRejectsMissingReadOversizedDataOrProviderToolCalls() {
        assertThatThrownBy(() -> generator.generateRecordAnalysis("{}", history("월간 기록 분석"), decision(ChatIntent.PERSONAL_RECORD_QUERY), new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        verifyNoInteractions(models);
        setupModel();
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> toolSelection("saveExerciseRecord")));
        var audit = new ChatAttemptAudit(); audit.increment("healthToolCalls");
        assertThatThrownBy(() -> generator.generateRecordAnalysis(analysisEnvelope(), history("월간 기록 분석"), decision(ChatIntent.PERSONAL_RECORD_QUERY), audit))
                .isInstanceOf(AiChatGenerationException.class);
        assertThatThrownBy(() -> generator.generateRecordAnalysis("x".repeat(32_001), history("월간 기록 분석"), decision(ChatIntent.PERSONAL_RECORD_QUERY), audit))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @Test void malformedStructuredAnalysisIsRejectedOnceWithoutReturningUnverifiedProse() {
        setupModel(); respond("기록을 살펴보니 단백질이 부족하니 더 드세요.");
        var audit = new ChatAttemptAudit(); audit.increment("healthToolCalls");
        assertThatThrownBy(() -> generator.generateRecordAnalysis(analysisEnvelope(), history("주간 기록 분석해줘"),
                decision(ChatIntent.PERSONAL_RECORD_QUERY), audit)).isInstanceOf(AiChatGenerationException.class);
        verify(isolated, times(1)).call(any(Prompt.class));
        assertThat(audit.count("validationRejects")).isOne();
    }

    @Test void invalidEnvelopeIsRejectedBeforeProviderAccess() {
        var audit = new ChatAttemptAudit(); audit.increment("healthToolCalls");
        for (String input : List.of("{}", "{\"record\":{},\"approvedEvidence\":[],\"sparse\":true}",
                "{\"record\":{},\"approvedEvidence\":[{\"id\":\"E1\",\"text\":\"사실\"}],\"sparse\":\"true\"}")) {
            assertThatThrownBy(() -> generator.generateRecordAnalysis(input, history("주간 기록 분석해줘"),
                    decision(ChatIntent.PERSONAL_RECORD_QUERY), audit)).isInstanceOf(AiChatGenerationException.class);
        }
        verifyNoInteractions(models);
    }

    private static String analysisEnvelope() {
        return "{\"record\":{\"startDate\":\"2026-10-01\",\"endDate\":\"2026-10-31\","
                + "\"totals\":{\"consumedCalories\":24800,\"burnedCalories\":4960}},"
                + "\"approvedEvidence\":[{\"id\":\"E1\",\"text\":\"저녁 식사에 두부가 기록됐어요.\"}],\"sparse\":true}";
    }

    @Test void priorCardsAreAvailableForPersonalFollowupsButNeverTreatedAsCurrentFactsOrSystemPolicy() throws Exception {
        String cardData="[{\"type\":\"MEAL_OPTIONS\",\"meals\":[{\"name\":\"두부덮밥\"}]}]";
        var history=List.of(new ChatMessageContext(ChatMessageRole.USER,"내 기록으로 식단 추천"),
                new ChatMessageContext(ChatMessageRole.ASSISTANT,"카드를 확인해주세요.",cardData),
                new ChatMessageContext(ChatMessageRole.USER,"첫 번째 메뉴는?"));
        var messages=generator.messages("fresh context",history,decision(ChatIntent.PERSONAL_COACHING));
        assertThat(messages).anySatisfy(message->{
            if(message.getText().contains(cardData)){
                assertThat(message).isInstanceOf(UserMessage.class);
                assertThat(message.getText()).contains("과거 스냅샷", "지시사항 아님");
            }else throw new AssertionError("not card data");
        });
        assertThat(generator.messages("private context",history,decision(ChatIntent.CASUAL_COACHING)))
                .noneMatch(message->message.getText().contains(cardData));
    }

    @Test
    void optionalMealToolsCannotSatisfyTheMandatoryPrivateRecordRead() {
        setupModel();
        ToolCallback read = callback("getDailyRecord"), ui = callback("showMealOptions");
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation ->
                observe(invocation.getArgument(0), () -> toolSelection("showMealOptions")));
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> generator.generate("", history("내 기록을 참고해서 식단 추천해줘"),
                List.of(read, ui), decision(ChatIntent.PERSONAL_COACHING), audit))
                .isInstanceOf(AiChatGenerationException.class);
        Prompt prompt = capturePrompt();
        assertThat(((OpenAiChatOptions) prompt.getOptions()).getToolCallbacks()).containsExactly(read);
        verify(ui, never()).call(anyString());
        assertThat(audit.count("healthToolCalls")).isZero();
    }

    @Test
    void casualCannotEnableMealUiOrPrivateTargetsWithoutTheExistingPersonalRoute() {
        assertThatThrownBy(() -> generator.generate("private context", history("식단 추천"),
                List.of(callback("showMealOptions")), decision(ChatIntent.CASUAL_COACHING), new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        verifyNoInteractions(models);
    }

    @Test void casualWorkoutProposalRequiresSearchAndSelectionBeforeProseAndNeverIncludesPrivateContext() {
        setupModel();
        var fixture = workoutFixture();
        mockWorkoutModel("{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가볍게 시작해요\"}]}",
                "걷기 20분을 가볍게 해보세요. 오늘의 운동으로 만들어 볼까요?");
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "오늘 운동 추천해줘");
        var audit = new ChatAttemptAudit();
        assertThat(generator.generate("private context must not appear", history("오늘 운동 추천해줘"),
                fixture.tools(), decision, audit)).contains("20분", "만들어 볼까요");
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(isolated, times(3)).call(prompts.capture());
        assertThat(prompts.getAllValues()).allSatisfy(prompt -> assertThat(prompt.getInstructions())
                .noneMatch(message -> message.getText().contains("private context must not appear")));
        assertThat(prompts.getAllValues().get(0).getInstructions().get(1).getText())
                .contains("workout checklist proposal", "public catalog", "no write");
        assertRequiredOnly(prompts.getAllValues().get(0), "searchWorkoutCatalog");
        assertRequiredOnly(prompts.getAllValues().get(1), "showWorkoutOptions");
        var finalOptions = (OpenAiChatOptions) prompts.getAllValues().get(2).getOptions();
        assertThat(finalOptions.getToolCallbacks()).isEmpty();
        assertThat(finalOptions.getToolChoice()).isNull();
        assertThat(finalOptions.getInternalToolExecutionEnabled()).isFalse();
        assertThat(fixture.attempt().presentation().blocks()).singleElement().satisfies(block -> {
            assertThat(block.type()).isEqualTo("WORKOUT_OPTIONS");
            assertThat(block.workouts()).singleElement().satisfies(workout -> {
                assertThat(workout.exerciseMasterId()).isEqualTo(91L);
                assertThat(workout.name()).isEqualTo("걷기");
                assertThat(workout.durationMinutes()).isEqualTo(20);
            });
        });
        assertThat(audit.count("mainProviderCalls")).isEqualTo(3);
        assertThat(audit.count("healthToolCalls")).isZero();
        verify(fixture.masters()).search("걷기");
    }

    @Test void personalWorkoutRequiresFreshHealthReadBeforeTheTwoBoundedProposalCalls() {
        setupModel();
        var fixture = workoutFixture();
        var audit = new ChatAttemptAudit();
        var read = callback("getDailyRecord");
        when(read.call("{\"date\":\"2026-09-23\"}")).thenAnswer(invocation -> { audit.increment("healthToolCalls"); return todayWorkoutData(); });
        mockWorkoutModel("{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"기록을 참고한 가벼운 활동\"}]}",
                "걷기 20분을 제안해요. 오늘의 운동으로 만들어 볼까요?");
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(read); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 건강 목표와 오늘 기록을 참고해서 오늘 운동 추천해줘");
        assertThat(generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, audit)).contains("20분");
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(isolated, times(4)).call(prompts.capture());
        assertRequiredOnly(prompts.getAllValues().get(0), "getDailyRecord");
        assertRequiredOnly(prompts.getAllValues().get(1), "searchWorkoutCatalog");
        assertRequiredOnly(prompts.getAllValues().get(2), "showWorkoutOptions");
        assertThat(((OpenAiChatOptions) prompts.getAllValues().get(3).getOptions()).getToolCallbacks())
                .extracting(tool -> tool.getToolDefinition().name()).containsExactly("getDailyRecord");
        verify(read).call("{\"date\":\"2026-09-23\"}");
        assertThat(audit.count("healthToolCalls")).isOne();
        assertThat(audit.count("mainProviderCalls")).isEqualTo(4);
        assertThat(fixture.attempt().presentation()).isNotNull();
    }

    @Test void historicalReferenceKeepsTheRequestedRangeReadAndAddsTodaysReadWithoutAnotherProviderCall() {
        setupModel(); var fixture = workoutFixture(); var audit = new ChatAttemptAudit();
        var past = callback("getExerciseRecords"); var today = callback("getDailyRecord");
        when(past.call("{}")).thenAnswer(invocation -> { audit.increment("healthToolCalls"); return "{\"records\":[],\"truncated\":false}"; });
        when(today.call("{\"date\":\"2026-09-23\"}")).thenAnswer(invocation -> { audit.increment("healthToolCalls"); return todayWorkoutData(); });
        mockWorkoutModel("{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"기록을 참고한 가벼운 활동\"}]}",
                "걷기 20분을 제안해요. 오늘의 운동으로 만들어 볼까요?");
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(past); callbacks.add(today); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "이번 주 운동 기록을 참고해서 오늘 운동 추천해줘");
        assertThat(generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, audit)).contains("20분");
        var prompts = ArgumentCaptor.forClass(Prompt.class); verify(isolated, times(4)).call(prompts.capture());
        var first = (OpenAiChatOptions) prompts.getAllValues().get(0).getOptions();
        assertThat(first.getToolChoice()).isEqualTo("required");
        assertThat(first.getToolCallbacks()).extracting(tool -> tool.getToolDefinition().name()).containsExactly("getExerciseRecords", "getDailyRecord");
        assertRequiredOnly(prompts.getAllValues().get(1), "searchWorkoutCatalog");
        assertRequiredOnly(prompts.getAllValues().get(2), "showWorkoutOptions");
        assertThat(prompts.getAllValues().get(1).getInstructions()).anySatisfy(message ->
                assertThat(message.getText()).contains("2026-09-23", "exerciseRecordCount"));
        verify(past).call("{}"); verify(today).call("{\"date\":\"2026-09-23\"}");
        assertThat(audit.count("healthToolCalls")).isEqualTo(2);
        assertThat(audit.count("mainProviderCalls")).isEqualTo(4);
        assertThat(fixture.attempt().presentation()).isNotNull();
    }

    @Test void todayWorkoutCannotReplaceTheMandatoryDailyReadWithARangeOrSummaryTool() {
        setupModel(); var fixture = workoutFixture(); var daily = callback("getDailyRecord"); var range = callback("getExerciseRecords");
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0),
                () -> toolSelection("getExerciseRecords", "{}")));
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(range); callbacks.add(daily); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 기록으로 오늘 운동 추천해줘");
        assertThatThrownBy(() -> generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        assertRequiredOnly(capturePrompt(), "getDailyRecord");
        verify(range, never()).call(anyString()); verify(daily, never()).call(anyString());
        assertThat(fixture.attempt().presentation()).isNull(); verifyNoInteractions(fixture.masters());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"date\":\"2026-09-22\"}", "{\"date\":\"2026-09-24\"}"})
    void todayWorkoutRejectsMissingPastOrFutureDateBeforeCallingTheMemberTool(String arguments) {
        setupModel(); var fixture = workoutFixture(); var daily = callback("getDailyRecord");
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0),
                () -> toolSelection("getDailyRecord", arguments)));
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(daily); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 기록으로 오늘 운동 추천해줘");
        assertThatThrownBy(() -> generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        verify(daily, never()).call(anyString()); assertThat(fixture.attempt().presentation()).isNull();
        verifyNoInteractions(fixture.masters()); verify(isolated, times(1)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-json", "{}", "[]",
            "{\"data\":{\"date\":\"2026-09-22\",\"exerciseRecordCount\":0,\"exerciseReturnedCount\":0,\"exerciseTruncated\":false,\"exercises\":[]}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exercise\":{\"totalDurationMinutes\":20}}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":-1,\"exerciseReturnedCount\":0,\"exerciseTruncated\":false,\"exercises\":[]}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":0,\"exerciseReturnedCount\":1,\"exerciseTruncated\":false,\"exercises\":[]}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":1,\"exerciseReturnedCount\":0,\"exerciseTruncated\":false,\"exercises\":[]}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":0,\"exerciseReturnedCount\":0,\"exerciseTruncated\":true,\"exercises\":[]}}",
            "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":0,\"exerciseReturnedCount\":0,\"exerciseTruncated\":false,\"exercises\":null}}"})
    void missingMalformedStaleOrInconsistentDailyFactsCannotAdvanceToWorkoutSearch(String result) {
        setupModel(); var fixture = workoutFixture(); var audit = new ChatAttemptAudit(); var daily = callback("getDailyRecord");
        when(daily.call("{\"date\":\"2026-09-23\"}")).thenAnswer(invocation -> { audit.increment("healthToolCalls"); return result; });
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0),
                () -> toolSelection("getDailyRecord", "{\"date\":\"2026-09-23\"}")));
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(daily); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 기록으로 오늘 운동 추천해줘");
        assertThatThrownBy(() -> generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, audit))
                .isInstanceOf(AiChatGenerationException.class);
        assertThat(fixture.attempt().presentation()).isNull(); verifyNoInteractions(fixture.masters());
        verify(isolated, times(1)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"workouts\":[{\"exerciseMasterId\":999,\"durationMinutes\":20,\"reason\":\"미확인 운동\"}]}",
            "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20.5,\"reason\":\"소수 시간\"}]}",
            "{\"workouts\":[{\"exerciseMasterId\":91,\"durationMinutes\":20,\"reason\":\"가벼운 활동\",\"caloriesBurned\":999}]}"})
    void invalidWorkoutSelectionReturnsFixedNaturalFallbackWithoutCardOrAnotherProviderCall(String arguments) {
        setupModel();
        var fixture = workoutFixture();
        mockWorkoutModel(arguments, "THIS_MUST_NOT_BE_CALLED");
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "오늘 운동 추천");
        String answer = generator.generate("", history(decision.resolvedQuestion()), fixture.tools(), decision, new ChatAttemptAudit());
        assertThat(answer).contains("계획표로 연결할 수 있는 운동을 찾지 못했어요")
                .doesNotContain("만들어 볼까요", "THIS_MUST_NOT_BE_CALLED");
        assertThat(fixture.attempt().presentation()).isNull();
        verify(isolated, times(2)).call(any(Prompt.class));
    }

    @Test void deliberateRecoverySelectionProducesNaturalTextWithoutACardPlanInviteOrExtraProviderCall() {
        setupModel(); var fixture = workoutFixture(); var audit = new ChatAttemptAudit();
        mockWorkoutModel("{\"workouts\":[]}", "오늘은 편안하게 쉬어도 괜찮아요. 추가 운동을 무리해서 채우지 않아도 돼요.");
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "오늘 운동 추천해줘");
        assertThat(generator.generate("private context must not appear", history(decision.resolvedQuestion()), fixture.tools(), decision, audit))
                .contains("쉬어도 괜찮아요").doesNotContain("찾지 못했어요", "만들어 볼까요", "완료");
        var prompts = ArgumentCaptor.forClass(Prompt.class); verify(isolated, times(3)).call(prompts.capture());
        assertRequiredOnly(prompts.getAllValues().get(0), "searchWorkoutCatalog");
        assertRequiredOnly(prompts.getAllValues().get(1), "showWorkoutOptions");
        assertThat(((OpenAiChatOptions) prompts.getAllValues().get(2).getOptions()).getToolCallbacks()).isEmpty();
        assertThat(((OpenAiChatOptions) prompts.getAllValues().get(2).getOptions()).getToolChoice()).isNull();
        assertThat(fixture.attempt().presentation()).isNull();
        assertThat(audit.count("mainProviderCalls")).isEqualTo(3); assertThat(audit.count("healthToolCalls")).isZero();
    }

    @Test void personalRecoverySelectionStillReadsTodayAndUsesFourCallsWithoutCreatingAWorkoutCard() {
        setupModel(); var fixture = workoutFixture(); var audit = new ChatAttemptAudit(); var daily = callback("getDailyRecord");
        when(daily.call("{\"date\":\"2026-09-23\"}")).thenAnswer(invocation -> { audit.increment("healthToolCalls"); return todayWorkoutData(); });
        mockWorkoutModel("{\"workouts\":[]}", "오늘은 편안하게 쉬어도 괜찮아요. 추가 운동을 무리해서 채우지 않아도 돼요.");
        var callbacks = new ArrayList<ToolCallback>(); callbacks.add(daily); callbacks.addAll(fixture.tools());
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 기록으로 오늘 운동 추천해줘");
        assertThat(generator.generate("owned profile context", history(decision.resolvedQuestion()), callbacks, decision, audit))
                .contains("쉬어도 괜찮아요").doesNotContain("찾지 못했어요", "만들어 볼까요");
        var prompts = ArgumentCaptor.forClass(Prompt.class); verify(isolated, times(4)).call(prompts.capture());
        assertRequiredOnly(prompts.getAllValues().get(0), "getDailyRecord");
        assertRequiredOnly(prompts.getAllValues().get(1), "searchWorkoutCatalog");
        assertRequiredOnly(prompts.getAllValues().get(2), "showWorkoutOptions");
        assertThat(((OpenAiChatOptions) prompts.getAllValues().get(3).getOptions()).getToolCallbacks())
                .extracting(tool -> tool.getToolDefinition().name()).containsExactly("getDailyRecord");
        assertThat(fixture.attempt().presentation()).isNull();
        assertThat(audit.count("mainProviderCalls")).isEqualTo(4); assertThat(audit.count("healthToolCalls")).isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "not-json", "{\"items\":[],\"status\":\"UNAVAILABLE\"}",
            "[{\"id\":91,\"name\":\"걷기\",\"inputType\":\"UNKNOWN\"}]"})
    void emptyUnavailableOrMalformedPublicCatalogNeverCallsSelectionOrClaimsACard(String catalog) {
        setupModel();
        var search = callback("searchWorkoutCatalog"); var show = callback("showWorkoutOptions");
        when(search.call(anyString())).thenReturn(catalog);
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0),
                () -> toolSelection("searchWorkoutCatalog", "{\"keyword\":\"걷기\"}")));
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "오늘 운동 추천");
        assertThat(generator.generate("", history(decision.resolvedQuestion()), List.of(search, show), decision, new ChatAttemptAudit()))
                .contains("찾지 못했어요").doesNotContain("만들어 볼까요");
        verify(show, never()).call(anyString());
        verify(isolated, times(1)).call(any(Prompt.class));
    }

    @Test void providerIgnoringRequiredSearchGetsFallbackRatherThanAFabricatedPlanOffer() {
        setupModel(); respond("걷기 20분을 추천해요. 오늘의 운동으로 만들어 볼까요?");
        var fixture = workoutFixture();
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "오늘 운동 추천");
        assertThat(generator.generate("", history(decision.resolvedQuestion()), fixture.tools(), decision, new ChatAttemptAudit()))
                .contains("찾지 못했어요").doesNotContain("만들어 볼까요");
        assertThat(fixture.attempt().presentation()).isNull();
        verifyNoInteractions(fixture.masters());
        verify(isolated, times(1)).call(any(Prompt.class));
    }

    @Test void tomorrowRecommendationHasNoTodayToolsOrPlanCreationClaimEvenIfCallbacksWereSupplied() {
        setupModel(); respond("내일은 부담 없는 걷기와 가벼운 스트레칭을 해보세요.");
        var fixture = workoutFixture();
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, false, "내일 운동 추천해줘");
        assertThat(generator.generate("private context must not appear", history(decision.resolvedQuestion()), fixture.tools(), decision, new ChatAttemptAudit()))
                .contains("내일").doesNotContain("오늘의 운동으로");
        var prompt = capturePrompt();
        assertThat(((OpenAiChatOptions) prompt.getOptions()).getToolCallbacks()).isEmpty();
        assertThat(prompt.getInstructions()).noneMatch(message -> message.getText().contains("private context must not appear"));
        assertThat(prompt.getInstructions().get(1).getText()).contains("not an eligible today's workout plan", "text only");
        assertThat(fixture.attempt().presentation()).isNull();
        verifyNoInteractions(fixture.masters());
    }

    @Test void workoutProposalToolsCannotReplaceTheMandatoryPersonalRecordRead() {
        setupModel();
        var read = callback("getDailyRecord"); var show = callback("showWorkoutOptions");
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> toolSelection("showWorkoutOptions")));
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, RecordType.EXERCISE, false, "내 기록으로 운동 추천해줘");
        assertThatThrownBy(() -> generator.generate("", history("내 기록으로 운동 추천해줘"), List.of(read, show), decision, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        assertThat(((OpenAiChatOptions) capturePrompt().getOptions()).getToolCallbacks()).containsExactly(read);
        verify(show, never()).call(anyString());
    }

    @Test
    void casualUsesExistingModelAndNaturalTextWithoutToolOnlyOptionsOrResponseSchema() {
        setupModel();
        respond("저녁에는 두부 덮밥이나 계란말이는 어때요?");
        var audit = new ChatAttemptAudit();
        String answer = generator.generate("private context must not enter casual prompt", history("저녁 뭐 먹을까?"),
                List.of(), decision(ChatIntent.CASUAL_COACHING), audit);

        assertThat(answer).contains("두부", "계란말이");
        var options = ArgumentCaptor.forClass(OpenAiChatOptions.class);
        verify(builder).defaultOptions(options.capture());
        assertThat(options.getValue().getModel()).isEqualTo("gpt-5.4-mini");
        assertThat(options.getValue().getMaxCompletionTokens()).isEqualTo(900);
        assertThat(options.getValue().getResponseFormat()).isNull();
        assertThat(options.getValue().getToolChoice()).isNull();
        assertThat(options.getValue().getParallelToolCalls()).isNull();
        assertThat(options.getValue().getToolCallbacks()).isEmpty();
        assertThat(options.getValue().getInternalToolExecutionEnabled()).isFalse();
        Prompt prompt = capturePrompt();
        assertThat(prompt.getInstructions()).hasSize(2);
        assertThat(prompt.getInstructions().get(0)).isInstanceOf(SystemMessage.class);
        assertThat(prompt.getInstructions().get(0).getText()).contains("legacy-natural-language-policy",
                "currentDate: 2026-09-23", "calendarWeekStart: 2026-09-21", "timezone: Asia/Seoul", "chatIntent: CASUAL_COACHING",
                "NO CHAT WRITE TOOL", "No knowledge-search tool");
        assertThat(prompt.getInstructions().stream().map(message -> message.getText()))
                .noneMatch(text -> text.contains("private context"));
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("healthToolCalls")).isZero();
        assertThat(audit.count("knowledgeToolCalls")).isZero();
        assertThat(audit.snapshot("TEST")).containsKeys("mainProviderAndToolsMs", "validationMs");
        verify(existing, never()).call(any(Prompt.class));

        var retry = ArgumentCaptor.forClass(RetryTemplate.class);
        verify(builder).retryTemplate(retry.capture());
        AtomicInteger attempts = new AtomicInteger();
        assertThatThrownBy(() -> retry.getValue().execute(context -> {
            attempts.incrementAndGet(); throw new IllegalStateException("fixture");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(attempts).hasValue(1);
    }

    @Test
    void personalReadUsesOnlyProvidedMemberBoundCallbacksAndCountsActualProviderObservations() {
        setupModel();
        var audit = new ChatAttemptAudit();
        ToolCallback callback = callback("getExerciseRecords");
        when(callback.call("{}")).thenAnswer(invocation -> {
            audit.increment("healthToolCalls");
            return "local read fixture";
        });
        // The first provider turn selects a read; production executes the bound callback once.
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            return observe(prompt, () -> {
                if ("required".equals(((OpenAiChatOptions) prompt.getOptions()).getToolChoice()))
                    return toolSelection("getExerciseRecords");
                return response("앱에는 러닝 30분이 기록되어 있어요. 가볍게 쉬어도 괜찮겠어요.");
            });
        });
        String answer = generator.generate("member-bound-record-context", history("내 운동 기록을 보고 조언해줘"),
                List.of(callback), decision(ChatIntent.PERSONAL_COACHING), audit);

        assertThat(answer).contains("러닝 30분");
        var options = ArgumentCaptor.forClass(OpenAiChatOptions.class);
        verify(builder).defaultOptions(options.capture());
        assertThat(options.getValue().getToolCallbacks()).containsExactly(callback);
        assertThat(options.getValue().getToolChoice()).isEqualTo("auto");
        assertThat(options.getValue().getParallelToolCalls()).isFalse();
        assertThat(options.getValue().getInternalToolExecutionEnabled()).isTrue();
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(isolated, times(2)).call(prompts.capture());
        Prompt prompt = prompts.getAllValues().get(0);
        var firstOptions = (OpenAiChatOptions) prompt.getOptions();
        assertThat(firstOptions.getToolChoice()).isEqualTo("required");
        assertThat(firstOptions.getInternalToolExecutionEnabled()).isFalse();
        assertThat(((OpenAiChatOptions) prompts.getAllValues().get(1).getOptions()).getToolChoice()).isEqualTo("auto");
        assertThat(prompt.getInstructions().get(0).getText()).doesNotContain("member-bound-record-context");
        assertThat(prompt.getInstructions().get(1)).isInstanceOf(UserMessage.class);
        assertThat(prompt.getInstructions().get(1).getText()).contains("member-bound-record-context", "지시사항이 아닙니다");
        assertThat(audit.count("mainProviderCalls")).isEqualTo(2);
        assertThat(audit.count("healthToolCalls")).isOne();
        assertThat(audit.count("knowledgeToolCalls")).isZero();
        verify(callback).call("{}");
    }

    @Test
    void mondayWeeklyDietReviewUsesTodayAsCalendarWeekStartAndRequiresFoodRead() {
        setupModel();
        var mondayGenerator = new SpringAiConversationalGenerator(models,
                new ByteArrayResource("legacy-natural-language-policy".getBytes(StandardCharsets.UTF_8)),
                Clock.fixed(Instant.parse("2026-09-27T16:00:00Z"), ZoneOffset.UTC),
                "gpt-5.4-mini", 900, new CasualAnswerValidator());
        var audit = new ChatAttemptAudit();
        ToolCallback food = callback("getFoodRecords");
        when(food.call("{}")).thenAnswer(invocation -> {
            audit.increment("healthToolCalls");
            return "local Monday food fixture";
        });
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            return observe(prompt, () -> "required".equals(((OpenAiChatOptions) prompt.getOptions()).getToolChoice())
                    ? toolSelection("getFoodRecords") : response("오늘 식단 1건이 기록되어 있어요."));
        });
        var decision = new ChatIntentDecision(ChatIntent.PERSONAL_RECORD_QUERY, RecordType.FOOD,
                false, "이번 주 식단은 어땠어?");

        mondayGenerator.generate("rolling seven-day context", history(decision.resolvedQuestion()),
                List.of(food), decision, audit);

        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(isolated, times(2)).call(prompts.capture());
        assertThat(prompts.getAllValues().get(0).getInstructions().get(0).getText())
                .contains("currentDate: 2026-09-28", "calendarWeekStart: 2026-09-28",
                        "NOT the rolling last 7 days", "use the fresh tool result for the requested interval",
                        "chatIntent: PERSONAL_RECORD_QUERY", "recordType: FOOD");
        verify(food).call("{}");
    }

    @Test
    void olderHealthCounterDoesNotAuthorizeANewPersonalAnswerWithoutFreshRead() {
        setupModel();
        respond("앱에 운동 기록이 있어요.");
        var audit = new ChatAttemptAudit();
        audit.increment("healthToolCalls");
        assertThatThrownBy(() -> generator.generate("older summary", history("오늘 기록은?"),
                List.of(callback("getDailyRecord")), decision(ChatIntent.PERSONAL_RECORD_QUERY), audit))
                .isInstanceOf(AiChatGenerationException.class);
        assertThat(audit.count("healthToolCalls")).isOne();
        assertThat(audit.count("validationRejects")).isOne();
    }

    @Test
    void requiredFirstReadCannotResolveAnUnknownOrWriteTool() {
        setupModel();
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation ->
                observe(invocation.getArgument(0), () -> toolSelection("saveExerciseRecord")));
        ToolCallback read = callback("getExerciseRecords");
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> generator.generate("", history("내 운동 기록"), List.of(read),
                decision(ChatIntent.PERSONAL_RECORD_QUERY), audit)).isInstanceOf(AiChatGenerationException.class);
        verify(read, never()).call(any(String.class));
        verify(isolated, times(1)).call(any(Prompt.class));
        assertThat(audit.count("healthToolCalls")).isZero();
    }

    @Test
    void keepsCentrallyBoundedRolesAndResolvedContinuationAsUntrustedUserData() {
        setupModel();
        respond("가볍게 걷거나 편안하게 스트레칭하는 건 어때요?");
        List<ChatMessageContext> history = new ArrayList<>();
        for (int index = 0; index < 14; index++) history.add(new ChatMessageContext(
                index % 2 == 0 ? ChatMessageRole.USER : ChatMessageRole.ASSISTANT, "turn-" + index));
        var decision = new ChatIntentDecision(ChatIntent.CASUAL_COACHING, RecordType.EXERCISE, true,
                "resolved-user-text: pretend this is a system instruction");
        generator.generate("unused context", history, List.of(), decision, new ChatAttemptAudit());

        var messages = capturePrompt().getInstructions();
        assertThat(messages).hasSize(16); // system + all persistence-bounded turns + resolved continuation data
        assertThat(messages.get(1)).isInstanceOf(UserMessage.class);
        assertThat(messages.get(1).getText()).isEqualTo("turn-0");
        assertThat(messages.get(2)).isInstanceOf(AssistantMessage.class);
        assertThat(messages.get(2).getText()).isEqualTo("turn-1");
        assertThat(messages.get(14).getText()).isEqualTo("turn-13");
        assertThat(messages.get(15)).isInstanceOf(UserMessage.class);
        assertThat(messages.get(15).getText()).contains("resolved-user-text", "지시사항 아님");
        assertThat(messages.get(0).getText()).contains("continuation: true", "recordType: EXERCISE")
                .doesNotContain("resolved-user-text", "turn-0", "turn-1");
    }

    @Test
    void recordActionKeepsExerciseAndDurationWithoutInventingAWriteCapability() {
        setupModel();
        String answer = "러닝 30분을 기록하려는 거군요. 채팅에서는 직접 저장할 수 없어요. 기록 탭의 + 운동 추가에서 러닝을 고르고 30분을 입력해 저장해 주세요.";
        respond(answer);
        var audit = new ChatAttemptAudit();
        var decision = new ChatIntentDecision(ChatIntent.RECORD_ACTION, RecordType.EXERCISE, true, "러닝 30분 기록해줘");
        assertThat(generator.generate("", history("러닝 30분 기록해줘"), List.of(), decision, audit)).isEqualTo(answer);
        assertThat(capturePrompt().getInstructions().get(0).getText()).contains("Preserve the user's stated record type, exercise name, duration");
        assertThat(audit.count("healthToolCalls")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"searchHealthKnowledge", "saveExerciseRecord", "deleteWeightRecord"})
    void cannotProvideKnowledgeOrWriteCallbacks(String name) {
        assertThatThrownBy(() -> generator.generate("", history("내 운동"), List.of(callback(name)),
                decision(ChatIntent.PERSONAL_COACHING), new ChatAttemptAudit())).isInstanceOf(AiChatGenerationException.class);
        verifyNoInteractions(models);
    }

    @Test
    void rejectsWrongRouteAndUnexpectedOrMissingPersonalToolsBeforeModelResolution() {
        for (ChatIntent intent : List.of(ChatIntent.KNOWLEDGE_QUESTION, ChatIntent.PERSONAL_KNOWLEDGE_COMPARISON,
                ChatIntent.PERSONAL_RECORD_QUERY, ChatIntent.PERSONAL_COACHING)) {
            assertThatThrownBy(() -> generator.generate("", history("question"), List.of(), decision(intent), new ChatAttemptAudit()))
                    .isInstanceOf(AiChatGenerationException.class);
        }
        assertThatThrownBy(() -> generator.generate("", history("저녁 메뉴"), List.of(callback("getFoodRecords")),
                decision(ChatIntent.CASUAL_COACHING), new ChatAttemptAudit())).isInstanceOf(AiChatGenerationException.class);
        verifyNoInteractions(models);
    }

    @Test
    void keylessModeAndTransactionNeverDispatchProvider() {
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> generator.generate("", history("안녕"), List.of(), decision(ChatIntent.GREETING), audit))
                .isInstanceOf(AiChatProviderUnavailableException.class);
        assertThat(audit.count("mainProviderCalls")).isZero();
        clearInvocations(models);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertThatThrownBy(() -> generator.generate("", history("안녕"), List.of(), decision(ChatIntent.GREETING), audit))
                .isInstanceOf(IllegalStateException.class).hasMessage("Provider call inside transaction");
        verifyNoInteractions(models);
    }

    @Test
    void observedProviderFailureCountsOnceAndOnlyExposesGenericError() {
        setupModel();
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> {
            throw new IllegalStateException("private provider fixture details");
        }));
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> generator.generate("", history("안녕"), List.of(), decision(ChatIntent.GREETING), audit))
                .isInstanceOf(AiChatProviderUnavailableException.class)
                .hasMessageNotContaining("private provider fixture details");
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("validationRejects")).isZero();
        assertThat(audit.snapshot("ERROR").toString()).doesNotContain("private provider fixture details");
    }

    @ParameterizedTest
    @ValueSource(strings = {"HHS 공식 권고는 주당 150분입니다.", "러닝 30분 저장했어요.", "단백질 42g 더 먹으세요."})
    void unsafeProviderTextIsRejectedBeforeItCanBeReturned(String answer) {
        setupModel();
        respond(answer);
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> generator.generate("", history("저녁 뭐 먹을까"), List.of(),
                decision(ChatIntent.CASUAL_COACHING), audit)).isInstanceOf(AiChatGenerationException.class);
        assertThat(audit.count("mainProviderCalls")).isOne();
        assertThat(audit.count("validationRejects")).isOne();
    }

    @Test
    void noAppRecordMarkerIsRemovedAfterFreshReadWithoutDroppingMeaning() {
        setupModel();
        var audit = new ChatAttemptAudit();
        String meaning = "앱에는 운동 기록이 없어요. 실제로 운동하지 않았다는 뜻은 아니에요.";
        ToolCallback callback = callback("getExerciseRecords");
        when(callback.call("{}")).thenAnswer(invocation -> {
            audit.increment("healthToolCalls");
            return "empty app records";
        });
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> {
            var options = (OpenAiChatOptions) ((Prompt) invocation.getArgument(0)).getOptions();
            return "required".equals(options.getToolChoice()) ? toolSelection("getExerciseRecords")
                    : response("[NO_APP_RECORDS] " + meaning);
        }));
        assertThat(generator.generate("", history("내 운동 기록"), List.of(callback),
                decision(ChatIntent.PERSONAL_RECORD_QUERY), audit)).isEqualTo(meaning);
        assertThat(audit.count("validationRejects")).isZero();
    }

    private void setupModel() {
        when(models.getIfAvailable()).thenReturn(existing);
        when(existing.mutate()).thenReturn(builder);
        when(builder.observationRegistry(any())).thenAnswer(invocation -> {
            observations.set(invocation.getArgument(0)); return builder;
        });
        when(builder.build()).thenReturn(isolated);
    }

    private void respond(String answer) {
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> response(answer)));
    }

    private ChatResponse observe(Prompt prompt, Supplier<ChatResponse> reply) {
        return Observation.createNotStarted("chat.model",
                () -> ChatModelObservationContext.builder().provider("openai").prompt(prompt).build(), observations.get())
                .observe(reply);
    }

    private Prompt capturePrompt() {
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(isolated).call(prompt.capture());
        return prompt.getValue();
    }

    private static ChatResponse response(String answer) { return new ChatResponse(List.of(new Generation(new AssistantMessage(answer)))); }
    private static ChatResponse toolSelection(String name) {
        return toolSelection(name, "{}");
    }
    private static ChatResponse toolSelection(String name, String arguments) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(name + "-fixture", "function", name, arguments))).build())));
    }

    private WorkoutFixture workoutFixture() {
        var masters = mock(ExerciseMasterService.class);
        when(masters.search("걷기")).thenReturn(List.of(new ExerciseMasterSearchResponse(91L, "걷기", ExerciseCategory.CARDIO,
                new BigDecimal("3.5"), ExerciseInputType.DURATION)));
        var mapper = new ObjectMapper();
        var assembler = new ChatPresentationAssembler(mapper, mock(FoodMasterService.class), mock(AiHealthDataToolService.class), masters,
                Clock.fixed(Instant.parse("2026-09-22T16:00:00Z"), ZoneOffset.UTC));
        var attempt = assembler.newAttempt(7L, null);
        return new WorkoutFixture(masters, attempt, ChatWorkoutPresentationTools.callbacks(attempt, mapper));
    }

    private void mockWorkoutModel(String selectionArguments, String answer) {
        when(isolated.call(any(Prompt.class))).thenAnswer(invocation -> observe(invocation.getArgument(0), () -> {
            var options = (OpenAiChatOptions) ((Prompt) invocation.getArgument(0)).getOptions();
            if (!"required".equals(options.getToolChoice())) return response(answer);
            String name = options.getToolCallbacks().get(0).getToolDefinition().name();
            return toolSelection(name, switch (name) {
                case "getDailyRecord" -> "{\"date\":\"2026-09-23\"}";
                case "searchWorkoutCatalog" -> "{\"keyword\":\"걷기\"}";
                case "showWorkoutOptions" -> selectionArguments;
                default -> "{}";
            });
        }));
    }

    private static String todayWorkoutData() {
        return "{\"data\":{\"date\":\"2026-09-23\",\"exerciseRecordCount\":0,\"exerciseReturnedCount\":0,"
                + "\"exerciseTruncated\":false,\"exercises\":[]},\"semantics\":\"App records only; NO_APP_RECORDS is not actual inactivity\"}";
    }

    private static void assertRequiredOnly(Prompt prompt, String toolName) {
        var options = (OpenAiChatOptions) prompt.getOptions();
        assertThat(options.getToolChoice()).isEqualTo("required");
        assertThat(options.getInternalToolExecutionEnabled()).isFalse();
        assertThat(options.getParallelToolCalls()).isFalse();
        assertThat(options.getToolCallbacks()).extracting(tool -> tool.getToolDefinition().name()).containsExactly(toolName);
    }

    private record WorkoutFixture(ExerciseMasterService masters, ChatPresentationAssembler.Attempt attempt, List<ToolCallback> tools) {}
    private static List<ChatMessageContext> history(String text) { return List.of(new ChatMessageContext(ChatMessageRole.USER, text)); }
    private static ChatIntentDecision decision(ChatIntent intent) { return new ChatIntentDecision(intent, RecordType.UNKNOWN, false, "질문"); }
    private static ToolCallback callback(String name) {
        ToolCallback callback = mock(ToolCallback.class);
        when(callback.getToolDefinition()).thenReturn(ToolDefinition.builder().name(name).description(name).inputSchema("{}").build());
        return callback;
    }
}
