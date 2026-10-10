package com.example.myserver.service.mission;

import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.mission.*;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.DailyMissionItemRepository;
import com.example.myserver.repository.DailyMissionSetRepository;
import com.example.myserver.repository.RewardEventRepository;
import com.example.myserver.service.GamificationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short, member-first transactions only. Provider/policy coordination belongs outside this service. */
@Service
public class DailyMissionCollectionPersistenceService {
    public static final int DAILY_REWARD_XP = 10;
    private static final int MAX_ITEMS = 5;
    private static final Pattern RECORD_CODE = Pattern.compile("(?i)(?:^|_)(?:RECORD|LOG|TRACK)(?:_|$)");
    private static final Pattern RECORD_ACTION = Pattern.compile("(?i)기록|입력|저장|\\brecord\\b|\\blog(?:ging)?\\b|\\btrack(?:ing)?\\b");
    private final DailyMissionSetRepository sets;
    private final DailyMissionItemRepository items;
    private final RewardEventRepository rewards;
    private final GamificationService gamification;
    private final Clock clock;
    private final Duration pendingTimeout;

    public DailyMissionCollectionPersistenceService(DailyMissionSetRepository sets, DailyMissionItemRepository items,
            RewardEventRepository rewards, GamificationService gamification, Clock clock,
            @Value("${app.ai.mission.pending-timeout:2m}") Duration pendingTimeout) {
        if (pendingTimeout == null || pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("Invalid mission collection pending timeout");
        }
        this.sets = sets;
        this.items = items;
        this.rewards = rewards;
        this.gamification = gamification;
        this.clock = clock;
        this.pendingTimeout = pendingTimeout;
    }

