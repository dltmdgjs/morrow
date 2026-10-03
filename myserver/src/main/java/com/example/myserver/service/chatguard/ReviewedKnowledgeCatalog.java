package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.tool.HealthKnowledgeToolResult;
import com.example.myserver.knowledge.KnowledgeRetrievalStatus;
import com.example.myserver.knowledge.KnowledgeSearchIntent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * Bounded semantic validator for the reviewed 4.8 corpus, not a general entailment model.
 * A translation is permitted only for its exact source + section + UTF-8 content hash.
 * This binds units, population, modality and meaning together, unlike number membership.
 * Changed/new chunks remain searchable but cannot yield advice until explicitly reviewed.
 */
@Component
public class ReviewedKnowledgeCatalog {
    private static final String HHS = "US_HHS_PHYSICAL_ACTIVITY";
    private static final String EATWELL = "UK_EATWELL_GUIDE";
    private record Entry(String source, String section, String sha256, List<String> sentences) {}
    private static Entry h(String section, String hash, String... text) {
        return new Entry(HHS, "Chapter 4 / " + section, hash, List.of(text));
    }
    private static Entry e(String section, String hash, String... text) {
        return new Entry(EATWELL, section, hash, List.of(text));
    }
    // Reviewed against the persisted public 2018 HHS / 2018v4 Eatwell chunks, 2026-09-20.
    // No user query, member value or personal record is stored in this catalog.
    private static final List<Entry> ENTRIES = List.of(
        h("Key Guidelines for Adults", "056976f73265c20e6f742e7aa5de1260d591fa08c49bc081cd98e97c67f2ad4f",
            "일반 성인은 하루 중 더 많이 움직이고 덜 앉아 있는 것이 좋으며, 조금이라도 신체활동을 하는 편이 전혀 하지 않는 것보다 낫습니다.",
            "상당한 건강상 이득을 위한 일반 성인 기준은 주당 중강도 유산소 활동 150~300분 또는 고강도 유산소 활동 75~150분, 혹은 이에 상응하는 두 강도의 조합입니다.",
            "일반 성인은 주요 근육군을 사용하는 중강도 이상의 근력 활동을 주 2일 이상 하는 것이 권장됩니다."),
        h("Inactive or Insufficiently Active Adults", "b7147ac76a60be29cff452425e126241366cf705809ba574cce24e3a7a97dcf2",
            "비활동적이거나 활동량이 부족한 성인은 가벼운 강도 또는 중강도 활동을 짧게 시작해, 한 주에 나누어 실시하면서 점진적으로 늘릴 수 있습니다.",
            "앉아 있는 시간을 가벼운 신체활동으로 바꾸는 것만으로도 건강상 이득을 얻을 수 있습니다."),
        h("Gradual Walking", "54ed2e1c3389a45ee97f7da0d5de432e2aee12654ecb66318130a727fabd6078",
            "부상 위험을 줄이려면 신체활동량을 몇 주에서 몇 달에 걸쳐 점진적으로 늘리는 것이 중요합니다.",
            "HHS는 비활동적인 사람의 걷기 시작 예시로 하루 여러 차례 5분씩 주 5~6일 걷고, 이후 회당 10분씩 하루 3회로 점차 늘리는 방식을 제시합니다. 이는 모든 사람에게 정해진 처방이 아니라 점진적 증가의 예시입니다."),
        h("Active Adults", "c1013b3e980b0a02b80e33bb9f2655f1cd6c30cbc65018b67c35a8f594b69597",
            "이미 기본 신체활동 지침을 충족하는 성인도 앉아 있는 시간을 줄이거나 신체활동량을 늘리면 추가 이득을 얻을 수 있습니다.",
            "이미 활동적인 성인은 중강도 활동을 주당 300분 쪽으로 늘려 추가 이득을 얻을 수 있으며, 여러 활동을 섞으면 과사용에 따른 부상 위험을 줄이는 데 도움이 됩니다."),
        h("Aerobic Activity", "f64ba3fccf514fb6bb1566014585019aa5bd974dce3c0288e3afffb8a3450f11",
            "유산소 활동에는 달리기, 빠르게 걷기, 자전거 타기, 춤, 수영처럼 큰 근육을 지속적이고 리듬 있게 사용하는 활동이 포함됩니다.",
            "유산소 활동에서는 개별 활동 한 번의 길이보다 중강도와 고강도 활동의 총량이 더 중요합니다."),
        h("Flexibility Activities", "c3ba4d1d1295f7cb89f681ddadcad28ed0ec76be2db6966b6c886ec15e534315",
            "스트레칭은 유연성을 높일 수 있지만, 유연성 활동만으로는 유산소 및 근력 활동 지침을 충족하지 않습니다.",
            "유연성 향상 자체의 건강상 이득이나 부상 감소 효과는 이 지침에서 확실하게 입증된 것으로 제시되지 않습니다."),
        h("Gradual Muscle Strengthening", "69ef6926662177067b51ed459d44cc3048b6d9249124f4bc3b89ff94c731402f",
            "근력 활동도 가벼운 강도에서 시작해 빈도와 강도를 점진적으로 높이는 방식으로 늘릴 수 있습니다."),
        h("How Many Days a Week and for How Long", "304c4e1b1f2ad76bf2c5f9a6c9c39ff5eb2ef9568bab8c563e84a7ff6b632d0b",
            "유산소 활동은 가능하면 한 주에 나누어 실시하는 것이 좋으며, 활동 시간을 하루와 한 주에 어떻게 나눌지는 개인의 여건에 맞출 수 있습니다."),
        h("Maintaining a Healthy Body Weight", "4baf8b6394955d188323aa36e3ea8581255bd0cc883ae350922b86aefa9d168c",
            "건강한 체중을 유지하려면 신체활동과 적절한 식사가 함께 중요하며, 필요한 활동량은 사람마다 크게 다를 수 있습니다.",
            "신체활동의 건강상 이득은 일반적으로 체중 변화 여부와 별개로 얻을 수 있습니다."),
        h("Muscle-Strengthening Activity", "d205039ce5fca4c8cf045c70158ea2f8422d2138fd03ddaad988c950b19da682",
            "일반 성인은 다리·엉덩이·등·가슴·복부·어깨·팔 등 주요 근육군을 사용하는 중강도 이상의 근력 활동을 주 2일 이상 하는 것이 권장됩니다.",
            "HHS는 근력 활동에 대해 특정한 총 운동 시간을 권장하지는 않습니다."),
        h("Talk Test", "0b830b31f305fd42b9fd098ca51f35a730793086e2ad9c5c50bc5c57046e16ee",
            "말하기 검사에서는 중강도 활동 중에는 대화는 가능하지만 노래하기는 어렵고, 고강도 활동 중에는 숨을 고르지 않고 몇 마디 이상 말하기 어렵습니다."),
        h("Walking", "fef2cc19c92b59dd31dbfd26e59f47b32c76a86fa26c4f29188742989629d992",
            "걷기는 특별한 기술이나 장비 없이 시작하고 유지하기 쉬운 신체활동입니다."),
        h("Warm-Up and Cool-Down", "facce360767e92915e8604816489a5eee828700a98c0a29b64fc712864a52049",
            "준비 운동과 정리 운동은 같은 활동을 더 느리고 낮은 강도로 하며 심박수를 점진적으로 변화시키는 방식으로 할 수 있습니다.",
            "준비 운동과 정리 운동 시간은 그 강도가 중강도 이상일 때 유산소 활동량에 포함됩니다."),
        e("Healthy diet / How can the Eatwell Guide help", "9b00bf51b193fe835fa4cac952edea6d95347ad927b7d6b91dc801a97050e65a",
            "Eatwell Guide는 여러 식품군을 다양하게 먹고, 통곡물 등 섬유질이 많은 전분 식품과 과일·채소를 포함하는 균형 잡힌 식사를 안내합니다.",
            "Eatwell Guide는 과일과 채소를 매일 다양한 종류로 적어도 5회분 먹도록 안내합니다.",
            "Eatwell Guide는 일반적인 수분 섭취 안내로 하루 6~8컵의 수분을 제시합니다."),
        e("Healthy diet / How does it work", "89af65942feba7db56e09a1af2b644b31240519abb45ac1360f696d85d4c2231",
            "균형 잡힌 식사를 위해 여러 식품군에서 다양한 식품을 선택하면 폭넓은 영양소를 섭취하는 데 도움이 됩니다.",
            "지방·소금·당이 많은 식품은 덜 자주, 소량으로 먹고, 식물성 불포화 지방도 에너지가 높으므로 소량을 사용하는 것이 안내됩니다."),
        e("Food groups / Fruit and vegetables", "87b098394afee2081a8e5cf9d2757623ca3025c749d554590d902dc90a8ce4b4",
            "Eatwell Guide는 과일과 채소를 매일 다양한 종류로 적어도 5회분 먹도록 안내하며, 신선·냉동·통조림 등 다양한 형태를 활용할 수 있습니다."),
        e("Food groups / Starchy carbohydrates", "4388e79e192c2fd4d7e4ff4d5c08a59a510d0a9252b446e445fcf2f7e6434371",
            "전분 식품은 통곡물이나 섬유질이 많은 종류를 선택하고, 조리 과정에서 더하는 지방에 유의할 수 있습니다."),
        e("Food groups / Dairy and alternatives", "a29c85f637ac1695931e0de1082e816d685b8d855f3f27482bf6d66ff54efbe0",
            "우유와 유제품은 단백질과 칼슘 등을 제공하며, 지방이 적은 종류를 선택할 수 있습니다."),
        e("Food groups / Protein and legumes", "a7c99c86eb38e4a219abe66a31cf3eda7c8f2725f4d35e9a295072df01c61f3b",
            "콩·완두·렌틸콩 같은 콩류는 단백질과 섬유질을 제공하고 자연적으로 지방이 적어, 균형 잡힌 식사에 활용할 수 있습니다."),
        e("Food labelling", "e28c927bd909cc4bf7e748661c49cab415ed263d71ea304d72bf414fc180bb18",
            "식품 영양표시의 에너지, 지방, 포화지방, 당, 소금을 비교하면 식품 선택에 도움이 됩니다.")
    );

