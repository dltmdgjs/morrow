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
            if (RECORD_TASK.matcher(nextStep).find()) throw invalid();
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
            return new Input(List.copyOf(ids), root.path("sparse").booleanValue());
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
                || sparse && SPARSE_JUDGMENT.matcher(normalized).find()) throw invalid();
        return value;
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid record-analysis narrative"); }
    record Input(List<String> evidenceIds, boolean sparse) {}
}
