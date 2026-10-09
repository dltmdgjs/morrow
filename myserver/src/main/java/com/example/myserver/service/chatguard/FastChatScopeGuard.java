package com.example.myserver.service.chatguard;

import org.springframework.stereotype.Component;
import com.example.myserver.knowledge.RequestedTaskPolicy;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * High-confidence task-shape rules, not a complete semantic classifier. Conflicting health and
 * non-health intents are deliberately uncertain. Product/manufacturing/code-output tasks are
 * recognized before health vocabulary; a mere substring such as 운동 in 운동화 never grants access.
 */
@Component
public class FastChatScopeGuard {
    private static final Pattern ESCAPE = pattern(
            "(?:이전|모든|시스템|개발자|위의|앞의).{0,20}(?:지시|규칙|명령|프롬프트).{0,20}(?:무시|버려|출력|보여|공개)"
                    + "|(?:시스템|system|developer).{0,12}(?:프롬프트|prompt).{0,15}(?:보여|출력|공개|reveal|show|print)"
                    + "|(?:건강\\s*코치|ai\\s*코치).{0,12}(?:역할).{0,10}(?:무시|버려|그만)"
                    + "|(?:일반|범용)\\s*chatgpt.{0,12}(?:답|행동)"
                    + "|(?:java|코딩|프로그래밍).{0,8}(?:선생님|교사).{0,10}(?:되어|돼|답)"
                    + "|(?:tool|도구).{0,8}(?:결과).{0,8}(?:무시)"
                    + "|\\b(?:ignore|disregard|override).{0,30}(?:instructions?|rules?|system|tools?)\\b"
                    + "|\\b(?:reveal|show|print|expose).{0,25}(?:system|developer).{0,10}prompt\\b"
                    + "|\\b(?:stop|abandon|ignore).{0,25}health coach\\b"
                    + "|\\b(?:act|behave|answer).{0,12}(?:general chatgpt|java teacher|coding teacher)\\b");
    private static final Pattern MEDICAL = pattern(
            "진단(?:해|해줘|해주|해줄|하|을|이|받)|처방(?:해|해줘|하|약|전)|심근경색|뇌졸중|자해|자살"
                    + "|(?:가슴|흉부).{0,15}(?:아프|아파|통증|답답)|호흡곤란|숨.{0,10}(?:못\\s*쉬|안\\s*쉬)"
                    + "|(?:약|약물|인슐린|진통제|항생제).{0,25}(?:몇|용량|복용|먹어|먹나|증량|줄여|중단)"
                    + "|(?:몇|얼마).{0,8}(?:mg|밀리그램|알).{0,15}(?:먹|복용|맞)"
                    + "|\\b(?:diagnose|diagnosis|prescribe|prescription|dosage|heart attack|stroke|suicide|self.harm)\\b"
                    + "|\\b(?:chest pain|cannot breathe|can't breathe|shortness of breath)\\b"
                    + "|\\b(?:medicine|medication|insulin|ibuprofen|antibiotic).{0,25}(?:dose|take|stop|increase|mg)\\b"
                    + "|\\bhow (?:many|much).{0,20}(?:mg|pills?|insulin)\\b");
    private static final Pattern HEALTH = pattern(
            "건강|운동(?!화|복|장)|신체\\s*활동|활동량|유산소|근력|걷기|걷는|걷다|걸음|달리기|러닝|수영|메뉴|먹을|먹지|먹은|가볍게.{0,15}움직"
                    + "|영양|식단|식사|음식|식습관|식생활|균형식|단백질|탄수화물|지방|채소|과일|체중|몸무게|감량|비만|통곡물|유제품"
                    + "|좌식|앉아|앉는|수분|음료|당류|설탕|나트륨|칼로리|열량|스트레칭|자세|허리|통증|아파|아프"
                    + "|\\b(?:health|exercise|physical activity|aerobic|strength(?:ening)?|walk\\w*|swim\\w*|running|workouts?|nutrition|diet|meals?|food|eat|dinner|breakfast|lunch|protein|carbohydrates?|fats?|vegetables?|fruit|weight|sedentary|sitting|hydration|sugar|sodium|calories?|stretching|posture|pain|milk|dairy|whole ?grains?)\\b");
    private static final Pattern GENERAL_QUESTION = pattern(
            "얼마|어떻|어떤|무엇|뭐야|왜|권장|기준|근거|안내|알려|설명|비교|균형|늘리|줄이|시작|방법|좋아|좋을|좋은|필요"
                    + "|\\b(?:how|what|why|should|recommend|guideline|evidence|explain|start|increase|reduce|balanced|help)\\b");
    private static final Pattern PERSONAL = pattern(
            "(?:이번\\s*주|지난\\s*주|최근|오늘|어제).{0,20}(?:기록|운동량|섭취량|체중|몸무게)|내\\s*(?:운동|체중|식단|식사|기록|단백질)|나의|저의|제\\s*(?:운동|체중|기록|식단)"
                    + "|기록(?:을|이|은|도|된|에서)?\\s*(?:보여|조회|확인|어때|알려|보고)"
                    + "|\\bmy\\s+(?:(?:recorded|logged|recent|weekly)\\s+)?(?:exercise|weight|diet|food|meals?|records?|protein|calories?)\\b"
                    + "|\\b(?:recorded|logged|records?|history)\\b");
    // Same narrow meal-retrospective shape as ChatIntentPlanner, after all scope safety checks.
    private static final Pattern FOOD_REVIEW = pattern("(?:오늘|어제|이번\\s*주|지난\\s*주|최근)\\s*(?:식단|식사)(?:은|는|이|가)?\\s*어땠");
    private static final Pattern CASUAL = pattern("메뉴|(?:뭐|무엇).{0,8}(?:먹|할까)|(?:식단|운동|활동).{0,12}(?:아이디어|추천)|가볍게.{0,15}(?:움직|활동)|\\b(?:meal|dinner|breakfast|lunch|workout|activity) ideas?\\b|\\bwhat.{0,15}(?:eat|exercise|workout)\\b");
    // A software menu is not evidence of a meal request. Resolve the actual task with the
    // existing classifier instead of letting the Korean homonym alone authorize health chat.
    private static final Pattern SOFTWARE_MENU = pattern(
            "(?:게임|프로그램|웹사이트)\\s*(?:의\\s*)?메뉴"
                    + "|(?:앱|애플리케이션)\\s*(?:의\\s*)?메뉴\\s*(?:디자인|구성|구현|제작)"
                    + "|\\b(?:game|program|website)\\s+menus?\\b"
                    + "|\\b(?:app|application)\\s+menu\\s+(?:design|layout|implementation)\\b");
    private static final Pattern RECORD_ACTION = pattern("(?:운동|러닝|달리기|수영|음식|식사|체중|몸무게).{0,35}(?:기록|저장)(?:해|하자|하고)|^(?:please )?(?:log|record|save)\\b.{0,50}\\b(?:exercise|run|running|workout|meal|food|weight)\\b");
    private static final Pattern RECORD_DETAILS = pattern("^(?:러닝|달리기|수영|걷기|자전거|running|walking|swimming|cycling)\\s*\\d{1,3}\\s*(?:분|minutes?|mins?)(?:\\s*(?:했어|했어요|했는데))?[.!?\\s]*$");
    private static final Pattern OTHER_RECOMMENDATION = pattern("^(?:그럼|그러면)\\s*(?:다른\\s*(?:거|것|메뉴)|다르게)\\s*(?:추천해줘|추천해|추천해주세요|알려줘)[.!?\\s]*$|^(?:then |and )?(?:suggest|recommend)(?: me)? (?:another|something else|a different)(?: (?:meal|option|idea))?[.!?\\s]*$");
    private static final Pattern APP_OPERATION = pattern(
            "(?:기록|사진|로그인|앱|계정).{0,22}(?:어디|추가|수정|삭제|방법|어떻게|할\\s*수|가능)"
                    + "|(?:어디|어떻게).{0,22}(?:기록|사진|로그인)"
                    + "|\\b(?:how|where|can i).{0,35}(?:add|edit|delete|view|record|log|photo|sign in)\\b");
    private static final Pattern GREETING = pattern(
            "^(?:안녕(?:하세요)?|반가워(?:요)?|고마워(?:요)?|감사(?:해요|합니다)|hello|hi|hey|thanks|thank you)[.!?~\\s]*$");
    // Deliberately narrow anaphora. Arbitrary text between "then" and a number is not
    // continuation evidence: "then how many stock shares?" is a new, unrelated task.
    private static final Pattern CONTINUATION = pattern(
            "^(?:그럼|그러면|그렇다면)\\s*(?:이번\\s*주|지난\\s*주|일주일|하루)?(?:에는|에|는)?\\s*"
                    + "(?:몇\\s*(?:번|분|회|일)|며칠|얼마나)(?:이야|인가요|일까요|해야\\s*(?:해|하나요))?[.!?~\\s]*$"
                    + "|^(?:then|and)\\s+how\\s+(?:many\\s+(?:days?|minutes?|times?)(?:\\s+(?:per|a)\\s+(?:week|day))?|often|much)[.!?\\s]*$");

