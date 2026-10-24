package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.workout.WorkoutPlan;
import com.example.myserver.domain.workout.WorkoutPlanItem;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.dto.workout.*;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.WorkoutPlanItemRepository;
import com.example.myserver.repository.WorkoutPlanRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Explicit user confirmation is the only write path; generation and GET never create plans/records. */
@Service
public class WorkoutPlanService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final WorkoutPlanRepository plans;
    private final WorkoutPlanItemRepository items;
    private final ChatMessageRepository messages;
    private final GamificationService gamification;
    private final MemberService members;
    private final ExerciseMasterService masters;
    private final ExerciseRecordService exercises;
    private final Clock clock;

    public WorkoutPlanService(WorkoutPlanRepository plans, WorkoutPlanItemRepository items,
            ChatMessageRepository messages, GamificationService gamification, MemberService members,
            ExerciseMasterService masters, ExerciseRecordService exercises, Clock clock) {
        this.plans = plans;
        this.items = items;
        this.messages = messages;
        this.gamification = gamification;
        this.members = members;
        this.masters = masters;
        this.exercises = exercises;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public WorkoutPlanCollectionResponse get(Long memberId, LocalDate date) {
        members.require(memberId);
        if (date == null) throw new IllegalArgumentException("운동 계획 날짜가 필요합니다.");
        return response(memberId, date);
    }

    @Transactional
    public WorkoutPlanCollectionResponse create(Long memberId, WorkoutPlanCreateRequest request) {
        var member = gamification.lockMember(memberId); // Must be the first database read.
        requireToday(request.date());
        // Durable replay even when the user has since deleted the originating chat.
        if (plans.findByMemberIdAndDateAndSourceMessageId(memberId, request.date(), request.sourceMessageId()).isPresent())
            return response(memberId, request.date());
        if (plans.countByMemberIdAndDate(memberId, request.date()) >= 100)
            throw api(HttpStatus.CONFLICT, "오늘 저장할 수 있는 운동 계획 수를 초과했습니다.");
        var message = messages.findOwnedById(request.sourceMessageId(), memberId)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "운동 추천 메시지를 찾을 수 없습니다."));
        if (message.getRole() != ChatMessageRole.ASSISTANT || !message.getConversation().isActive()
                || message.getConversation().getRoomTitle() == null || message.getReplyToUserMessage() == null
                || message.getReplyToUserMessage().getResponseStatus() != ChatResponseStatus.SUCCEEDED)
            throw api(HttpStatus.BAD_REQUEST, "완료된 채팅방의 운동 추천만 계획으로 만들 수 있습니다.");
        ChatPresentationResponse snapshot = ChatPresentationCodec.decode(message.getPresentationJson());
        if (snapshot == null) throw api(HttpStatus.BAD_REQUEST, "확인된 운동 추천 정보가 없습니다.");
        List<ChatPresentationResponse.Block> blocks = snapshot.blocks().stream()
                .filter(block -> "WORKOUT_OPTIONS".equals(block.type())).toList();
        if (blocks.size() != 1) throw api(HttpStatus.BAD_REQUEST, "확인된 운동 추천 정보가 없습니다.");
        var block = blocks.get(0);
        if (!request.date().toString().equals(block.startDate()) || !request.date().toString().equals(block.endDate()))
            throw api(HttpStatus.CONFLICT, "이 추천은 오늘의 운동 계획으로 만들 수 없습니다. 오늘 운동을 다시 추천받아 주세요.");
        var proposed = block.workouts();
        if (proposed.isEmpty() || proposed.size() > 5
                || proposed.stream().mapToInt(option -> option.durationMinutes()).sum() > 240)
            throw api(HttpStatus.BAD_REQUEST, "운동 계획은 최대 5개, 합계 240분까지 만들 수 있습니다.");
        var seen = new HashSet<Long>();
        var verified = new ArrayList<ChatPresentationResponse.WorkoutOption>();
        for (var option : proposed) {
            var master = masters.requireActive(option.exerciseMasterId());
            if (!seen.add(master.getId()) || master.getInputType() != ExerciseInputType.DURATION
                    || !master.getName().equals(option.name()))
                throw api(HttpStatus.CONFLICT, "운동 기준 정보가 변경되었습니다. 오늘 운동을 다시 추천받아 주세요.");
            verified.add(option);
        }
        WorkoutPlan plan = plans.saveAndFlush(new WorkoutPlan(member, request.date(), message.getId(),
                "오늘의 운동", clock.instant()));
        var saved = new ArrayList<WorkoutPlanItem>();
        for (int slot = 0; slot < verified.size(); slot++) {
            var option = verified.get(slot);
            saved.add(new WorkoutPlanItem(plan, slot, option.exerciseMasterId(), option.name(),
                    option.durationMinutes(), option.reason()));
        }
        items.saveAllAndFlush(saved);
        return response(memberId, request.date());
    }

    @Transactional
    public WorkoutPlanCollectionResponse complete(Long memberId, Long planId, Long itemId,
            WorkoutPlanCompleteRequest request) {
        gamification.lockMember(memberId); // Serializes taps/retries/devices with all record mutations.
        requireToday(request.date()); // Recheck after a lock wait across midnight.
        var plan = plans.findByIdAndMemberId(planId, memberId)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "운동 계획을 찾을 수 없습니다."));
        if (!plan.getDate().equals(request.date()))
            throw api(HttpStatus.CONFLICT, "오늘의 운동 계획만 완료할 수 있습니다.");
        var item = items.findByIdAndPlanId(itemId, planId)
                .orElseThrow(() -> api(HttpStatus.NOT_FOUND, "운동 계획 항목을 찾을 수 없습니다."));
        com.example.myserver.dto.record.RecordFeedbackResponse feedback = null;
        if (!item.isCompleted()) {
            // Existing MET/weight/reward policy participates in this same transaction. A failure
            // rolls back both the record and the check; no AI calorie or manual zero is accepted.
            var record = exercises.createFromMaster(memberId, new ExerciseMasterRecordRequest(
                    plan.getDate(), item.getExerciseMasterId(), item.getDurationMinutes()));
            feedback = record.recordFeedback();
            item.complete(record.id(), record.caloriesBurned(), clock.instant());
            items.flush();
        }
        return response(memberId, request.date()).withRecordFeedback(feedback);
    }

    private WorkoutPlanCollectionResponse response(Long memberId, LocalDate date) {
        return new WorkoutPlanCollectionResponse(date, plans.findByMemberIdAndDateOrderByIdAsc(memberId, date)
                .stream().map(plan -> {
                    var saved = items.findByPlanIdOrderBySlotAsc(plan.getId());
                    var rows = saved.stream().map(item -> new WorkoutPlanCollectionResponse.Item(item.getId(),
                            item.getExerciseMasterId(), item.getName(), item.getDurationMinutes(), item.getReason(),
                            item.isCompleted(), item.getExerciseRecordId(), item.getCaloriesBurned(), item.getCompletedAt())).toList();
                    int completed = (int) saved.stream().filter(WorkoutPlanItem::isCompleted).count();
                    int totalMinutes = saved.stream().mapToInt(WorkoutPlanItem::getDurationMinutes).sum();
                    return new WorkoutPlanCollectionResponse.Plan(plan.getId(), plan.getDate(), plan.getSourceMessageId(),
                            plan.getTitle(), rows, completed, saved.size(), totalMinutes);
                }).toList());
    }

    private void requireToday(LocalDate date) {
        if (date == null || !date.equals(LocalDate.ofInstant(clock.instant(), SEOUL)))
            throw api(HttpStatus.CONFLICT, "날짜가 변경되었습니다. 오늘의 운동 계획을 다시 확인해 주세요.");
    }

    private static ApiException api(HttpStatus status, String message) { return new ApiException(status, message); }
}
