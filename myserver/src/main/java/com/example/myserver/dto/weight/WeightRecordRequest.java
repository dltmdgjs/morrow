package com.example.myserver.dto.weight;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
public record WeightRecordRequest(@NotNull LocalDate date,@NotNull @DecimalMin(value="0.0",inclusive=false) BigDecimal weight) {}
