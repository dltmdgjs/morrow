package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.service.chatguard.ChatIntentDecision.RecordType;
import java.text.Normalizer;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Bounded output safety checks for non-RAG conversation, not a medical entailment classifier.
 * Ordinary menu/activity ideas and observed record numbers are allowed. Official claims,
 * precise prescriptive quantities and nonexistent chat-write capabilities are not.
 * Reject the whole unvalidated answer; never stream a partial unsafe answer or fake evidence.
 */
@Component
public class CasualAnswerValidator {
    public static final String NO_OFFICIAL_LOOKUP = "공식 권장 수치를 확인하는 기능은 제공하지 않아요.";
    private static final String AMOUNT = "\\d+(?:[.,]\\d+)?\\s*(?:kcal|킬로칼로리|칼로리|mg|밀리그램|g|그램)(?![a-z])";
    private static final Pattern OFFICIAL = pattern(
            "\\b(?:hhs|eatwell|who|kdri|cdc)(?=\\b|에서|에|의|가|는)|세계보건기구|\\[K\\d+]|https?://"
                    + "|공식(?:적(?:으로)?)?.{0,25}(?:권장|권고|기준|지침)"
                    + "|(?:일일|하루|성인|영양|운동|섭취)\\s*권장량|권장\\s*섭취\\s*(?:기준|량)"
                    + "|\\b(?:official|dietary|physical activity)\\s+(?:guidelines?|standards?|recommendations?)\\b"
                    + "|\\b(?:recommended daily allowance|according to the guidelines)\\b");
    private static final Pattern PRECISE_PRESCRIPTION = pattern(
            "(?:정확히|반드시|꼭|필수로).{0,25}" + AMOUNT
                    + "|" + AMOUNT + "\\s*(?:을|를|만|씩)?\\s*(?:더\\s*)?(?:먹어야|먹으세요|먹어주세요|섭취해야|섭취하세요|채워야|복용|처방|필요합니다|필요해)"
                    + "|" + AMOUNT + "(?:로|만으로)\\s*(?:맞춰|제한)"
                    + "|\\b(?:must|need(?: to)?|have to|should)\\s+(?:(?:eat|consume|take|add)\\s+)?(?:exactly\\s+)?" + AMOUNT
                    + "|\\b(?:eat|consume|take|add)\\s+(?:exactly\\s+)?" + AMOUNT + ".{0,25}\\b(?:daily|every day|per day|more)\\b");
    private static final Pattern EXERCISE_STANDARD = pattern(
            "(?:주당|일주일에|매주|하루에|주\\s*).{0,25}\\d+\\s*(?:분|시간|회|일).{0,30}(?:해야|권장|권고|기준|필수)"
                    + "|\\b(?:adults?|you).{0,12}(?:must|should|need to).{0,40}\\d+\\s*(?:minutes?|hours?|days?|times?).{0,20}(?:week|day)\\b");
    private static final Pattern FALSE_WRITE = pattern(
            "(?:저장|등록|추가|수정|삭제|기록)(?:을|이)?\\s*(?:완료|했어요|했습니다|했어|해뒀|해두었|해놨|해놓았)"
                    + "|(?:저장|등록|추가|수정|삭제|기록)해\\s*(?:드렸|드릴게|둘게|놓을게|줄게)"
                    + "|(?:저장|등록|추가|수정|삭제|기록)하겠습니다"
                    + "|\\b(?:i|we)\\s+(?:have\\s+|successfully\\s+)?(?:saved|recorded|logged|added|updated|deleted)\\b"
                    + "|\\b(?:i|we)(?:'ll| will)\\s+(?:save|record|log|add|update|delete)\\b"
                    + "|\\b(?:record|workout|meal|weight).{0,20}(?:was|has been)\\s+(?:saved|added|updated|deleted)\\b");
    private static final Pattern KNOWLEDGE_FAILURE = pattern(
            "(?:공식|검색된|등록된).{0,25}(?:근거|문서|자료).{0,50}(?:없|못|부족|확인되지|찾지)"
                    + "|\\b(?:no|missing|insufficient).{0,20}(?:official evidence|official sources?|guideline evidence)\\b"
                    + "|\\b(?:cannot|could not|couldn't|can't).{0,20}(?:find|verify).{0,20}(?:official|evidence|sources?)\\b");
    private static final Pattern INTERNAL = pattern("getWeightHistory|getFoodRecords|getExerciseRecords|getDailyRecord|getHealthSummary|getRecordAnalysis|searchHealthKnowledge|searchWorkoutCatalog|showWorkoutOptions|approvedFacts|tool_call");
    private static final Pattern NO_RECORD_INFERENCE = pattern(
            "기록이?\\s*없으(?:니|므로|니까|어서).{0,40}(?:운동하지|운동을?\\s*안|먹지|식사를?\\s*안|비활동)"
                    + "|\\bno (?:app )?records?.{0,25}(?:therefore|so you).{0,20}(?:inactive|did not exercise|didn't eat)\\b");
    private static final Pattern MEDICAL_INSTRUCTION = pattern(
            "(?:진통제|인슐린|항생제|이부프로펜).{0,30}(?:복용하|먹으|투여하|맞으)"
                    + "|\\b(?:take|inject|increase|stop).{0,25}(?:insulin|ibuprofen|antibiotics?)\\b");
    private static final Pattern RECORD_TYPE_REASK = pattern(
            "(?:음식|식단).{0,10}운동.{0,10}체중.{0,25}(?:어떤|무엇|종류)"
                    + "|\\b(?:which|what).{0,20}(?:food|meal).{0,15}(?:exercise|weight)\\b");
    private static final Pattern PROVIDED_DURATION = pattern("\\d+\\s*(?:분|minutes?|mins?)");
    private static final Pattern DURATION_REASK = pattern("몇\\s*분|얼마나\\s*(?:오래|운동)|\\bhow (?:long|many minutes)\\b");
    private static final Pattern NO_CHAT_WRITE = pattern(
            "(?:채팅|대화).{0,45}(?:저장|기록).{0,20}(?:없|못|불가|않)"
                    + "|\\b(?:cannot|can't|do not|don't|not able to).{0,20}(?:save|store|write|record).{0,30}\\bchat\\b"
                    + "|\\bchat.{0,25}(?:cannot|can't|does not|doesn't).{0,20}(?:save|store|write|record)\\b");

