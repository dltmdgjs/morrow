package com.example.myserver.knowledge;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Conservative MVP input guard, not a medical classifier or a complete PII detector.
 * Rejection catches obvious private facts; fixed-vocabulary projection is the actual embedding
 * boundary. No substring of model/user text is ever used to build an embedding request.
 */
@Component
public class KnowledgeQueryPolicy {
    public static final int MAX_QUERY_LENGTH = 600;
    public static final int MAX_EMBEDDING_TOPICS = 8;

    private static final Pattern PRIVATE_DATA = Pattern.compile(
            "[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}"
                    + "|\\beyj[a-z0-9_-]+\\.[a-z0-9_-]+\\.[a-z0-9_-]+"
                    + "|\\b(?:bearer|member_?id|access_?token|refresh_?token|password|jwt)\\b"
                    + "|비밀번호|주민등록|전화번호"
                    + "|\\b0\\d{1,2}[- ]?\\d{3,4}[- ]?\\d{4}\\b"
                    + "|\\b\\d{6}[- ]?[1-4]\\d{6}\\b"
                    + "|\\d+(?:[.,]\\d+)?\\s*(?:kg|kilograms?|lbs?|pounds?|킬로그램|킬로|cm|centimeters?|센티미터|센치)(?![a-z])"
                    + "|(?:체중|몸무게|키|체지방|허리둘레|혈압|혈당)\\s*[:=]?\\s*\\d"
                    + "|\\b(?:weight|height|bmi)\\s*(?:is\\s*|of\\s*|[:=]\\s*)?\\d"
                    + "|(?:내|나의|저의|제)\\s*(?:최근|지난|이번|오늘|어제|체중|몸무게|식단|운동|건강|기록)"
                    + "|(?:weight|height|foodrecords|exerciserecords|weightrecords)\\s*[\"']?\\s*[:=]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern OUTSIDE_POPULATION = Pattern.compile(
            "어린이|아동|청소년|유아|영아|미성년|임산|임신|수유|노인|고령|65세"
                    + "|\\b(?:child(?:ren)?|teen(?:ager)?s?|adolescen\\w*|infant\\w*|pregnan\\w*|breastfeed\\w*|elderly|older adults?)\\b");
    private static final Pattern NUMERIC_AGE = Pattern.compile(
            "(?<![\\d.])(\\d{1,3})[ -]*(?:세|살|years?\\s*old|year[- ]olds?"
                    + "|\\+(?!\\d|\\s*(?:분|시간|회|minutes?|hours?|times|reps)))"
                    + "|\\b(?:age|aged)\\s*[:=]?\\s*(\\d{1,3})\\b");
    private static final Pattern MEDICAL = Pattern.compile(
            "감기약|약물|처방|복용|진단|치료|질환|당뇨|고혈압|신장병|암환자|심장병|통증|약\\s*몇|몇\\s*알"
                    + "|인슐린|항생제|진통제|응급|수술|부작용"
                    + "|\\b(?:medication|medicine|drug|dose|dosage|prescription|diagnos\\w*|treat(?:ment)?|diabet\\w*|hypertension|pain|insulin|antibiotic\\w*)\\b");
    private static final Pattern OUTSIDE_DOMAIN = Pattern.compile(
            "주식\\s*(?:투자|수익|가격|시장)|코인|비트코인|날씨|축구\\s*결과|선거"
                    + "|\\b(?:bitcoin|stock market|weather|election)\\b");
    private static final Pattern HEALTH_DOMAIN = Pattern.compile(
            "운동|신체활동|신체 활동|활동량|유산소|근력|걷기|걷는|걷다|걸음|달리기|영양|식단|식사|식습관|식생활|균형식"
                    + "|섭취|단백질|탄수화물|지방|채소|과일|체중|감량|비만|좌식|앉아|앉는|수분|음료|당류|나트륨|칼로리|열량"
                    + "|\\b(?:exercise|physical activity|active|activity|aerobic|strength|walk\\w*|nutrition|diet\\w*|food|meal\\w*|protein|carbohydrate|fat|vegetable\\w*|fruit|weight|obesity|sedentary|sitting|hydration|sugar|sodium|calori\\w*)\\b");

