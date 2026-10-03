package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.record.CalendarSummaryResponse;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import java.time.LocalDate;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CalendarSummaryService {
    private final MemberService members;
    private final WeightRecordRepository weights;
    private final FoodRecordRepository foods;
    private final ExerciseRecordRepository exercises;

    public CalendarSummaryService(
            MemberService members,
            WeightRecordRepository weights,
            FoodRecordRepository foods,
            ExerciseRecordRepository exercises) {
        this.members = members;
        this.weights = weights;
        this.foods = foods;
        this.exercises = exercises;
    }

    @Transactional(readOnly = true)
    public CalendarSummaryResponse get(Long memberId, LocalDate startDate, LocalDate endDate) {
        WeightRecordService.checkRange(startDate, endDate);
        members.require(memberId);

        Set<LocalDate> weightDates = weights
                .findByMemberIdAndDateBetweenOrderByDateAsc(memberId, startDate, endDate)
                .stream()
                .map(WeightRecord::getDate)
                .collect(Collectors.toSet());
        Set<LocalDate> foodDates = foods
                .findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, startDate, endDate)
                .stream()
                .map(FoodRecord::getDate)
                .collect(Collectors.toSet());
        Set<LocalDate> exerciseDates = exercises
                .findByMemberIdAndDateBetweenOrderByDateAscIdAsc(memberId, startDate, endDate)
                .stream()
                .map(ExerciseRecord::getDate)
                .collect(Collectors.toSet());

        Set<LocalDate> recordedDates = new TreeSet<>(weightDates);
        recordedDates.addAll(foodDates);
        recordedDates.addAll(exerciseDates);

        return new CalendarSummaryResponse(recordedDates.stream()
                .map(date -> new CalendarSummaryResponse.Day(
                        date,
                        weightDates.contains(date),
                        foodDates.contains(date),
                        exerciseDates.contains(date)))
                .toList());
    }
}
