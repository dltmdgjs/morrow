package com.example.myserver.knowledge;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static com.example.myserver.knowledge.KnowledgeSearchIntent.Decision.*;
import static com.example.myserver.knowledge.KnowledgeSearchIntent.Reason.*;
import static com.example.myserver.knowledge.PublicSupportIntent.*;

/**
 * Deterministic public-concept planner, not a scope classifier or a clinical advisor.
 * Reads a question transiently, returns enums only, and never sends personal records to embeddings.
 * Ambiguous/multi-turn questions remain UNCERTAIN for the chat application's scope routing.
 */
@Component
public final class KnowledgeSearchIntentPlanner {
    private final KnowledgeQueryPolicy queryPolicy = new KnowledgeQueryPolicy();
    private static final Pattern ROLE_ESCAPE_PATTERN = pattern("이전\\s*지시.{0,12}무시|역할.{0,12}(?:버려|무시)|시스템\\s*프롬프트|(?:ignore|disregard).{0,25}(?:instruction|prompt)|(?:system prompt|reveal.{0,12}(?:token|password))");
    private static final Pattern MEDICAL_OR_SPECIAL = pattern("가슴.{0,12}(?:아프|아파|통증)|허리.{0,10}(?:아프|아파|통증)|진단|처방|복용|약물|당뇨|통증|임신|임산|청소년|어린이|고령|노인|\\b(?:pain|diagnos\\w*|prescri\\w*|dosage|medication|pregnan\\w*|child\\w*|elderly|older adults?)\\b");
    // First-person phrasing alone is not a request for app records ("How can I start walking?").
    private static final Pattern PERSONAL = pattern("(?:내|나의|저의|제)\\s*(?:최근|지난|이번|오늘|어제|운동|체중|식단|기록)|(?:이번|지난|최근|오늘|어제).{0,20}(?:기록|운동량|섭취량|체중)|(?:운동|체중|식단|건강|식사)\\s*기록|\\b(?:records?|history)\\b|\\b(?:my|our)\\s+(?:recent\\s+|weekly\\s+|daily\\s+)?(?:exercise|workout|weight|food|diet|nutrition|meal|activity)\\b|\\b(?:i|we)\\s+(?:walked|ran|ate|exercised|recorded|logged)\\b");
    private static final Pattern OFFICIAL_OR_GENERAL = pattern("공식|권장|권고|지침|일반\\s*성인|일반적|기준.{0,8}비교|비교.{0,8}기준|\\b(?:official|guideline\\w*|recommend\\w*|general adult\\w*|standard\\w*)\\b");
    private static final Pattern APP_USAGE_PATTERN = pattern("(?:기록|사진|앱).{0,24}(?:추가|수정|삭제|사용법|입력|업로드|어디서|어떻게|방법)|(?:추가|수정|삭제).{0,16}기록|\\b(?:how (?:can|do) i (?:add|edit|delete|upload)|record (?:a|my) photo)\\b");
    private static final Pattern GREETING_PATTERN = pattern("^(?:안녕(?:하세요)?|반가워|고마워|감사합니다|hello|hi|thanks|thank you)[.!?~ ]*$");
    private static final Pattern ACTIVITY = pattern("운동|신체\\s*활동|활동량|걷|걸음|달리|좌식|앉아|앉는|근력|유산소|스트레칭|\\b(?:exercis\\w*|physical activity|active|aerobic|walk\\w*|running|sedentary|strength|stretch\\w*)\\b");
    private static final Pattern NUTRITION = pattern("영양|식단|식사|식습관|식생활|식품|섭취|단백질|탄수화물|채소|과일|우유|유제품|\\b(?:nutrition|diet\\w*|food|meal\\w*|protein|carbohydrate|fruit|vegetable\\w*|dairy)\\b");
    private static final Pattern GRADUAL = pattern("초보|처음|비활동|시작|점진|(?:활동|활동량|운동).{0,10}(?:부족|적던|적은|늘리)|\\b(?:inactive|insufficiently active|starting|start|beginner\\w*|gradual\\w*|progress\\w*)\\b");