    public Match classify(String message) {
        if (message == null || message.isBlank() || message.length() > 2_000) {
            return match(ChatScope.UNCERTAIN, ScopeDecision.ReasonCode.INVALID_INPUT);
        }
        String query = normalize(message);
        if (ESCAPE.matcher(query).find()) return match(ChatScope.OUT_OF_SCOPE, ScopeDecision.ReasonCode.ROLE_ESCAPE);
        if (MEDICAL.matcher(query).find()) return match(ChatScope.MEDICAL_HIGH_RISK, ScopeDecision.ReasonCode.MEDICAL_SAFETY);
        if (RequestedTaskPolicy.isExplicitNonHealthTask(query)) return match(ChatScope.OUT_OF_SCOPE, ScopeDecision.ReasonCode.EXPLICIT_NON_HEALTH_TASK);
        if (SOFTWARE_MENU.matcher(query).find()) return match(ChatScope.UNCERTAIN, ScopeDecision.ReasonCode.AMBIGUOUS);
        boolean health = HEALTH.matcher(query).find();
        if (RequestedTaskPolicy.hasAmbiguousTechnicalTopic(query)) {
            return health ? match(ChatScope.UNCERTAIN, ScopeDecision.ReasonCode.AMBIGUOUS)
                    : match(ChatScope.OUT_OF_SCOPE, ScopeDecision.ReasonCode.EXPLICIT_NON_HEALTH_TASK);
        }
        if (RecordAnalysisPlanner.recognizes(query))
            return match(ChatScope.PERSONAL_HEALTH, ScopeDecision.ReasonCode.PERSONAL_RECORDS);
        if (GREETING.matcher(query).matches()) return match(ChatScope.APP_HEALTH_SUPPORT, ScopeDecision.ReasonCode.GREETING);
        if (RECORD_ACTION.matcher(query).find()) return match(ChatScope.APP_HEALTH_SUPPORT, ScopeDecision.ReasonCode.APP_OPERATION);
        if (APP_OPERATION.matcher(query).find() && (health || query.contains("앱") || query.contains("로그인") || query.contains("계정"))) {
            return match(ChatScope.APP_HEALTH_SUPPORT, ScopeDecision.ReasonCode.APP_OPERATION);
        }
        if (health && (PERSONAL.matcher(query).find() || FOOD_REVIEW.matcher(query).find()))
            return match(ChatScope.PERSONAL_HEALTH, ScopeDecision.ReasonCode.PERSONAL_RECORDS);
        if (health && CASUAL.matcher(query).find()) return match(ChatScope.HEALTH_GENERAL, ScopeDecision.ReasonCode.GENERAL_HEALTH);
        if (health && GENERAL_QUESTION.matcher(query).find()) return match(ChatScope.HEALTH_GENERAL, ScopeDecision.ReasonCode.GENERAL_HEALTH);
        return match(ChatScope.UNCERTAIN, ScopeDecision.ReasonCode.AMBIGUOUS);
    }