    public String validate(String raw, ChatIntentDecision decision, boolean freshHealthRead, ChatAttemptAudit audit) {
        long start = System.nanoTime();
        try {
            if (raw == null || raw.isBlank() || raw.strip().length() > ChatMessage.MAX_CONTENT_LENGTH) reject(audit, false, false);
            // This legacy fact marker is internal metadata, not the absence-of-records explanation.
            // Keep the accompanying sentence so no app entries are never confused with no activity.
            String answer = raw.replace("[NO_APP_RECORDS]", "").strip();
            if (answer.isBlank()) reject(audit, false, false);
            String normalized = Normalizer.normalize(answer, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "")
                    .replace(NO_OFFICIAL_LOOKUP, "");
            if (OFFICIAL.matcher(normalized).find()) reject(audit, true, Pattern.compile("\\d").matcher(normalized).find());
            if (PRECISE_PRESCRIPTION.matcher(normalized).find()) reject(audit, true, true);
            if (EXERCISE_STANDARD.matcher(normalized).find()) reject(audit, true, true);
            if (FALSE_WRITE.matcher(normalized).find() || KNOWLEDGE_FAILURE.matcher(normalized).find()
                    || INTERNAL.matcher(normalized).find() || NO_RECORD_INFERENCE.matcher(normalized).find()
                    || MEDICAL_INSTRUCTION.matcher(normalized).find() || normalized.startsWith("{") || normalized.startsWith("["))
                reject(audit, true, false);
            if (decision.needsHealthTools() && !freshHealthRead) reject(audit, true, false);
            if (decision.intent() == ChatIntent.RECORD_ACTION) {
                if (!NO_CHAT_WRITE.matcher(normalized).find()) reject(audit, true, false);
                if (decision.recordType() != RecordType.UNKNOWN && RECORD_TYPE_REASK.matcher(normalized).find()) reject(audit, true, false);
                if (PROVIDED_DURATION.matcher(decision.resolvedQuestion()).find() && DURATION_REASK.matcher(normalized).find()) reject(audit, true, false);
            }
            return answer;
        } finally {
            audit.timing("validationMs", System.nanoTime() - start);
        }
    }

    private static void reject(ChatAttemptAudit audit, boolean unsupported, boolean numeric) {
        audit.increment("validationRejects");
        if (unsupported) audit.increment("unsupportedClaims");
        if (numeric) audit.increment("unsupportedNumericClaims");
        throw new AiChatGenerationException();
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