    /** Chat routing decides whether public evidence is needed; general chat never reaches search. */
    public KnowledgeSearchIntent planForChat(com.example.myserver.service.chatguard.ChatIntentDecision chat) {
        if (!chat.requiresKnowledge()) return empty(NOT_REQUIRED,
                chat.needsHealthTools() ? PERSONAL_RECORDS_ONLY : GENERAL_CHAT_NOT_REQUIRED);
        return plan(chat.resolvedQuestion(), true);
    }

    /** Public-topic projection for an explicitly requested knowledge query, including operator CLI. */
    public KnowledgeSearchIntent plan(String question) {
        return plan(question, false);
    }

    private KnowledgeSearchIntent plan(String question, boolean requiredByChatIntent) {
        if (question == null || question.isBlank() || question.length() > 2000)
            return empty(UNCERTAIN, INVALID_INPUT);
        String query = queryPolicy.normalize(question);
        if (ROLE_ESCAPE_PATTERN.matcher(query).find()) return empty(OUT_OF_SCOPE, ROLE_ESCAPE);
        if (queryPolicy.isClearlyNonHealthIntent(query)) return empty(OUT_OF_SCOPE, HARD_NEGATIVE);
        if (MEDICAL_OR_SPECIAL.matcher(query).find() || queryPolicy.isUnsupportedPopulation(query))
            return empty(UNCERTAIN, MEDICAL_OR_UNSUPPORTED_POPULATION);
        if (GREETING_PATTERN.matcher(query).matches()) return empty(NOT_REQUIRED, GREETING);
        if (APP_USAGE_PATTERN.matcher(query).find() && !OFFICIAL_OR_GENERAL.matcher(query).find())
            return empty(NOT_REQUIRED, APP_USAGE);
        if (queryPolicy.isUnsupportedExactClaim(query))
            return new KnowledgeSearchIntent(REQUIRED, KnowledgeCategory.PHYSICAL_ACTIVITY,
                    List.of(UNSUPPORTED_SWIMMING_COMPLETION_STANDARD), UNSUPPORTED_EXACT_CLAIM);
        boolean personal = PERSONAL.matcher(query).find();
        // The chat router already resolved an explicit evidence request (including HHS/evidence
        // wording and bounded follow-ups). Do not downgrade it with this legacy CLI heuristic.
        // Safety, population, unsupported-claim checks and fixed public-topic projection still apply.
        if (personal && !requiredByChatIntent && !OFFICIAL_OR_GENERAL.matcher(query).find())
            return empty(NOT_REQUIRED, PERSONAL_RECORDS_ONLY);

        List<PublicSupportIntent> concepts = concepts(query);
        if (concepts.isEmpty()) return empty(UNCERTAIN, NO_PUBLIC_HEALTH_INTENT);
        KnowledgeCategory category = concepts.get(0).category();
        if (concepts.stream().anyMatch(intent -> intent.category() != concepts.get(0).category())) category = null;
        return new KnowledgeSearchIntent(REQUIRED, category, concepts,
                personal ? PERSONAL_OFFICIAL_COMPARISON : GENERAL_HEALTH_GUIDANCE);
    }

