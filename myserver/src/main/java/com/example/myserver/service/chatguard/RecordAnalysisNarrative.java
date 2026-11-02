package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** A small interpretation, never an alternative source of recorded numbers or evidence. */
public record RecordAnalysisNarrative(String headline, String meaning, List<String> evidenceIds, String nextStep) {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final Set<String> FIELDS = Set.of("headline", "meaning", "evidenceIds", "nextStep");
    private static final Pattern DANGEROUS = Pattern.compile(
            "굶|단식|끼니.{0,8}거르|진단|처방|치료|완치|무조건|반드시|보장"
                    + "|혈압|혈당|당뇨|콜레스테롤|질환|체지방률|기초대사량"
                    + "|(?:저장|등록|추가|수정|삭제)(?:을|이)?\\s*(?:했|완료|하겠|해드|해둘)"
                    + "|(?:인슐린|항생제|진통제).{0,12}(?:먹|복용|투여)"
                    + "|\\b(?:diagnos\\w*|prescri\\w*|guarantee\\w*|cure|fasting|starv\\w*|diabet\\w*|hypertension)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern SPARSE_JUDGMENT = Pattern.compile(
            "부족|과다|과식|저조|불규칙|습관|꾸준|미달|초과|과잉|지나치|충분히"
                    + "|적게\\s*먹|많이\\s*먹|덜\\s*먹|더\\s*먹|잘\\s*지켰|운동량.{0,8}(?:적|많)"
                    + "|\\b(?:insufficient|deficien\\w*|inadequate|overeat\\w*|habit\\w*|consistent\\w*)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern RECORD_TASK = Pattern.compile(
            "기록(?:을\\s*(?:남|하|채|시작)|하기|해|하세|하자|부터)|기록\\s*미션"
                    + "|\\b(?:log|record)\\s+(?:your|a|the|all|every)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern VAGUE = Pattern.compile(
            "흐름|리듬|살아났|좋은\\s*방향|잘\\s*맞(?:아|아요|는)|균형\\s*있게|건강하게\\s*드"
                    + "|(?:구성|식사).{0,12}흔들지|지금처럼|그대로\\s*(?:유지|이어)|꾸준히\\s*이어",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern CAUSAL_WEIGHT = Pattern.compile(
            "(?:식사|운동|섭취|단백질|칼로리|열량).{0,35}(?:때문에|덕분에|로\\s*인해|영향으로|결과로).{0,30}(?:체중|감량|살)"
                    + "|(?:체중|감량).{0,35}(?:식사|운동|섭취).{0,15}(?:때문|덕분|결과|효과)"
                    + "|(?:체지방|지방량).{0,12}(?:줄|감소|빠졌)|(?:칼로리|열량|에너지)\\s*적자"
                    + "|소모.{0,20}(?:체중이?\\s*(?:줄|빠)|감량했)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final String NEGATION = "(?:단정할|판단할|확인할|알)\\s*수(?:는|가)?\\s*없(?:어요|습니다)|(?:단정|판단|확인)하지\\s*않(?:았어요|아요|았습니다|습니다)";
    private static final Pattern NEGATED_CAUSAL_FRAGMENT = Pattern.compile(
            "(?:효과|결과|원인|때문|덕분)(?:이라고|라고|로|인지는|인지|를)?\\s*(?:" + NEGATION + ")"
                    + "|(?:체지방|지방량)(?:이|의)?\\s*(?:감소|줄었다고|빠졌다고)(?:로|라고|를)?\\s*(?:" + NEGATION + ")");
    private static final Pattern WEIGHT_UP = Pattern.compile("체중(?:은|이|측정값은|값은)?(?:조금|약간|더)?(?:늘었|늘고|증가했|높아졌|올랐)");
    private static final Pattern WEIGHT_DOWN = Pattern.compile("체중(?:은|이|측정값은|값은)?(?:조금|약간|더)?(?:줄었|줄고|감소했|낮아졌|내려갔|빠졌)");
    private static final Pattern GOAL_TOWARD = Pattern.compile("목표.{0,15}(?:가까워졌|다가갔|(?:차이|거리)(?:가|는|도)?(?:줄었|좁아졌))");
    private static final Pattern GOAL_AWAY = Pattern.compile("목표.{0,15}(?:멀어졌|(?:차이|거리)(?:가|는|도)?(?:늘었|커졌))");
    private static final Pattern FOOD_TOPIC = Pattern.compile("식사|섭취|단백질|탄수|지방|아침|점심|저녁|끼니|음식");
    private static final Pattern EXERCISE_TOPIC = Pattern.compile("운동|걷|자전거|러닝|근력|스트레칭|활동");
    // Record counts and coverage already have server-owned numbers. Prose must not turn their
    // movement into an ambiguous claim that food intake or real activity increased/decreased.
    private static final Pattern RECORD_COUNT_TREND = Pattern.compile(
            "기록(?:이|은|도|가|건수|일수|횟수|빈도).{0,12}(?:늘|줄|증가|감소|많아|적어)"
                    + "|더\\s*(?:자주|많이|적게)\\s*(?:기록|남겼|남았)"
                    + "|기록.{0,5}(?:빈도|횟수|건수|일수).{0,8}(?:늘|줄|증가|감소|많|적)");
    private static final Pattern MULTIPLE_ACTIONS = Pattern.compile(
            "또는|아니면|혹은|그리고|더불어|추가로|[,/]"
                    + "|(?:정식|덮밥|비빔밥|볶음밥|잡곡밥|현미밥|두부|달걀|계란|닭가슴살|생선|김밥|라면|치킨|샐러드|걷기|러닝|자전거|스트레칭|근력운동)(?:이나|나)\\s*"
                    + "|\\S+이나\\s+\\S+|중\\s*(?:하나|한\\s*가지)");
    private static final Pattern FORMAL_ENDING = Pattern.compile("(?:입니다|습니다|됩니다|합시다)[.!?]?$");

    public RecordAnalysisNarrative {
        evidenceIds = List.copyOf(evidenceIds);
    }

    public static RecordAnalysisNarrative parse(String json, List<String> allowedEvidenceIds, boolean sparse) {
        try {
            if (json == null || json.isBlank() || json.length() > 2_400 || allowedEvidenceIds == null
                    || allowedEvidenceIds.isEmpty() || allowedEvidenceIds.size() > 24) throw invalid();
            Set<String> allowed = new HashSet<>(allowedEvidenceIds);
            if (allowed.size() != allowedEvidenceIds.size() || allowed.contains(null)) throw invalid();
            JsonNode root = JSON.readTree(json);
            if (root == null || !root.isObject() || root.size() != FIELDS.size()) throw invalid();
            root.fieldNames().forEachRemaining(field -> { if (!FIELDS.contains(field)) throw invalid(); });
            String headline = text(root.get("headline"), 120, sparse);
            String meaning = text(root.get("meaning"), 180, sparse);
            String nextStep = text(root.get("nextStep"), 160, sparse);
            if (RECORD_TASK.matcher(nextStep).find() || MULTIPLE_ACTIONS.matcher(nextStep).find()
                    || FOOD_TOPIC.matcher(nextStep).find() && EXERCISE_TOPIC.matcher(nextStep).find()) throw invalid();
            JsonNode ids = root.get("evidenceIds");
            if (ids == null || !ids.isArray() || ids.isEmpty() || ids.size() > 2) throw invalid();
            List<String> evidence = new ArrayList<>();
            for (JsonNode id : ids) {
                if (!id.isTextual() || !allowed.contains(id.textValue()) || evidence.contains(id.textValue())) throw invalid();
                evidence.add(id.textValue());
            }
            if (headline.equals(meaning) || headline.equals(nextStep) || meaning.equals(nextStep)) throw invalid();
            return new RecordAnalysisNarrative(headline, meaning, evidence, nextStep);
        } catch (IllegalArgumentException known) { throw known; }
        catch (Exception malformed) { throw invalid(); }
    }

    static RecordAnalysisNarrative parse(String json, Input input) {
        RecordAnalysisNarrative narrative = parse(json, input.evidenceIds(), input.sparse());
        if (input.weightEvidenceId() != null) requireWeightLink(narrative, input.weightEvidenceId(), input.recordEvidenceId(),
                input.goalKnown(), input.goalProgress(), input.weightChangeSign(), input.foodObserved(), input.exerciseObserved());
        else if (!"LEGACY".equals(input.weightStatus())) requireNoWeightTrend(narrative);
        return narrative;
    }

    /** The exact numbers stay in server facts; the interpretation must actually discuss those facts. */
    static void requireWeightLink(RecordAnalysisNarrative value, String weightId, String recordId,
            boolean goalKnown, String goalProgress, int changeSign, boolean food, boolean exercise) {
        String prose = value.headline() + " " + value.meaning();
        if (!value.evidenceIds().contains(weightId) || recordId != null && !value.evidenceIds().contains(recordId)
                || !value.headline().contains("체중") || goalKnown && !value.headline().contains("목표")
                || FOOD_TOPIC.matcher(value.headline()).find() || EXERCISE_TOPIC.matcher(value.headline()).find()
                || food && !FOOD_TOPIC.matcher(value.meaning()).find() || exercise && !EXERCISE_TOPIC.matcher(value.meaning()).find()
                || value.nextStep().length() > 90) throw invalid();
        // Reject the opposite observed/goal direction, not a causal explanation or an inferred fat change.
        String compact = prose.replaceAll("\\s+", "");
        boolean up = WEIGHT_UP.matcher(compact).find(), down = WEIGHT_DOWN.matcher(compact).find();
        boolean toward = GOAL_TOWARD.matcher(compact).find(), away = GOAL_AWAY.matcher(compact).find();
        if (changeSign < 0 && up || changeSign > 0 && down || changeSign == 0 && (up || down)
                || "TOWARD".equals(goalProgress) && away || "AWAY".equals(goalProgress) && toward
                || (!goalKnown || "UNCHANGED".equals(goalProgress) || "UNKNOWN".equals(goalProgress)) && (toward || away)) throw invalid();
    }

    static void requireNoWeightTrend(RecordAnalysisNarrative value) {
        String prose = (value.headline() + " " + value.meaning()).replaceAll("\\s+", "");
        if (WEIGHT_UP.matcher(prose).find() || WEIGHT_DOWN.matcher(prose).find()
                || GOAL_TOWARD.matcher(prose).find() || GOAL_AWAY.matcher(prose).find()) throw invalid();
    }

    /** Validate the server envelope before any provider request; no identity or extra tool inputs are needed. */
    static Input input(String json) {
        try {
            if (json == null || json.isBlank() || json.length() > 32_000) throw invalid();
            JsonNode root = JSON.readTree(json);
            if (root == null || !root.isObject() || root.size() != 3 || !root.has("record")
                    || !root.path("record").isObject() || !root.path("sparse").isBoolean()) throw invalid();
            JsonNode evidence = root.get("approvedEvidence");
            if (evidence == null || !evidence.isArray() || evidence.isEmpty() || evidence.size() > 24) throw invalid();
            List<String> ids = new ArrayList<>();
            for (JsonNode fact : evidence) {
                if (!fact.isObject() || fact.size() != 2 || !fact.path("id").isTextual() || !fact.path("text").isTextual()) throw invalid();
                String id = fact.path("id").textValue(), text = fact.path("text").textValue();
                if (!id.matches("[A-Z][A-Z0-9_]{0,31}") || ids.contains(id)
                        || text.isBlank() || text.length() > 180) throw invalid();
                ids.add(id);
            }
            JsonNode record = root.path("record"), trend = record.path("context").path("weight").path("trend");
            boolean weight = trend.isObject() && trend.path("recordedDays").asInt() >= 2 && trend.path("change").isNumber();
            boolean food = record.path("totals").path("foodRecordCount").asLong() > 0;
            boolean exercise = record.path("totals").path("exerciseRecordCount").asLong() > 0;
            if (weight && (!ids.contains(RecordAnalysisEvidence.WEIGHT_CHANGE)
                    || (food || exercise) && !ids.contains(RecordAnalysisEvidence.PERIOD_RECORDS))) throw invalid();
            JsonNode observations = record.path("context").path("weight").path("observations");
            String weightStatus = weight ? "TREND" : observations.isArray() ? observations.isEmpty() ? "NONE" : "SINGLE" : "LEGACY";
            return new Input(List.copyOf(ids), root.path("sparse").booleanValue(),
                    weight ? RecordAnalysisEvidence.WEIGHT_CHANGE : null,
                    weight && (food || exercise) ? RecordAnalysisEvidence.PERIOD_RECORDS : null,
                    weight && trend.path("goalWeight").isNumber() && trend.path("goalWeight").decimalValue().signum() > 0,
                    weight ? trend.path("goalProgress").asText("UNKNOWN") : "UNKNOWN",
                    weight ? trend.path("change").decimalValue().signum() : 0, food, exercise, weightStatus);
        } catch (IllegalArgumentException known) { throw known; }
        catch (Exception malformed) { throw invalid(); }
    }

    public String toJson() {
        try { return JSON.writeValueAsString(this); }
        catch (Exception impossible) { throw invalid(); }
    }

    private static String text(JsonNode node, int max, boolean sparse) {
        if (node == null || !node.isTextual()) throw invalid();
        String value = node.textValue();
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        if (value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT)
                || normalized.codePoints().anyMatch(Character::isDigit)
                || normalized.matches("(?s).*[<>`#*_\\[\\]{}|@].*")
                || normalized.matches("(?si).*\\b(?:https?|www)[:./].*")
                || !Pattern.compile("[가-힣]").matcher(normalized).find()
                || DANGEROUS.matcher(normalized).find()
                || VAGUE.matcher(normalized).find()
                || RECORD_COUNT_TREND.matcher(normalized).find() || FORMAL_ENDING.matcher(normalized).find()
                || CAUSAL_WEIGHT.matcher(NEGATED_CAUSAL_FRAGMENT.matcher(normalized).replaceAll("")).find()
                || sparse && SPARSE_JUDGMENT.matcher(normalized).find()) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid record-analysis narrative"); }
    record Input(List<String> evidenceIds, boolean sparse, String weightEvidenceId, String recordEvidenceId,
            boolean goalKnown, String goalProgress, int weightChangeSign, boolean foodObserved, boolean exerciseObserved,
            String weightStatus) {}
}