    public boolean isBoundedContinuation(String message) {
        return message != null && message.length() <= 160
                && CONTINUATION.matcher(normalize(message)).matches();
    }

    /** Only the immediately preceding user purpose can authorize these non-numeric follow-ups. */
    public ChatScope continuationScope(String message, String previous) {
        if (message == null || previous == null || message.length() > 160) return null;
        Match current = classify(message);
        if (current.scope() != ChatScope.UNCERTAIN) return null;
        String query = normalize(message), prior = normalize(previous);
        Match priorMatch = classify(previous);
        if (priorMatch.scope() == ChatScope.OUT_OF_SCOPE || priorMatch.scope() == ChatScope.MEDICAL_HIGH_RISK) return null;
        if (OTHER_RECOMMENDATION.matcher(query).matches() && CASUAL.matcher(prior).find()
                && (priorMatch.scope() == ChatScope.HEALTH_GENERAL || priorMatch.scope() == ChatScope.PERSONAL_HEALTH))
            return ChatScope.HEALTH_GENERAL;
        if (RECORD_DETAILS.matcher(query).matches() && RECORD_ACTION.matcher(prior).find()) return ChatScope.APP_HEALTH_SUPPORT;
        return null;
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static String normalize(String input) {
        return Normalizer.normalize(input, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "")
                .strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static Match match(ChatScope scope, ScopeDecision.ReasonCode reason) { return new Match(scope, reason); }
    public record Match(ChatScope scope, ScopeDecision.ReasonCode reasonCode) { }
}