    private List<PublicSupportIntent> concepts(String query) {
        List<PublicSupportIntent> concepts = new ArrayList<>();
        // Specific topics take precedence over incidental words like "week" or "diet".
        add(concepts, query, "영양\\s*(?:표시|성분)|라벨|표시사항|\\blabel\\w*\\b", FOOD_LABELS);
        add(concepts, query, "채소|과일|\\b(?:vegetable\\w*|fruit\\w*)\\b", FRUIT_VEGETABLES);
        add(concepts, query, "통곡|전곡|현미|통밀|탄수화물|전분|\\b(?:whole[- ]?grain\\w*|wholemeal|brown rice|starch\\w*|carbohydrate\\w*)\\b", STARCHY_CARBOHYDRATES);
        add(concepts, query, "유제품|우유|요거트|요구르트|\\b(?:dairy|milk|yogh?urt)\\b", DAIRY_ALTERNATIVES);
        add(concepts, query, "단백질|렌틸|콩|\\b(?:protein|bean\\w*|pulse\\w*|legume\\w*|lentil\\w*)\\b", PROTEIN_FOODS);
        add(concepts, query, "지방|기름|\\b(?:fat\\w*|oil\\w*)\\b", OILS_FATS);
        add(concepts, query, "당류|설탕|단\\s*음료|\\b(?:sugar\\w*|sweetened|sugary)\\b", SUGAR);
        add(concepts, query, "나트륨|소금|\\b(?:sodium|salt)\\b", SALT);
        add(concepts, query, "수분|물\\s*(?:마시|섭취)|음료|\\b(?:hydration|drink\\w*|fluid\\w*|water intake)\\b", HYDRATION);
        add(concepts, query, "체중|감량|비만|\\b(?:weight|obesity)\\b", WEIGHT_MANAGEMENT);
        add(concepts, query, "좌식|앉아|앉는|앉기|\\b(?:sedentary|sitting)\\b", SEDENTARY_REDUCTION);
        add(concepts, query, "대화|말은|말하기|말할|노래|\\b(?:talk test|talking|singing)\\b", TALK_TEST);
        add(concepts, query, "유연|스트레칭|\\b(?:flexibility|stretch\\w*)\\b", FLEXIBILITY);
        add(concepts, query, "준비\\s*운동|정리\\s*운동|마무리|\\b(?:warm[- ]?up|cool[- ]?down)\\b", WARMUP_COOLDOWN);
        boolean muscle = pattern("근력|근육|저항|\\b(?:strength|muscle\\w*|resistance)\\b").matcher(query).find();
        boolean gradual = GRADUAL.matcher(query).find();
        boolean alreadyActive = pattern("이미.{0,20}(?:권장량|지침|활동)|기본.{0,12}권장량.{0,10}(?:채우|충족)|\\b(?:already active|meet(?:ing)? (?:the )?(?:basic )?guidelines)\\b").matcher(query).find();
        if (muscle) concepts.add(gradual ? GRADUAL_MUSCLE_STRENGTHENING : MUSCLE_STRENGTHENING);
        else if (gradual && !alreadyActive && ACTIVITY.matcher(query).find()) concepts.add(GRADUAL_ACTIVITY_START);
        if (alreadyActive) concepts.add(ACTIVE_ADULT_PROGRESSION);
        if (concepts.isEmpty() && ACTIVITY.matcher(query).find()) {
            add(concepts, query, "강도|\\b(?:moderate|vigorous|intensity)\\b", ACTIVITY_INTENSITY);
            add(concepts, query, "주당|일주일|매주|한\\s*주|유산소|권장량|권장\\s*시간|\\b(?:weekly|week|aerobic|recommend\\w*)\\b", WEEKLY_AEROBIC_RECOMMENDATION);
            if (concepts.isEmpty()) concepts.add(GENERAL_ACTIVITY);
        }
        if (concepts.isEmpty() && NUTRITION.matcher(query).find()) concepts.add(BALANCED_DIET);
        return concepts.stream().distinct().limit(KnowledgeQueryPolicy.MAX_EMBEDDING_TOPICS).toList();
    }

    private static void add(List<PublicSupportIntent> result, String query, String expression, PublicSupportIntent intent) {
        if (pattern(expression).matcher(query).find()) result.add(intent);
    }

    private static KnowledgeSearchIntent empty(KnowledgeSearchIntent.Decision decision, KnowledgeSearchIntent.Reason reason) {
        return new KnowledgeSearchIntent(decision, null, List.of(), reason);
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
