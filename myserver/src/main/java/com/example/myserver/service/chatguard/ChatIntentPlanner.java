package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatMessageContext;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import static com.example.myserver.service.chatguard.ChatIntent.*;
import static com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.FOOD;
import static com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.EXERCISE;
import static com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.WEIGHT;

/** Intent only, not a second Scope classifier. No tools, provider calls or persisted private slots. */
@Component
public final class ChatIntentPlanner {
    private static final Pattern GREETING = pattern("^(?:안녕(?:하세요)?|반가워(?:요)?|고마워(?:요)?|감사(?:해요|합니다)|hello|hi|hey|thanks|thank you)[.!?~ ]*$");
    private static final Pattern APP_HELP = pattern("(?:어디|화면|버튼|메뉴|사용법).{0,24}(?:기록|확인|추가|수정|삭제|입력|저장)|(?:기록|앱|사진|계정).{0,24}(?:어디|화면|버튼|사용법)|(?:기록|사진).{0,15}(?:추가|수정|삭제|입력).{0,10}(?:방법|어떻게)|\\b(?:where|how).{0,30}(?:view|find|add|edit|delete|log|record).{0,30}(?:app|screen|records?|workout|weight|food)\\b|\\bwhere.{0,30}(?:records?|workout|weight|food)\\b");
    private static final Pattern RECORD_ACTION = pattern("(?:기록|저장|입력|추가)(?:을|를)?\\s*(?:해\\s*줘|해\\s*주|해주세요|하자|할래|할게|하고\\s*싶|해볼|부탁)|\\b(?:record|log|save|add)\\s+(?:my\\s+|this\\s+|a\\s+|an\\s+)?(?:exercise|workout|run|running|walk|weight|meal|food|breakfast|lunch|dinner|\\d)\\b");
    private static final Pattern PERSONAL = pattern("(?:운동|체중|식단|식사|음식|건강)\\s*기록|(?:오늘|어제|이번\\s*주|지난\\s*주|최근).{0,24}(?:기록|운동량|섭취량|먹은|먹었|체중)|(?:내|나의|저의|제)\\s*(?:최근\\s*|이번\\s*주\\s*|오늘\\s*)?(?:운동량|섭취량|운동|체중|식단|식사|기록)|\\b(?:my|our)\\s+(?:(?:recent|weekly|daily|recorded|logged|current)\\s+)?(?:exercise|workouts?|weight|meals?|food|diet|records?|activity)\\b|\\b(?:records?|history|logged|recorded)\\b|\\b(?:what i ate|i ate|i have eaten|i exercised)\\b");
    // A dated retrospective can refer to the user's meals without saying "내" or "기록".
    // Keep the past-tense review explicit so ordinary meal ideas do not read private records.
    private static final Pattern FOOD_REVIEW = pattern("(?:오늘|어제|이번\\s*주|지난\\s*주|최근)\\s*(?:식단|식사)(?:은|는|이|가)?\\s*어땠");
    private static final Pattern COACHING = pattern("추천|아이디어|메뉴|뭐\\s*(?:먹|할)|무엇.{0,8}(?:먹|할)|뭘\\s*(?:먹|할)|가볍게|습관|동기|응원|격려|힘내|꾸준|\\b(?:suggest\\w*|recommend\\w*|ideas?|menu|motivat\\w*|encourag\\w*|habit\\w*|what (?:should|can|could) i (?:eat|do)|what (?:exercise|activity|workout) (?:should|can|could) i do|what to (?:eat|do))\\b");
    private static final Pattern OFFICIAL = pattern("공식|권장량|권장\\s*(?:섭취|기준|시간|빈도)|권고|지침|근거|기준.{0,8}비교|비교.{0,8}기준|\\b(?:hhs|eatwell|who)(?=\\b|에서|에|의|가|는)|\\b(?:official|guidelines?|evidence|standards?|according to|recommended (?:intake|amount|duration|frequency)|recommendations?)\\b");
    private static final Pattern QUANTITY = pattern("얼마나|몇\\s*(?:분|시간|회|번|일)|며칠|\\b(?:how much|how many|how often)\\b");
    private static final Pattern HEALTH_TOPIC = pattern("성인|근력|운동|유산소|영양|단백질|섭취|수분|걷기|\\b(?:adults?|strength\\w*|muscle|training|exercise|aerobic|nutrition|protein|intake|hydration|walking)\\b");
    private static final Pattern NORMATIVE = pattern("해야|하는\\s*게|권장|성인|\\b(?:should|adults?|recommended|need)\\b");
    private static final Pattern QUANTITY_FOLLOWUP = pattern("^(?:그럼|그러면|그렇다면)\\s*(?:일주일|하루|한\\s*주)?(?:에는|에|는)?\\s*(?:몇\\s*(?:번|분|회|일)|며칠|얼마나)(?:이야|인가요|일까요|해야\\s*(?:해|하나요))?[.!?~ ]*$|^(?:then|and)\\s+how\\s+(?:many\\s+(?:days?|minutes?|times?)(?:\\s+(?:per|a)\\s+(?:week|day))?|often|much)[.!? ]*$");
    private static final Pattern COACH_FOLLOWUP = pattern("^(?:(?:그럼|그러면|그렇다면)\\s*)?(?:다른\\s*(?:거|것|메뉴|운동)|또\\s*다른\\s*거).{0,14}(?:추천(?:해\\s*줘|해주세요)?|알려(?:줘|주세요)?|있어|있을까|어때)[.!?~ ]*$|^(?:then |and )?(?:another|a different|other) (?:one|option|meal|idea)(?: please)?[.!? ]*$|^(?:then |and )?(?:can you |could you )?(?:suggest|recommend) (?:something else|another (?:one|option|meal|idea))[.!? ]*$");
    private static final String RATIONALE_TARGET = "(?:(?:이|그)\\s*)?(?:운동|식단|메뉴|음식|식사)";
    private static final String RATIONALE_RECOMMENDED = "추천(?:했어|했어요|하셨나요|한\\s*거야|한\\s*건가요)";
    private static final Pattern COACH_RATIONALE_FOLLOWUP = pattern(
            "^(?:(?:그럼|그러면|그렇다면)\\s*)?(?:"
                    + "왜\\s*(?:" + RATIONALE_TARGET + "(?:을|를)?\\s*)?" + RATIONALE_RECOMMENDED
                    + "|" + RATIONALE_TARGET + "(?:은|는)?\\s*왜\\s*" + RATIONALE_RECOMMENDED
                    + "|(?:" + RATIONALE_TARGET + "(?:을|를)?\\s*)?추천(?:한|해\\s*준)\\s*(?:이유|근거)(?:가|는|를)?\\s*"
                    + "(?:뭐야|뭐예요|뭔가요|무엇인가요|알려\\s*줘|알려\\s*주세요)"
                    + "|why (?:did you|do you) recommend (?:(?:this|that) (?:exercise|workout|meal|food|menu)|this|that)"
                    + ")[.!?~ ]*$");
    private static final Pattern RECORD_FOLLOWUP = pattern("^(?:러닝|달리기|걷기|수영|자전거|스쿼트|running|ran|walking|walked|swimming|cycling).{0,12}\\d+(?:[.]\\d+)?\\s*(?:분|시간|minutes?|mins?|hours?)(?:\\s*(?:했어|했어요|했음))?[.!? ]*$");
    // A referenced record is not necessarily the requested recommendation. Keep these
    // direct target patterns narrow: "식사 기록을 참고해서 운동을 추천" targets exercise,
    // while "운동 기록을 참고해서 식단 추천" targets food. No scope/private-read decision
    // changes here, and non-coaching requests keep the existing generic record type.
    private static final String FOOD_TARGET_KO = "(?:식사|식단|음식|메뉴|아침|점심|저녁)";
    private static final String EXERCISE_TARGET_KO = "(?:운동|근력|러닝|달리기|걷기|수영|자전거|스쿼트)";
    private static final String FOOD_TARGET_EN = "(?:foods?|meals?|diets?|menus?|breakfast|lunch|dinner)\\b";
    private static final String EXERCISE_TARGET_EN = "(?:exercises?|workouts?|activities|activity|running|walking|swimming|runs?|walks?|strength\\s+training)\\b";
    private static final String TARGET_RECOMMENDATION_KO = "(?:을|를|은|는|도)?\\s*"
            + "(?:(?:하나|한\\s*가지|몇\\s*개|가볍게|구체적으로|좀|루틴|계획|프로그램|둘\\s*다|모두|함께)\\s*){0,2}(?:추천|아이디어)";
    private static final String TARGET_MODIFIERS_EN = "(?:(?:a|an|one|some|another|different|gentle|light|suitable|simple|easy|today['’]s)\\s+){0,4}";
    private static final String TARGET_RECOMMENDATION_EN = "\\b(?:recommend|suggest)\\s+" + TARGET_MODIFIERS_EN;
    private static final Pattern FOOD_RECOMMENDATION = pattern(FOOD_TARGET_KO + TARGET_RECOMMENDATION_KO
            + "|" + TARGET_RECOMMENDATION_EN + FOOD_TARGET_EN);
    private static final Pattern EXERCISE_RECOMMENDATION = pattern(EXERCISE_TARGET_KO + TARGET_RECOMMENDATION_KO
            + "|" + TARGET_RECOMMENDATION_EN + EXERCISE_TARGET_EN
            + "|\\bwhat\\s+(?:exercise|activity|workout)\\s+(?:should|can|could)\\s+i\\s+do\\b");
    private static final String TARGET_JOIN_KO = "\\s*(?:과|와|랑|하고|및|[·/,])\\s*";
    private static final String TARGET_JOIN_EN = "\\s*(?:and|&)\\s*" + TARGET_MODIFIERS_EN;
    private static final Pattern COMBINED_RECOMMENDATION = pattern(
            FOOD_TARGET_KO + TARGET_JOIN_KO + EXERCISE_TARGET_KO + TARGET_RECOMMENDATION_KO
                    + "|" + EXERCISE_TARGET_KO + TARGET_JOIN_KO + FOOD_TARGET_KO + TARGET_RECOMMENDATION_KO
                    + "|" + TARGET_RECOMMENDATION_EN + FOOD_TARGET_EN + TARGET_JOIN_EN + EXERCISE_TARGET_EN
                    + "|" + TARGET_RECOMMENDATION_EN + EXERCISE_TARGET_EN + TARGET_JOIN_EN + FOOD_TARGET_EN);

