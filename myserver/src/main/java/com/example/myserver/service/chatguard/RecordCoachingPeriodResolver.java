package com.example.myserver.service.chatguard;

import java.text.Normalizer;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Bounded calendar selection, not a model-selected query or a general natural-language parser. */
public final class RecordCoachingPeriodResolver {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String ISO = "(\\d{4}-\\d{1,2}-\\d{1,2})";
    private static final Pattern RANGE = pattern(ISO + "\\s*(?:~|～|–|—|부터|에서|to|through)\\s*" + ISO);
    private static final Pattern DATE = pattern(ISO);
    private static final Pattern RECENT = pattern("(?:최근|지난|last|past)\\s*(\\d+)\\s*(일|주|days?|weeks?)");
    private static final Pattern UNSUPPORTED_LENGTH = pattern("(?:최근|지난|last|past)\\s*\\d+\\s*(?:개월|달|월|년|months?|years?)");
    private static final Pattern FUTURE_RECORD = pattern("(?:내일|모레|다음\\s*(?:주|달|월)|tomorrow|next\\s+(?:week|month))[^\\n.!?]{0,18}(?:기록|이력|집계|records?|history)");
    private final Clock clock;

    public RecordCoachingPeriodResolver(Clock clock) { this.clock = java.util.Objects.requireNonNull(clock); }
    public record Period(LocalDate startDate, LocalDate endDate) {}

    public Period resolve(String resolvedQuestion) {
        if (resolvedQuestion != null && resolvedQuestion.length() > 16_000)
            throw invalid();
        String query = Normalizer.normalize(resolvedQuestion == null ? "" : resolvedQuestion, Normalizer.Form.NFKC)
                .replaceAll("[\\p{Cf}\\r]", "").toLowerCase(Locale.ROOT);
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        // A recognized latest follow-up replaces an older period; an unqualified continuation retains it.
        String[] turns = query.split("\\n");
        for (int i = turns.length - 1; i >= 0; i--) {
            Period selected = select(turns[i], today);
            if (selected != null) return validate(selected, today);
        }
        return new Period(today.minusDays(6), today);
    }

    private static Period select(String query, LocalDate today) {
        var ranges = RANGE.matcher(query); List<Period> explicit = new ArrayList<>();
        while (ranges.find()) explicit.add(new Period(parse(ranges.group(1)), parse(ranges.group(2))));
        if (explicit.size() > 1) throw invalid();
        if (!explicit.isEmpty()) return explicit.get(0);
        var dates = DATE.matcher(query); List<LocalDate> single = new ArrayList<>();
        while (dates.find()) single.add(parse(dates.group(1)));
        if (single.size() > 1) throw invalid();
        if (!single.isEmpty()) return new Period(single.get(0), single.get(0));

        var recent = RECENT.matcher(query);
        if (recent.find()) {
            final int count;
            try { count = Integer.parseInt(recent.group(1)); }
            catch (NumberFormatException tooLarge) { throw invalid(); }
            boolean weeks = recent.group(2).startsWith("주") || recent.group(2).startsWith("week");
            long days = weeks ? (long) count * 7 : count;
            if (days < 1 || days > 31 || recent.find()) throw invalid();
            return new Period(today.minusDays(days - 1), today);
        }
        if (UNSUPPORTED_LENGTH.matcher(query).find()) throw invalid();

        // Historical observations in a request for TODAY's workout stay historical.
        // A future workout target is not a request to read future records.
        if (contains(query, "지난\\s*주|last\\s+week")) {
            LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            return new Period(monday.minusWeeks(1), monday.minusDays(1));
        }
        if (contains(query, "지난\\s*(?:달|월)|last\\s+month")) {
            LocalDate previous = today.withDayOfMonth(1).minusMonths(1);
            return new Period(previous, previous.with(TemporalAdjusters.lastDayOfMonth()));
        }
        if (contains(query, "이번\\s*주|주간|this\\s+week"))
            return new Period(today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)), today);
        if (contains(query, "이번\\s*(?:달|월)|월간|this\\s+month")) return new Period(today.withDayOfMonth(1), today);
        if (contains(query, "어제\\s*(?:와|과|랑|,|·|/|그리고)?\\s*오늘|yesterday\\s*(?:and|,)\\s*today"))
            return new Period(today.minusDays(1), today);
        if (contains(query, "그제|그저께|day before yesterday")) return new Period(today.minusDays(2), today.minusDays(2));
        if (contains(query, "어제|yesterday")) return new Period(today.minusDays(1), today.minusDays(1));
        if (FUTURE_RECORD.matcher(query).find()) throw invalid();
        if (contains(query, "오늘|\\btoday\\b")) return new Period(today, today);
        return null;
    }

    private static Period validate(Period period, LocalDate today) {
        long days = ChronoUnit.DAYS.between(period.startDate(), period.endDate()) + 1;
        if (days < 1 || days > 31 || period.endDate().isAfter(today)) throw invalid();
        return period;
    }
    private static LocalDate parse(String value) {
        try { return LocalDate.parse(value, java.time.format.DateTimeFormatter.ofPattern("uuuu-M-d")
                .withResolverStyle(java.time.format.ResolverStyle.STRICT)); }
        catch (java.time.DateTimeException malformed) { throw invalid(); }
    }
    private static boolean contains(String input, String expression) { return pattern(expression).matcher(input).find(); }
    private static Pattern pattern(String expression) { return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("오늘까지의 날짜로 최대 31일 이내의 기록 기간을 선택해 주세요.");
    }
}