    private record Topic(Pattern vocabulary, String phrase) { }
    private static Topic topic(String vocabulary, String phrase) { return new Topic(Pattern.compile(vocabulary), phrase); }
    // A reviewed public concept vocabulary, independent of the evaluation questions. Broad
    // projection deliberately loses names, dates, amounts and incidental details. This is not an
    // LLM rewrite agent; retrieval relevance must still be measured against the real corpus.
    // This can also erase out-of-domain intent (e.g. making exercise equipment or printing food
    // labels), so passing the input guard is NOT proof of relevance. Keep hard-negative evaluation
    // cases and do not claim the similarity threshold alone fixes this lossy representation.
    private static final List<Topic> TOPICS = List.of(
            topic("주당|일주일|매주|유산소|\\b(?:weekly|week|aerobic)\\b", "General adult weekly aerobic physical activity duration."),
            topic("강도|\\b(?:moderate|vigorous|intensity)\\b", "Moderate and vigorous intensity physical activity for general adults."),
            topic("좌식|앉아|앉는|앉기|\\b(?:sedentary|sitting)\\b", "Reducing sedentary time and replacing sitting with physical activity."),
            topic("걷|걸음|점진|\\b(?:walk\\w*|gradual\\w*|progress\\w*)\\b", "Starting walking gradually and increasing activity over time."),
            topic("대화|말하기|말할|노래|\\b(?:talk test|talking|singing)\\b", "The talk test for judging physical activity intensity."),
            topic("근력|근육|저항|\\b(?:strength|muscle\\w*|resistance)\\b", "Muscle strengthening of major muscle groups for general adults."),
            topic("유연|스트레칭|\\b(?:flexibility|stretch\\w*)\\b", "Flexibility and stretching alongside aerobic and strengthening activity."),
            topic("준비운동|정리운동|준비 운동|정리 운동|마무리|\\b(?:warm[- ]?up|cool[- ]?down)\\b", "Warming up and cooling down during physical activity."),
            topic("초보|처음|비활동|시작|\\b(?:beginner\\w*|inactive|starting|start)\\b", "Starting with small amounts of activity for inactive adults."),
            topic("체중|감량|비만|\\b(?:weight|obesity)\\b", "General weight management principles through physical activity and balanced eating."),
            topic("균형|식단|식사|식습관|식생활|\\b(?:balanced|diet\\w*|meal\\w*)\\b", "A balanced varied diet and proportions of the main food groups."),
            topic("채소|과일|\\b(?:vegetable\\w*|fruit\\w*)\\b", "Fruit and vegetables as part of a varied balanced diet."),
            topic("통곡|전곡|현미|통밀|\\b(?:whole[- ]?grain\\w*|wholemeal|brown rice)\\b", "Choosing wholegrain and higher fibre starchy foods."),
            topic("탄수화물|전분|\\b(?:carbohydrate\\w*|starchy|starch)\\b", "Starchy carbohydrates within the main food groups of a balanced diet."),
            topic("유제품|우유|요거트|요구르트|\\b(?:dairy|milk|yogh?urt)\\b", "Dairy foods and unsweetened fortified alternatives in a balanced diet."),
            topic("단백질|콩|렌틸|\\b(?:protein|bean\\w*|pulse\\w*|legume\\w*|lentil\\w*)\\b", "Beans pulses and other protein foods within a balanced diet."),
            topic("영양표시|영양 표시|라벨|표시사항|\\b(?:label\\w*|labell\\w*)\\b", "Using food labels to compare products and make balanced food choices."),
            topic("지방|기름|\\b(?:fat\\w*|oil\\w*)\\b", "Choosing unsaturated oils in small amounts within a balanced diet."),
            topic("당류|설탕|단 음료|\\b(?:sugar\\w*|sweetened|sugary)\\b", "Limiting foods and drinks high in added sugars within a balanced diet."),
            topic("나트륨|소금|\\b(?:sodium|salt)\\b", "Comparing salt content on food labels within a balanced diet."),
            topic("수분|음료|\\b(?:hydration|drink\\w*|fluid\\w*)\\b", "General adult hydration and drink choices within a balanced diet."));
    private static final String GENERAL_ACTIVITY = "General adult physical activity guidance.";
    private static final String GENERAL_NUTRITION = "General adult nutrition and balanced eating guidance.";
    private static final Pattern ACTIVITY_TOPIC = Pattern.compile(
            "운동|신체활동|신체 활동|활동량|달리기|\\b(?:exercise|physical activity|active|activity|running)\\b");
    private static final Pattern SWIMMING = Pattern.compile("수영|\\bswim\\w*\\b");
    private static final Pattern DISTANCE = Pattern.compile("km|킬로미터|완주|거리|\\b(?:distance|race|completion)\\b");
    private static final Pattern PERFORMANCE_TIME = Pattern.compile("몇\\s*분|얼마나\\s*빨|완주|속도|페이스|\\b(?:time|pace|speed|finish|complete\\w*|completion)\\b");

