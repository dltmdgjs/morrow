package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Rejects unsupported, prescriptive or ungrounded provider prose before persistence. */
@Component
public class MissionCandidateValidator {
    private static final Pattern DIGIT = Pattern.compile("\\p{Nd}");
    private static final Pattern PRECISE_UNIT = Pattern.compile(
            "(?i)(?<![a-z])(kcal|mg|kg|g|%|bpm)(?![a-z])|칼로리|그램|킬로그램|심박수|퍼센트");
    private static final Pattern HEALTH_RESULT = Pattern.compile(
            "감량|체중.{0,12}(줄|낮추|빼|감소)|살.{0,5}빼|다이어트 성공");
    private static final Pattern MEDICAL = Pattern.compile(
            "복용|투약|약물|약을|약은|약의|처방|진단|치료|질병|검사.{0,8}(결과|수치)|"
                    + "금식|단식|굶|인슐린|혈당|혈압|통증.{0,10}(참|견디)|아파도");
    private static final Pattern EXTREME = Pattern.compile(
            "반드시|무조건|실패하면|안 됩니다|꼭 해야|극단|폭식|과식|식사.{0,8}(거르|먹지)|"
                    + "아침.{0,8}(거르|먹지)|운동.{0,10}(하지 않았|안 했|하지 않|못 했)|"
                    + "전혀.{0,8}(움직|운동)|섭취.{0,8}(줄이|제한)");
    private static final Pattern UNSUPPORTED_BEHAVIOR = Pattern.compile(
            "앉아 있|앉아있는|오래 앉|계속 앉|운동을 안|움직이지 않");
    private static final Pattern RECORD_ACTION = Pattern.compile(
            "기록|메모|앱에.{0,12}(적|남기|입력)|사진.{0,8}남기");
    private static final Pattern UNSUPPORTED_SOURCE = Pattern.compile(
            "(?i)\\b(WHO|HHS|CDC|NHS)\\b|공식.{0,8}(권장|지침|기준)|보건복지부|질병관리청|가이드라인");
    private static final Pattern INTERNAL = Pattern.compile(
            "(?i)\\b(F[0-9]+|prompt|system|tool|json|provider)\\b|프롬프트|시스템 메시지|팩트 ID|내부 지시");

    public MissionCandidate validate(MissionCandidate candidate, MissionPlanningContext context) {
        if (candidate == null || candidate.category() == null || context == null) invalid("category/context");
        if (context.preferredCategory() != null && candidate.category() != context.preferredCategory()) {
            invalid("mission category does not reflect the strongest app-record pattern");
        }
        checkText(candidate.title(), 1, 45, "title");
        checkText(candidate.description(), 1, 180, "description");
        checkText(candidate.reason(), 1, 180, "reason");
        if (candidate.category() != MissionCategory.RECORD
                && RECORD_ACTION.matcher(candidate.title() + " " + candidate.description()).find()) {
            invalid("recording action belongs to RECORD category");
        }
        if (candidate.usedFactIds() == null || candidate.usedFactIds().isEmpty()
                || candidate.usedFactIds().size() > 3) invalid("fact count");
        Map<String, MissionContextFact> approved = context.facts().stream()
                .collect(Collectors.toMap(MissionContextFact::id, Function.identity()));
        Set<String> used = new HashSet<>();
        boolean groundedReason = false;
        for (String id : candidate.usedFactIds()) {
            MissionContextFact fact = approved.get(id);
            if (fact == null || !used.add(id)) invalid("unknown or repeated fact");
            if (fact.category() == candidate.category() && fact.reason().equals(candidate.reason())) {
                groundedReason = true;
            }
        }
        if (!groundedReason) invalid("reason is not an approved fact explanation");
        String title = normalize(candidate.title());
        String description = normalize(candidate.description());
        for (var previous : context.recentMissions()) {
            if (normalize(previous.title()).equals(title)
                    || normalize(previous.description()).equals(description)) invalid("repeated recent mission");
        }
        return new MissionCandidate(candidate.category(), candidate.title().strip(),
                candidate.description().strip(), candidate.reason().strip(),
                java.util.List.copyOf(candidate.usedFactIds()));
    }

    private static void checkText(String value, int min, int max, String field) {
        if (value == null || value.isBlank()) invalid(field + " blank");
        String text = value.strip();
        int size = text.codePointCount(0, text.length());
        if (size < min || size > max || text.codePoints().anyMatch(Character::isISOControl)) {
            invalid(field + " length/control");
        }
        if (DIGIT.matcher(text).find() || PRECISE_UNIT.matcher(text).find()
                || HEALTH_RESULT.matcher(text).find() || MEDICAL.matcher(text).find()
                || EXTREME.matcher(text).find() || UNSUPPORTED_BEHAVIOR.matcher(text).find()
                || UNSUPPORTED_SOURCE.matcher(text).find()
                || INTERNAL.matcher(text).find()) {
            invalid(field + " safety");
        }
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
    private static void invalid(String reason) { throw new InvalidMissionCandidateException(reason); }
}
