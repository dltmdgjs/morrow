package com.example.myserver.dto.weight;
import java.math.BigDecimal;
import java.time.LocalDate;
public record WeightRecordResponse(Long id,LocalDate date,BigDecimal weight,BigDecimal differenceFromPrevious) {}