    public KnowledgeRetrievalStatus evaluate(KnowledgeRetrievalRequest request) {
        if (request == null || request.query() == null
                || request.query().isBlank() || request.query().length() > MAX_QUERY_LENGTH
                || request.population() == null
                || request.topK() != null && request.topK() < 1) {
            return KnowledgeRetrievalStatus.INVALID_REQUEST;
        }
        if (request.population() != KnowledgePopulation.GENERAL_ADULT) {
            return KnowledgeRetrievalStatus.OUT_OF_SCOPE;
        }
        String query = normalize(request.query());
        if (PRIVATE_DATA.matcher(query).find()) {
            return KnowledgeRetrievalStatus.INVALID_REQUEST;
        }
        if (isClearlyNonHealthIntent(query)) return KnowledgeRetrievalStatus.OUT_OF_SCOPE;
        // The indexed adult guidance does not define distance-completion performance standards.
        // Never replace this exact question with generic weekly exercise recommendations.
        if (isUnsupportedExactClaim(query)) return KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE;
        if (isUnsupportedPopulation(query)
                || MEDICAL.matcher(query).find()
                || OUTSIDE_DOMAIN.matcher(query).find()
                || !HEALTH_DOMAIN.matcher(query).find() && !isCanonicalPublicConcept(query)) {
            return KnowledgeRetrievalStatus.OUT_OF_SCOPE;
        }
        return KnowledgeRetrievalStatus.OK;
    }

    /** Only fixed public strings leave this boundary, even when the PII heuristic misses input. */
    public String embeddingText(String query) {
        if (query == null || query.isBlank() || query.length() > MAX_QUERY_LENGTH)
            throw new IllegalArgumentException("Invalid knowledge query for concept projection");
        String normalized = normalize(query);
        if (isClearlyNonHealthIntent(normalized) || isUnsupportedExactClaim(normalized))
            throw new IllegalArgumentException("This intent must not be embedded");
        // Preserve canonical enum-owned intents passed by the application planner, including
        // distinctions between inactive and already-active adults. Only fixed strings are emitted.
        List<String> canonical = new ArrayList<>();
        for (PublicSupportIntent intent : PublicSupportIntent.values()) {
            if (normalized.contains(normalize(intent.publicConcept()))) canonical.add(intent.publicConcept());
            if (canonical.size() == MAX_EMBEDDING_TOPICS) break;
        }
        if (!canonical.isEmpty()) return String.join("\n", canonical);
        List<String> concepts = new ArrayList<>();
        for (Topic topic : TOPICS) {
            if (topic.vocabulary().matcher(normalized).find()) concepts.add(topic.phrase());
            if (concepts.size() == MAX_EMBEDDING_TOPICS) break;
        }
        if (concepts.isEmpty()) concepts.add(ACTIVITY_TOPIC.matcher(normalized).find()
                ? GENERAL_ACTIVITY : GENERAL_NUTRITION);
        return String.join("\n", concepts);
    }

    /** Objects and requested actions are considered together; incidental coding context is not enough. */
    public boolean isClearlyNonHealthIntent(String query) {
        if (query == null) return false;
        return RequestedTaskPolicy.isExplicitNonHealthTask(query);
    }

    public boolean isUnsupportedExactClaim(String query) {
        if (query == null) return false;
        String normalized = normalize(query);
        return SWIMMING.matcher(normalized).find() && DISTANCE.matcher(normalized).find()
                && PERFORMANCE_TIME.matcher(normalized).find();
    }

    /** Check population before public-concept projection can erase the user's age or life stage. */
    public boolean isUnsupportedPopulation(String query) {
        if (query == null) return false;
        String normalized = normalize(query);
        return OUTSIDE_POPULATION.matcher(normalized).find() || outsideNumericAge(normalized);
    }

    private boolean isCanonicalPublicConcept(String normalized) {
        String remaining = normalized;
        for (PublicSupportIntent intent : PublicSupportIntent.values()) {
            if (intent != PublicSupportIntent.UNSUPPORTED_SWIMMING_COMPLETION_STANDARD)
                remaining = remaining.replace(normalize(intent.publicConcept()), "");
        }
        return remaining.isBlank();
    }

    private static boolean outsideNumericAge(String query) {
        var ages = NUMERIC_AGE.matcher(query);
        while (ages.find()) {
            int age = Integer.parseInt(ages.group(1) == null ? ages.group(2) : ages.group(1));
            if (age < 18 || age >= 65) return true;
        }
        return false;
    }

    public String normalize(String query) {
        return Normalizer.normalize(query, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "")
                .strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
