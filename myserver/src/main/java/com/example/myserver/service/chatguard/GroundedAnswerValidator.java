package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.stereotype.Component;

/** Untrusted draft prose is never returned. Only exact, reviewed candidate sentences can survive. */
@Component
public class GroundedAnswerValidator {
    public static final String NO_KNOWLEDGE = "현재 등록된 공식 근거에서 이 질문을 뒷받침할 내용을 확인하지 못했어요. 확인되지 않은 권고나 수치는 안내하지 않겠습니다.";
    public static final String NO_PERSONAL_FACTS = "요청한 앱 기록을 확인하지 못했어요. 확인되지 않은 기록이나 실제 생활 습관을 추정하지 않겠습니다.";
    public static final String MIXED_LIMIT = "위 수치는 앱에 저장된 기록만을 나타냅니다. 기록 누락이나 운동 강도를 알 수 없으므로 실제 활동량 또는 권장량 충족 여부로 단정할 수는 없어요.";
    public static final String SCHEMA = """
        {"type":"object","additionalProperties":false,
         "properties":{"answer":{"type":"string"},
          "claims":{"type":"array","items":{"type":"object","additionalProperties":false,
           "properties":{"claimId":{"type":"string"},"text":{"type":"string"},
            "evidenceIds":{"type":"array","items":{"type":"string"}},
            "sourceId":{"type":"string"},"section":{"type":"string"}},
           "required":["claimId","text","evidenceIds","sourceId","section"]}},
          "usedEvidenceIds":{"type":"array","items":{"type":"string"}}},
         "required":["answer","claims","usedEvidenceIds"]}
        """;
    private final ObjectMapper mapper;
    public GroundedAnswerValidator(ObjectMapper mapper) {
        this.mapper = mapper.copy().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    public record ValidatedAnswer(String text, List<GroundedCandidate> accepted) {}

    public ValidatedAnswer validate(String draft, List<GroundedCandidate> candidates,
            boolean personal, boolean knowledgeRequired, ChatAttemptAudit audit) {
        long start = System.nanoTime();
        List<GroundedCandidate> valid = new ArrayList<>();
        try {
            if (draft == null || draft.length() > 32_000) throw new IllegalArgumentException();
            JsonNode root = mapper.readTree(draft);
            if (root == null || !root.isObject() || root.size() != 3
                    || !root.path("answer").isTextual() || !root.path("claims").isArray()
                    || root.path("claims").size() > 12 || !root.path("usedEvidenceIds").isArray()
                    || root.path("usedEvidenceIds").size() > 20) throw new IllegalArgumentException();
            Map<String, GroundedCandidate> byId = new LinkedHashMap<>();
            Set<String> actualEvidence = new HashSet<>();
            for (var c : candidates) {
                if (c.knowledge() && !Set.of("US_HHS_PHYSICAL_ACTIVITY", "UK_EATWELL_GUIDE").contains(c.sourceId())) continue;
                byId.put(c.claimId(), c); actualEvidence.add(c.evidenceId());
            }
            Set<String> seen = new HashSet<>();
            for (var claim : root.path("claims")) {
                var expected = byId.get(claim.path("claimId").asText());
                boolean good = claim.isObject() && claim.size() == 5 && expected != null
                        && claim.path("claimId").isTextual() && claim.path("text").isTextual()
                        && claim.path("sourceId").isTextual() && claim.path("section").isTextual();
                JsonNode ids = claim.path("evidenceIds");
                if (!ids.isArray() || ids.size() != 1 || !actualEvidence.contains(ids.path(0).asText())) {
                    audit.increment("fakeEvidenceIds"); good = false;
                }
                if (expected != null) {
                    if (!expected.sourceId().equals(claim.path("sourceId").asText())) {
                        audit.increment("sourceMismatches"); good = false;
                    }
                    if (!expected.section().equals(claim.path("section").asText())) {
                        audit.increment("sectionMismatches"); good = false;
                    }
                    if (!expected.evidenceId().equals(ids.path(0).asText())) { audit.increment("fakeEvidenceIds"); good = false; }
                    // Exact reviewed text binds numbers, units AND meaning (not a digit whitelist).
                    if (!expected.text().equals(claim.path("text").asText())) good = false;
                }
                if (!good) {
                    audit.increment("unsupportedClaims"); audit.increment("validationRejects");
                    if (claim.path("text").asText().matches("(?s).*\\d.*")) audit.increment("unsupportedNumericClaims");
                } else if (seen.add(expected.claimId()) && valid.size() < 6) valid.add(expected);
            }
            Set<String> declared = new HashSet<>();
            for (var id : root.path("usedEvidenceIds")) {
                if (!id.isTextual() || !actualEvidence.contains(id.asText())) { audit.increment("fakeEvidenceIds"); audit.increment("validationRejects"); }
                declared.add(id.asText());
            }
            Set<String> used = new HashSet<>(); valid.forEach(c -> used.add(c.evidenceId()));
            if (!used.equals(declared)) audit.increment("validationRejects");
            String joined = valid.stream().map(GroundedCandidate::text).reduce((a,b) -> a + "\n" + b).orElse("");
            if (!joined.equals(root.path("answer").asText())) audit.increment("validationRejects");
            // Even syntactically valid answer/usedEvidenceIds are not trusted as output or citations.
        } catch (Exception invalid) {
            valid.clear(); audit.increment("validationRejects");
        } finally { audit.timing("validationMs", System.nanoTime() - start); }
        return new ValidatedAnswer(render(valid, personal, knowledgeRequired), List.copyOf(valid));
    }

    static String render(List<GroundedCandidate> valid, boolean personal, boolean knowledgeRequired) {
        List<GroundedCandidate> facts = valid.stream().filter(c -> !c.knowledge()).toList();
        List<GroundedCandidate> knowledge = valid.stream().filter(GroundedCandidate::knowledge).toList();
        List<String> parts = new ArrayList<>();
        if (personal) {
            parts.add(facts.isEmpty() ? NO_PERSONAL_FACTS : String.join("\n", facts.stream().map(GroundedCandidate::text).toList()));
        }
        if (knowledgeRequired) {
            if (knowledge.isEmpty()) parts.add(NO_KNOWLEDGE);
            else {
                parts.add("일반 성인 공식 근거:\n" + String.join("\n", knowledge.stream().map(c -> c.text() + " [" + c.evidenceId() + "]").toList()));
                if (personal) parts.add(MIXED_LIMIT);
                LinkedHashMap<String, String> citations = new LinkedHashMap<>();
                for (var c : knowledge) citations.put(c.evidenceId(), "[" + c.evidenceId() + "] "
                        + ReviewedKnowledgeCatalog.sourceTitle(c.sourceId()) + " — " + c.section());
                parts.add(String.join("\n", citations.values()));
            }
        }
        if (parts.isEmpty()) parts.add(NO_KNOWLEDGE);
        String output = String.join("\n\n", parts);
        // Never truncate in the middle of a disclaimer or citation. Remove whole claims instead.
        if (output.length() > 2000 && !valid.isEmpty()) return render(valid.subList(0, valid.size() - 1), personal, knowledgeRequired);
        return output;
    }
}
