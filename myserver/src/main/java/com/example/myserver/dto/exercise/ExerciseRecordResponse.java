package com.example.myserver.dto.exercise;
import java.math.BigDecimal;
import java.time.LocalDate;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
public record ExerciseRecordResponse(Long id,LocalDate date,String exerciseName,Integer duration,Integer caloriesBurned,
                                     Long exerciseMasterId,BigDecimal metSnapshot,BigDecimal bodyWeightUsed,
                                     @JsonInclude(JsonInclude.Include.NON_NULL) RecordFeedbackResponse recordFeedback) {
 public ExerciseRecordResponse(Long id,LocalDate date,String exerciseName,Integer duration,Integer caloriesBurned,Long exerciseMasterId,BigDecimal metSnapshot,BigDecimal bodyWeightUsed){this(id,date,exerciseName,duration,caloriesBurned,exerciseMasterId,metSnapshot,bodyWeightUsed,null);}
 public ExerciseRecordResponse withRecordFeedback(RecordFeedbackResponse feedback){return new ExerciseRecordResponse(id,date,exerciseName,duration,caloriesBurned,exerciseMasterId,metSnapshot,bodyWeightUsed,feedback);}
}
