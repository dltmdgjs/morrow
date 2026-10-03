package com.example.myserver.dto.chat.tool;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record WeightHistoryToolResult(
        LocalDate startDate,
        LocalDate endDate,
        int recordCount,
        int returnedCount,
        boolean truncated,
        BigDecimal firstWeight,
        BigDecimal latestWeight,
        BigDecimal change,
        List<WeightFact> records) {

    public WeightHistoryToolResult {
        records = List.copyOf(records);
    }

    public record WeightFact(LocalDate date, BigDecimal weight) {}
}
