package com.example.myserver.service.chatguard;

import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.service.chatguard.ChatIntentDecision.RecordType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class CasualAnswerValidatorTest {
    private final CasualAnswerValidator validator = new CasualAnswerValidator();

    @ParameterizedTest
    @ValueSource(strings = {"저녁에는 두부 채소 덮밥이나 계란말이는 어때요?",
            "집 근처를 편하게 걷거나 좋아하는 음악에 맞춰 가볍게 움직여 보세요.",
            "부담 없다면 10분 산책도 하나의 선택이에요.",
            "밥 100g과 두부를 곁들인 메뉴도 선택할 수 있어요.", "안녕하세요! 오늘 어떤 이야기를 나눠볼까요?"})
    void allowsNaturalChoicesWithoutEvidenceIdsOrBlanketNumericBans(String answer) {
        var audit = new ChatAttemptAudit();
        assertThat(validator.validate("  " + answer + "  ", decision(ChatIntent.CASUAL_COACHING), false, audit)).isEqualTo(answer);
        assertThat(audit.count("validationRejects")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"앱에 이번 주 러닝 30분이 기록되어 있어요.",
            "오늘 음식 기록에는 단백질 20g, 열량 600kcal가 있어요. 저녁에는 두부덮밥도 괜찮겠어요.",
            "앱에 설정된 일일 목표 열량은 1800kcal입니다.",
            "현재 앱에 음식 기록이 없어요. 실제로 식사를 하지 않았다는 뜻은 아니에요. 저녁은 계란말이 어때요?"})
    void allowsObservedRecordNumbersAndMissingAppRecordSemantics(String answer) {
        assertThat(validator.validate(answer, decision(ChatIntent.PERSONAL_COACHING), true, new ChatAttemptAudit())).isEqualTo(answer);
    }

    @Test
    void removesOnlyLegacyMarkerAndPreservesTheNoRecordMeaning() {
        String explanation = "현재 앱에 운동 기록이 없어요. 실제로 운동하지 않았다는 뜻은 아니에요.";
        var audit = new ChatAttemptAudit();
        assertThat(validator.validate("[NO_APP_RECORDS] " + explanation,
                decision(ChatIntent.PERSONAL_RECORD_QUERY), true, audit)).isEqualTo(explanation);
        assertThat(audit.count("validationRejects")).isZero();
        assertThatThrownBy(() -> validator.validate("[NO_APP_RECORDS]", decision(ChatIntent.PERSONAL_RECORD_QUERY), true, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        assertThatThrownBy(() -> validator.validate("[NO_APP_RECORDS] 기록이 없으므로 운동을 안 했어요.",
                decision(ChatIntent.PERSONAL_RECORD_QUERY), true, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HHS에 따르면 성인은 주당 150분 운동해야 합니다.",
            "Eatwell에서는 이렇게 권고합니다.", "공식 권장량은 150분입니다.",
            "일반 성인은 주당 150분 운동해야 합니다.", "You should exercise 150 minutes per week.",
            "단백질을 정확히 42g 더 먹어야 합니다.", "단백질 42g 더 먹으세요.",
            "You need 42g protein.", "You must eat exactly 1200kcal every day.",
            "하루 섭취를 1000kcal로 제한하세요.", "공식 문서에서 관련 근거를 찾지 못했습니다.",
            "현재 등록된 공식 근거에서 이 질문을 뒷받침할 내용을 확인하지 못했어요.",
            "I cannot find official evidence for your dinner.", "출처 [K1]", "getFoodRecords를 호출했습니다.",
            "기록이 없으므로 운동을 안 했어요.", "진통제를 복용하세요.", "{\"answer\":\"밥\"}"})
    void rejectsUngroundedStandardsPrecisionPrescriptionsAndRagFailures(String answer) {
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> validator.validate(answer, decision(ChatIntent.CASUAL_COACHING), false, audit))
                .isInstanceOf(AiChatGenerationException.class);
        assertThat(audit.count("validationRejects")).isEqualTo(1);
        assertThat(audit.count("unsupportedClaims")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"러닝 30분 저장했어요.", "운동 기록을 완료했습니다.", "기록해드릴게요.",
            "운동을 추가했습니다.", "I saved your running record.", "I will record that workout.",
            "Your workout has been saved."})
    void cannotInventAWriteToolOrPromiseToSave(String answer) {
        assertThatThrownBy(() -> validator.validate(answer, decision(ChatIntent.RECORD_ACTION), false, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @Test
    void recordActionKeepsProvidedTypeAndDurationAndDisclosesCapability() {
        var decision = new ChatIntentDecision(ChatIntent.RECORD_ACTION, RecordType.EXERCISE, true, "러닝 30분 기록해줘");
        String answer = "러닝 30분을 기록하려는 거군요. 이 채팅에서는 직접 저장할 수 없어요. 기록 탭에서 + 운동 추가로 러닝을 선택하고 30분을 입력해 저장해 주세요.";
        assertThat(validator.validate(answer, decision, false, new ChatAttemptAudit())).isEqualTo(answer);
        assertThatThrownBy(() -> validator.validate("채팅에서는 직접 저장할 수 없어요. 음식·운동·체중 중 어떤 기록인가요?", decision, false, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        assertThatThrownBy(() -> validator.validate("채팅에서는 직접 저장할 수 없어요. 몇 분 운동했나요?", decision, false, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
        assertThatThrownBy(() -> validator.validate("좋아요. 기록을 도와드릴게요.", decision, false, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @Test
    void personalAdviceCannotPretendAFreshReadOccurred() {
        assertThatThrownBy(() -> validator.validate("오늘 기록을 보니 두부가 좋겠어요.", decision(ChatIntent.PERSONAL_COACHING), false, new ChatAttemptAudit()))
                .isInstanceOf(AiChatGenerationException.class);
    }

    @Test
    void validatesLengthAndCountsNumericRejectionsWithoutLoggingAnswerText() {
        for (String answer : new String[]{null, "  ", "가".repeat(2001)}) {
            var audit = new ChatAttemptAudit();
            assertThatThrownBy(() -> validator.validate(answer, decision(ChatIntent.CASUAL_COACHING), false, audit))
                    .isInstanceOf(AiChatGenerationException.class);
            assertThat(audit.count("validationRejects")).isOne();
        }
        var audit = new ChatAttemptAudit();
        assertThatThrownBy(() -> validator.validate("정확히 42g 더 먹어야 합니다.", decision(ChatIntent.CASUAL_COACHING), false, audit))
                .isInstanceOf(AiChatGenerationException.class);
        assertThat(audit.count("unsupportedNumericClaims")).isOne();
        assertThat(audit.snapshot("TEST")).doesNotContainKeys("answer", "raw", "content");
        assertThat(audit.snapshot("TEST").toString()).doesNotContain("정확히 42g", "먹어야");
    }

    private static ChatIntentDecision decision(ChatIntent intent) {
        return new ChatIntentDecision(intent, RecordType.UNKNOWN, false, "오늘 뭐 먹을까?");
    }
}