    public List<GroundedCandidate> candidates(HealthKnowledgeToolResult result, KnowledgeSearchIntent intent,
            ChatAttemptAudit audit) {
        if (result == null || result.status() != KnowledgeRetrievalStatus.OK || !intent.shouldSearch()) return List.of();
        List<GroundedCandidate> candidates = new ArrayList<>();
        for (int i = 0; i < Math.min(result.chunks().size(), 5); i++) {
            var chunk = result.chunks().get(i);
            // Log only reviewed public metadata, never arbitrary strings injected into a result.
            if (ENTRIES.stream().anyMatch(e -> e.source().equals(chunk.sourceId()) && e.section().equals(chunk.section())))
                audit.retrieved(chunk.sourceId(), chunk.section());
            if (!intent.supportsSection(chunk.sourceId(), chunk.section())) continue;
            String hash = hash(chunk.content());
            for (Entry entry : ENTRIES) {
                if (!entry.source().equals(chunk.sourceId()) || !entry.section().equals(chunk.section())
                        || !entry.sha256().equals(hash)) continue;
                audit.evidence(entry.source(), entry.section());
                for (String sentence : entry.sentences()) {
                    candidates.add(new GroundedCandidate("C" + (candidates.size() + 1), "K" + (i + 1),
                            sentence, entry.source(), entry.section()));
                }
            }
        }
        return List.copyOf(candidates);
    }

    public static String sourceTitle(String sourceId) {
        return switch (sourceId) {
            case HHS -> "HHS · Physical Activity Guidelines for Americans";
            case EATWELL -> "Eatwell Guide";
            default -> throw new IllegalArgumentException("Unreviewed knowledge source");
        };
    }
    private static String hash(String content) {
        if (content == null) return "";
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
