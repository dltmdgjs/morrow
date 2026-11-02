package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.service.RecordAnalysisService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** One server-selected, member-bound read before generation. Never writes records or embeds them. */
@Service
public class RecordCoachingContextService {
    static final int MAX_JSON_CHARACTERS = 40_000;
    private final RecordAnalysisService analyses;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final RecordCoachingPeriodResolver periods;

    public RecordCoachingContextService(RecordAnalysisService analyses, Clock clock, ObjectMapper mapper) {
        this.analyses = analyses; this.clock = clock;
        this.mapper = mapper.copy().registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.periods = new RecordCoachingPeriodResolver(clock);
    }

    public record Snapshot(LocalDate startDate, LocalDate endDate, String json, RecordAnalysisToolResult records) {
        /** Avoid accidentally dumping health facts if a request wrapper is logged. */
        @Override public String toString() { return "RecordCoachingSnapshot[bounded server records]"; }
    }

    public Snapshot load(Long memberId, String resolvedQuestion) {
        if (memberId == null || memberId <= 0) throw new IllegalArgumentException("회원 식별자가 올바르지 않습니다.");
        var period = periods.resolve(resolvedQuestion);
        var records = analyses.get(memberId, period.startDate(), period.endDate());
        long days = ChronoUnit.DAYS.between(period.startDate(), period.endDate()) + 1;
        if (records == null || !period.startDate().equals(records.startDate()) || !period.endDate().equals(records.endDate())
                || records.totalDays() != days || records.days().size() > days || records.totals() == null)
            throw new IllegalStateException("서버 기록의 기간을 확인하지 못했습니다.");
        var context = records.context();
        if (context != null && (context.foodObservations().size() > 40 || context.exerciseObservations().size() > 20
                || context.weight() != null && context.weight().observations().size() > 31))
            throw new IllegalStateException("서버 기록의 범위를 확인하지 못했습니다.");
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("source", "SERVER_CONFIRMED_APP_RECORDS");
        envelope.put("currentDate", LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul")));
        envelope.put("timezone", "Asia/Seoul");
        envelope.put("selectedPeriod", Map.of("startDate", period.startDate(), "endDate", period.endDate(), "inclusiveDays", days));
        envelope.put("semantics", List.of(
                "These are this member's saved app records, not a complete observation of actual life.",
                "Missing records and null nutrients are unknown, not zero intake or inactivity.",
                "Totals cover the selected period; observation names are bounded examples and their truncation flags remain authoritative.",
                "Previous-period dates are explicit and must not be relabelled as a calendar week or month.",
                "Saved goals are user settings, not medical prescriptions; weight changes do not establish a cause."));
        envelope.put("records", records);
        final String json;
        try { json = mapper.writeValueAsString(envelope); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException("서버 기록을 준비하지 못했습니다."); }
        if (json.length() > MAX_JSON_CHARACTERS) throw new IllegalStateException("서버 기록이 허용 범위를 초과했습니다.");
        return new Snapshot(period.startDate(), period.endDate(), json, records);
    }
}