    public ChatIntentDecision plan(List<ChatMessageContext> history, ScopeDecision scope) {
        var users = AssistantChoiceContinuation.userTurns(history);
        String current = users.isEmpty() ? "" : users.get(users.size() - 1).content();
        if (scope.scope() == ChatScope.OUT_OF_SCOPE || scope.scope() == ChatScope.MEDICAL_HIGH_RISK
                || scope.scope() == ChatScope.UNCERTAIN)
            return new ChatIntentDecision(UNKNOWN, type(current), false, current);
        // Resolve only adjacent, recognized continuations in the bounded room history.
        // A new topic resets the purpose; an old health question cannot skip over it.
        ChatIntentDecision resolved = null;
        for (var user : users) {
            if (resolved != null && (resolved.intent() == CASUAL_COACHING || resolved.intent() == PERSONAL_COACHING)
                    && AssistantChoiceContinuation.matches(user.content(), user.previousAssistant())) {
                resolved = new ChatIntentDecision(resolved.intent(), resolved.recordType(), true,
                        resolved.resolvedQuestion() + "\n" + user.content());
            } else resolved = resolve(user.content(), resolved);
        }
        return resolved == null ? direct(current) : resolved;
    }

    /** Runtime policy: official wording never selects document retrieval. The original planner
     * remains available to archived RAG experiments, while record/privacy intent is preserved. */
    public ChatIntentDecision planRecordFirst(List<ChatMessageContext> history, ScopeDecision scope) {
        if (scope.blocksChat()) return withoutKnowledge(plan(history, scope));
        ChatIntentDecision resolved = null;
        for (var turn : AssistantChoiceContinuation.userTurns(history)) {
            if (resolved != null && (resolved.intent() == CASUAL_COACHING || resolved.intent() == PERSONAL_COACHING)
                    && AssistantChoiceContinuation.matches(turn.content(), turn.previousAssistant()))
                resolved = new ChatIntentDecision(resolved.intent(), resolved.recordType(), true,
                        resolved.resolvedQuestion() + "\n" + turn.content());
            else if (continuesPersonalRationale(turn, resolved))
                resolved = new ChatIntentDecision(PERSONAL_RECORD_QUERY, resolved.recordType(), true,
                        resolved.resolvedQuestion() + "\n" + turn.content());
            else resolved = withoutKnowledge(resolve(turn.content(), resolved));
        }
        return resolved == null ? withoutKnowledge(plan(history, scope)) : resolved;
    }