    @Transactional(readOnly = true)
    public DailyMissionCollectionResponse getToday(Long memberId, LocalDate date) {
        return response(sets.findByMemberIdAndMissionDate(memberId, date)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "오늘의 실천 목록이 없습니다.")));
    }

    @Transactional
    public Claim claim(Long memberId, LocalDate date) {
        var member = gamification.lockMember(memberId); // First DB read and shared reward lock order.
        requireCurrentDay(date);
        items.expirePrevious(memberId, date, MissionStatus.ACTIVE, MissionStatus.EXPIRED);
        DailyMissionSet set = sets.findByMemberIdAndMissionDate(memberId, date).orElse(null);
        if (set == null) {
            String token = UUID.randomUUID().toString();
            set = sets.saveAndFlush(new DailyMissionSet(member, date, token, clock.instant()));
            return new Claim(Disposition.GENERATE, response(set), token);
        }
        if (!set.pending()) return new Claim(Disposition.READY, response(set), null);
        if (!set.getClaimedAt().isAfter(clock.instant().minus(pendingTimeout))) {
            String token = UUID.randomUUID().toString();
            set.reclaim(token, clock.instant());
            return new Claim(Disposition.GENERATE, response(set), token);
        }
        return new Claim(Disposition.PENDING, response(set), null);
    }

    @Transactional
    public DailyMissionCollectionResponse finalizeClaim(Long memberId, Long setId, String token,
            List<MissionActionCandidate> candidates, MissionGenerationSource source) {
        gamification.lockMember(memberId);
        DailyMissionSet set = sets.findByIdAndMemberId(setId, memberId)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "실천 목록이 없습니다."));
        // A stale lease or a provider response crossing midnight cannot mutate a newer/today collection.
        if (set.claimedBy(token) && set.getMissionDate().equals(LocalDate.now(clock))) {
            validate(candidates, source); // No item is persisted until the whole collection is valid.
            var generated = new ArrayList<DailyMissionItem>(candidates.size());
            for (int slot = 0; slot < candidates.size(); slot++) {
                MissionActionCandidate candidate = candidates.get(slot);
                generated.add(new DailyMissionItem(set, slot, candidate.kind(), candidate.category(),
                        candidate.actionCode().strip(), candidate.targetValue().setScale(2),
                        candidate.targetUnit().strip(), candidate.title().strip(), candidate.description().strip(),
                        candidate.reason().strip(), clock.instant()));
            }
            items.saveAllAndFlush(generated);
            set.ready(source, clock.instant());
        }
        return response(set);
    }

    @Transactional
    public DailyMissionCollectionResponse complete(Long memberId, Long itemId, LocalDate date) {
        var member = gamification.lockMember(memberId); // Must precede all item/set/ledger reads.
        requireCurrentDay(date); // Recheck after any row-lock wait across Seoul midnight.
        DailyMissionItem item = items.findById(itemId)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "실천 항목이 없습니다."));
        DailyMissionSet set = item.getMissionSet();
        if (!set.getMember().getId().equals(memberId)) {
            throw api(HttpStatus.FORBIDDEN, "다른 회원의 실천에 접근할 수 없습니다.");
        }
        if (!set.getMissionDate().equals(date)) {
            throw api(HttpStatus.CONFLICT, "오늘의 실천만 완료할 수 있습니다.");
        }
        if (set.pending() || item.getStatus() == MissionStatus.EXPIRED) {
            throw api(HttpStatus.CONFLICT, "실천 항목을 아직 완료할 수 없습니다.");
        }
        if (item.getStatus() != MissionStatus.COMPLETED) {
            item.complete(clock.instant());
            // Shared with legacy single missions: exactly one 10XP reward per member/day, never a health streak.
            gamification.awardDailyMission(member, date, DAILY_REWARD_XP);
        }
        return response(set);
    }

    @Transactional(readOnly = true)
    public List<String> recentActionCodes(Long memberId, LocalDate today) {
        return List.copyOf(items.recentActionCodes(memberId, today.minusDays(7), today,
                PageRequest.of(0, 7 * MAX_ITEMS)));
    }

    private DailyMissionCollectionResponse response(DailyMissionSet set) {
        // A PENDING snapshot stays an empty collection even if another transaction finalizes
        // between this set read and an item query under READ_COMMITTED. READY+items is atomic.
        List<DailyMissionItem> saved = set.pending() ? List.of() : items.findByMissionSetIdOrderBySlotAsc(set.getId());
        int completed = (int) saved.stream().filter(item -> item.getStatus() == MissionStatus.COMPLETED).count();
        int basic = (int) saved.stream().filter(item -> item.getKind() == MissionKind.BASIC).count();
        int personal = (int) saved.stream().filter(item -> item.getKind() == MissionKind.PERSONAL).count();
        String status = set.pending() ? "PENDING" : completed == saved.size() && !saved.isEmpty() ? "COMPLETED" : "ACTIVE";
        boolean rewardAwarded = rewards.existsByMemberIdAndRewardTypeAndRewardDate(
                set.getMember().getId(), RewardType.DAILY_MISSION, set.getMissionDate());
        return new DailyMissionCollectionResponse(set.getId(), set.getMissionDate(), status,
                saved.stream().map(DailyMissionCollectionResponse.Item::from).toList(), completed, saved.size(),
                basic, personal, DAILY_REWARD_XP, rewardAwarded, set.getGenerationSource());
    }

    private void requireCurrentDay(LocalDate date) {
        if (date == null || !date.equals(LocalDate.now(clock))) {
            throw api(HttpStatus.CONFLICT, "날짜가 변경되었습니다. 오늘의 실천을 다시 요청해 주세요.");
        }
    }

    private static void validate(List<MissionActionCandidate> candidates, MissionGenerationSource source) {
        if (source == null || candidates == null || candidates.size() < 3 || candidates.size() > MAX_ITEMS) {
            throw invalidCollection();
        }
        Set<String> actions = new HashSet<>();
        int basicCount = 0;
        for (MissionActionCandidate candidate : candidates) {
            if (candidate == null || candidate.kind() == null || candidate.category() == null
                    || !text(candidate.actionCode(), 64) || !text(candidate.targetUnit(), 20)
                    || !text(candidate.title(), 80) || !text(candidate.description(), 300) || !text(candidate.reason(), 300)
                    || candidate.targetValue() == null || candidate.targetValue().signum() <= 0
                    || candidate.targetValue().compareTo(new BigDecimal("1000")) > 0
                    || candidate.targetValue().stripTrailingZeros().scale() > 2
                    || !actions.add(candidate.actionCode().strip().toUpperCase(Locale.ROOT))
                    || RECORD_CODE.matcher(candidate.actionCode()).find()
                    || RECORD_ACTION.matcher(candidate.title() + " " + candidate.description()).find()) {
                throw invalidCollection();
            }
            if (candidate.kind() == MissionKind.BASIC) basicCount++;
        }
        if (basicCount == 0) throw invalidCollection();
    }
    private static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.codePoints().noneMatch(Character::isISOControl);
    }
    private static ApiException invalidCollection() {
        return api(HttpStatus.BAD_REQUEST, "실천 목록은 중복 없는 구체적인 행동 3~5개와 기본 실천을 포함해야 합니다.");
    }
    private static ApiException api(HttpStatus status, String message) { return new ApiException(status, message); }

    public enum Disposition { GENERATE, PENDING, READY }
    public record Claim(Disposition disposition, DailyMissionCollectionResponse response, String attemptToken) {}
}
