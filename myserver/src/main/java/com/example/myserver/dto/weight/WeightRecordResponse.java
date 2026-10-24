package com.example.myserver.dto.weight;
import java.math.BigDecimal;
import java.time.LocalDate;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
public record WeightRecordResponse(Long id,LocalDate date,BigDecimal weight,BigDecimal differenceFromPrevious,
        @JsonInclude(JsonInclude.Include.NON_NULL) RecordFeedbackResponse recordFeedback) {
 public WeightRecordResponse(Long id,LocalDate date,BigDecimal weight,BigDecimal differenceFromPrevious){this(id,date,weight,differenceFromPrevious,null);}
 public WeightRecordResponse withRecordFeedback(RecordFeedbackResponse feedback){return new WeightRecordResponse(id,date,weight,differenceFromPrevious,feedback);}
}
