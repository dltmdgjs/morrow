package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatPresentationResponse.AnalysisOption;
import org.springframework.stereotype.Component;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.DayOfWeek;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.regex.Pattern;

/** Narrow, deterministic calendar routing; no model, private read or history inheritance. */
@Component
public final class RecordAnalysisPlanner {
    private static final Pattern ENTRY = Pattern.compile("^(?:식사와 운동 기록을 분석해줘|기록 분석(?:해\\s*줘|해주세요)?)[.!? ]*$");
    private static final Pattern DATED = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})부터 (\\d{4}-\\d{2}-\\d{2})까지 식사와 운동 기록을 분석해줘[.!? ]*$");
    private static final Pattern DATED_SHAPE = Pattern.compile("^\\S{1,32}부터 \\S{1,32}까지 식사와 운동 기록을 분석해줘[.!? ]*$");
    private static final Pattern PERIOD = Pattern.compile("^(?:(?:내|나의) )?(오늘|이번\\s*주|주간|이번\\s*달|이번\\s*월|월간)\\s*(?:(?:식사|식단|운동|기록|영양소|영양|섭취|소모|와|및|을|를|과|의)|[ /·,]){1,80}\\s*분석\\s*(?:해\\s*줘|해\\s*주세요|해주세요|해줘요|해)?[.!? ]*$");
    private final Clock clock;

    public RecordAnalysisPlanner(Clock clock) { this.clock = clock; }

    public record Plan(boolean choices, boolean invalid, LocalDate startDate, LocalDate endDate, List<AnalysisOption> options) {}

    public Plan plan(String message) {
        String query = normalize(message);
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        if (ENTRY.matcher(query).matches()) {
            LocalDate week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate month = today.withDayOfMonth(1);
            return new Plan(true, false, week.isBefore(month) ? week : month, today, List.of(
                    option("TODAY", "오늘의 식사/운동 분석", today, today), option("WEEK", "주간 식사/운동 분석", week, today),
                    option("MONTH", "월간 식사/운동 분석", month, today)));
        }
        var dated = DATED.matcher(query);
        if (dated.matches()) {
            try {
                LocalDate start = LocalDate.parse(dated.group(1)), end = LocalDate.parse(dated.group(2));
                if (end.isBefore(start) || end.isAfter(today) || ChronoUnit.DAYS.between(start, end) >= 31) return invalid();
                return new Plan(false, false, start, end, List.of());
            } catch (java.time.DateTimeException invalidDate) { return invalid(); }
        }
        if (DATED_SHAPE.matcher(query).matches()) return invalid();
        var period = PERIOD.matcher(query);
        if (!period.matches()) return null;
        String selected = period.group(1).replace(" ", "");
        LocalDate start = selected.equals("오늘") ? today
                : selected.equals("주간") || selected.equals("이번주") ? today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : today.withDayOfMonth(1);
        return new Plan(false, false, start, today, List.of());
    }

    /** Used only after the fast guard's medical/non-health/escape checks. */
    public static boolean recognizes(String message) {
        String query = normalize(message);
        return ENTRY.matcher(query).matches() || DATED_SHAPE.matcher(query).matches() || PERIOD.matcher(query).matches();
    }

    public static String prompt(LocalDate start, LocalDate end) {
        return start + "부터 " + end + "까지 식사와 운동 기록을 분석해줘.";
    }
    private static AnalysisOption option(String period, String label, LocalDate start, LocalDate end) {
        return new AnalysisOption(period, label, start.toString(), end.toString(), prompt(start, end));
    }
    private static Plan invalid() { return new Plan(false, true, null, null, List.of()); }
    private static String normalize(String value) { return value == null ? "" : value.strip().replaceAll("\\s+", " "); }
}
