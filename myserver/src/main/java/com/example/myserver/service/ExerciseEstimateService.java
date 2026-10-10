package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.exercise.ExerciseBodyWeightSource;
import com.example.myserver.dto.exercise.ExerciseEstimateResponse;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.exception.ExerciseWeightRequiredException;
import com.example.myserver.repository.WeightRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExerciseEstimateService {
    private final MemberService members;
    private final ExerciseMasterService masters;
    private final WeightRecordRepository weights;
    private final ExerciseCalorieCalculationService calories;
    private final Clock clock;

    public ExerciseEstimateService(
            MemberService members,
            ExerciseMasterService masters,
            WeightRecordRepository weights,
            ExerciseCalorieCalculationService calories,
            Clock clock) {
        this.members = members;
        this.masters = masters;
        this.weights = weights;
        this.calories = calories;
        this.clock = clock;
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
        WeightRecord weightRecord = weights
                .findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(memberId, request.date())
                // Backdated exercise may predate setup. Only then use the earliest later
                // measurement, bounded by today so a scheduled future value is not used.
                .or(() -> weights.findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                        memberId, request.date(), LocalDate.now(clock)))
                .orElseThrow(ExerciseWeightRequiredException::new);
        BigDecimal bodyWeight = weightRecord.getWeight();
        ExerciseBodyWeightSource weightSource = weightRecord.getDate().equals(request.date())
                ? ExerciseBodyWeightSource.SAME_DAY
                : weightRecord.getDate().isBefore(request.date())
                        ? ExerciseBodyWeightSource.PREVIOUS_RECORD
                        : ExerciseBodyWeightSource.NEXT_RECORD;
        int estimatedCalories = calories.calculate(master.getMet(), bodyWeight, request.durationMinutes());
        return new ResolvedExerciseEstimate(
                member, master, request.durationMinutes(), bodyWeight, estimatedCalories,
                weightRecord.getDate(), weightSource);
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
                estimate.estimatedCalories(),
                estimate.bodyWeightRecordedDate(),
                estimate.bodyWeightSource());
    }

    public record ResolvedExerciseEstimate(
            Member member,
            ExerciseMaster master,
            Integer durationMinutes,
            BigDecimal bodyWeightUsed,
            Integer estimatedCalories,
            LocalDate bodyWeightRecordedDate,
            ExerciseBodyWeightSource bodyWeightSource) {}
}