    private static boolean continuesPersonalRationale(AssistantChoiceContinuation.UserTurn turn, ChatIntentDecision prior) {
        if (prior == null || !isPersonalRecommendationOrRationale(prior) || turn.content().length() > 160
                || turn.previousAssistant() == null || turn.previousAssistant().isBlank()
                || !COACH_RATIONALE_FOLLOWUP.matcher(normalize(turn.content())).matches()) return false;
        var target = type(turn.content());
        // A new named subject is not an implicit request to read the previous subject's records.
        return target == ChatIntentDecision.RecordType.UNKNOWN
                || prior.recordType() == ChatIntentDecision.RecordType.UNKNOWN || target == prior.recordType();
    }

    private static boolean isPersonalRecommendationOrRationale(ChatIntentDecision prior) {
        if (prior.intent() == PERSONAL_COACHING) return true;
        if (prior.intent() != PERSONAL_RECORD_QUERY || !prior.continuation()) return false;
        String previousTurn = prior.resolvedQuestion().substring(prior.resolvedQuestion().lastIndexOf('\n') + 1);
        return COACH_RATIONALE_FOLLOWUP.matcher(normalize(previousTurn)).matches();
    }

    private static ChatIntentDecision withoutKnowledge(ChatIntentDecision planned) {
        if (!planned.requiresKnowledge()) return planned;
        String query = normalize(planned.resolvedQuestion());
        // The noun in "compare with official recommendations" is not a request to
        // propose a new workout. Keep explicit recommend/suggest verbs and Korean actions.
        String action = query.replaceAll("\\b(?:recommendations?|recommended)\\b", "");
        ChatIntent intent = planned.needsHealthTools()
                ? COACHING.matcher(action).find() ? PERSONAL_COACHING : PERSONAL_RECORD_QUERY
                : GENERAL_HEALTH_CHAT;
        var recordType = planned.recordType();
        if (intent == PERSONAL_COACHING) {
            boolean food = FOOD_RECOMMENDATION.matcher(query).find();
            boolean exercise = EXERCISE_RECOMMENDATION.matcher(query).find();
            if (food && exercise || COMBINED_RECOMMENDATION.matcher(query).find()) recordType = ChatIntentDecision.RecordType.UNKNOWN;
            else if (exercise) recordType = EXERCISE;
            else if (food) recordType = FOOD;
        }
        return new ChatIntentDecision(intent, recordType, planned.continuation(), planned.resolvedQuestion());
    }

