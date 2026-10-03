package com.example.myserver.dto.exercise;
import java.math.BigDecimal;
import java.time.LocalDate;
public record ExerciseRecordResponse(Long id,LocalDate date,String exerciseName,Integer duration,Integer caloriesBurned,
                                     Long exerciseMasterId,BigDecimal metSnapshot,BigDecimal bodyWeightUsed) {}
