package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.exercise.ExerciseEstimateResponse;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.WeightRecordRepository;
import java.math.BigDecimal;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExerciseEstimateService {
    private final MemberService members;
    private final ExerciseMasterService masters;
    private final WeightRecordRepository weights;
    private final ExerciseCalorieCalculationService calories;

    public ExerciseEstimateService(
            MemberService members,
            ExerciseMasterService masters,
            WeightRecordRepository weights,
            ExerciseCalorieCalculationService calories) {
        this.members = members;
        this.masters = masters;
        this.weights = weights;
        this.calories = calories;
    }

    @Transactional(readOnly = true)
    public ExerciseEstimateResponse estimate(Long memberId, ExerciseMasterRecordRequest request) {
        return response(resolve(memberId, request));
    }

    @Transactional(readOnly = true)
    public ResolvedExerciseEstimate resolve(Long memberId, ExerciseMasterRecordRequest request) {
        Member member = members.require(memberId);
        ExerciseMaster master = masters.requireActive(request.exerciseMasterId());
        if (master.getInputType() != ExerciseInputType.DURATION) {
            throw new IllegalArgumentException("현재는 운동시간 기반 운동만 기록할 수 있습니다.");
        }
        BigDecimal bodyWeight = weights
                .findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(memberId, request.date())
                .map(record -> record.getWeight())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "운동일 이전의 체중 기록이 없어 예상 소모 칼로리를 계산할 수 없습니다. 먼저 체중을 기록해 주세요."));
        int estimatedCalories = calories.calculate(master.getMet(), bodyWeight, request.durationMinutes());
        return new ResolvedExerciseEstimate(
                member, master, request.durationMinutes(), bodyWeight, estimatedCalories);
    }

    private static ExerciseEstimateResponse response(ResolvedExerciseEstimate estimate) {
        ExerciseMaster master = estimate.master();
        return new ExerciseEstimateResponse(
                master.getId(),
                master.getName(),
                master.getCategory(),
                master.getInputType(),
                master.getMet(),
                estimate.durationMinutes(),
                estimate.bodyWeightUsed(),
                estimate.estimatedCalories());
    }

    public record ResolvedExerciseEstimate(
            Member member,
            ExerciseMaster master,
            Integer durationMinutes,
            BigDecimal bodyWeightUsed,
            Integer estimatedCalories) {}
}