    private ChatIntentDecision resolve(String current, ChatIntentDecision prior) {
        ChatIntentDecision direct = direct(current);
        if (prior != null && current.length() <= 160) {
            String query = normalize(current);
            if (QUANTITY_FOLLOWUP.matcher(query).matches() && HEALTH_TOPIC.matcher(normalize(prior.resolvedQuestion())).find()) {
                return new ChatIntentDecision(prior.needsHealthTools() ? PERSONAL_KNOWLEDGE_COMPARISON : KNOWLEDGE_QUESTION,
                        prior.recordType(), true, prior.resolvedQuestion() + "\n" + current);
            }
            if (COACH_FOLLOWUP.matcher(query).matches()
                    && (prior.intent() == CASUAL_COACHING || prior.intent() == PERSONAL_COACHING)) {
                return new ChatIntentDecision(prior.intent(), prior.recordType(), true, prior.resolvedQuestion() + "\n" + current);
            }
            if (RECORD_FOLLOWUP.matcher(query).matches() && prior.intent() == ChatIntent.RECORD_ACTION) {
                return new ChatIntentDecision(ChatIntent.RECORD_ACTION, prior.recordType() == ChatIntentDecision.RecordType.UNKNOWN ? type(current) : prior.recordType(),
                        true, prior.resolvedQuestion() + "\n" + current);
            }
        }
        return direct;
    }

    private ChatIntentDecision direct(String question) {
        String query = normalize(question);
        ChatIntent intent;
        if (GREETING.matcher(query).matches()) intent = ChatIntent.GREETING;
        else if (APP_HELP.matcher(query).find()) intent = ChatIntent.APP_HELP;
        else if (RECORD_ACTION.matcher(query).find()) intent = ChatIntent.RECORD_ACTION;
        else {
            boolean personal = PERSONAL.matcher(query).find() || FOOD_REVIEW.matcher(query).find();
            boolean official = OFFICIAL.matcher(query).find()
                    || !personal && QUANTITY.matcher(query).find() && HEALTH_TOPIC.matcher(query).find()
                    && NORMATIVE.matcher(query).find();
            if (official) intent = personal ? PERSONAL_KNOWLEDGE_COMPARISON : KNOWLEDGE_QUESTION;
            else if (personal) intent = COACHING.matcher(query).find() ? PERSONAL_COACHING : PERSONAL_RECORD_QUERY;
            else intent = COACHING.matcher(query).find() ? CASUAL_COACHING : GENERAL_HEALTH_CHAT;
        }
        ChatIntentDecision.RecordType recordType = type(question);
        if (intent == CASUAL_COACHING || intent == PERSONAL_COACHING) {
            boolean food = FOOD_RECOMMENDATION.matcher(query).find();
            boolean exercise = EXERCISE_RECOMMENDATION.matcher(query).find();
            if (food && exercise || COMBINED_RECOMMENDATION.matcher(query).find())
                recordType = ChatIntentDecision.RecordType.UNKNOWN;
            else if (exercise) recordType = EXERCISE;
            else if (food) recordType = FOOD;
        }
        return new ChatIntentDecision(intent, recordType, false, question);
    }

    private static ChatIntentDecision.RecordType type(String text) {
        String query = normalize(text);
        if (pattern("먹|식사|식단|음식|메뉴|아침|저녁|점심|\\b(?:food|meal|diet|breakfast|lunch|dinner|ate|eat)\\b").matcher(query).find()) return FOOD;
        if (pattern("운동|근력|러닝|달리|걷|수영|\\b(?:exercise|workout|running|run|ran|walking|walk|swimming|strength|training)\\b").matcher(query).find()) return EXERCISE;
        if (pattern("체중|몸무게|\\bweight\\b").matcher(query).find()) return WEIGHT;
        return ChatIntentDecision.RecordType.UNKNOWN;
    }
    private static Pattern pattern(String expression) { return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
    private static String normalize(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "")
                .strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
