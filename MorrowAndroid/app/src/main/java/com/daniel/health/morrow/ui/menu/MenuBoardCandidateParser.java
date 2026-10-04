package com.daniel.health.morrow.ui.menu;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Bounded OCR suggestions only: no line is asserted to be an actual restaurant menu. */
public final class MenuBoardCandidateParser {
    public static final int MAX_RAW_CHARS = 16_384;
    public static final int MAX_CANDIDATES = 20;
    public static final int MAX_CANDIDATE_CHARS = 80;
    private static final Pattern CONTACT = Pattern.compile(
            "(?i)(?:https?://|www\\.|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|\\b[\\w-]+\\.(?:com|net|org|kr|co\\.kr)\\b|(?<!\\d)(?:0|\\+82[- ]?)\\d{1,2}[- )]?\\d{3,4}[- ]?\\d{4}(?!\\d)|\\d{3,4}[- ]\\d{4}|전화|연락처|예약문의)");
    private static final Pattern UNIT_PRICE = Pattern.compile(
            "(?i)\\s*(?:\\d+(?:\\.\\d+)?\\s*(?:kg|g|그램|ml|l|리터)\\s*(?:당|/)?|(?:1\\s*)?(?:인분|인|개|잔|병)\\s*(?:당|/)|per\\s+(?:100\\s*g|kg|person|glass))\\s*[:：]?\\s*(?:[₩$€]\\s*)?\\d[\\d,.]*\\s*(?:원|won|₩|/.*)?\\s*$");
    private static final Pattern PRICE = Pattern.compile(
            "(?i)\\s*[.·…:_\\-]*\\s*(?:(?:[₩$€]\\s*)\\d[\\d,.]*|\\d[\\d,.]*\\s*(?:원|won|₩)|\\d{1,3}(?:,\\d{3})+|\\d{3,}|\\d{1,3}\\.\\d{1,2})\\s*(?:\\(?(?:VAT|부가세)\\s*(?:포함|별도)?\\)?)?\\s*$");
    private static final Pattern PRICE_PER_UNIT = Pattern.compile(
            "(?i)\\s*(?:[₩$€]\\s*)?\\d[\\d,.]*\\s*(?:원|won|₩)?\\s*(?:/|per)\\s*\\d*\\s*(?:kg|g|그램|ml|l|인분|인|개|잔|병|person)\\s*$");
    private static final Pattern PRICE_ONLY = Pattern.compile("[\\d\\s.,₩$€+~\\-/:()]+(?:원|won)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADING = Pattern.compile("(?i)(?:메뉴(?:판)?|menu|price|가격(?:표)?|원산지|영업시간|주문|order|식사류|음료|drinks?|식사|추천메뉴|주류)");

    private MenuBoardCandidateParser() { }

    public static List<String> parse(String rawText) {
        if (rawText == null || rawText.isEmpty()) return Collections.emptyList();
        String bounded = rawText.substring(0, Math.min(rawText.length(), MAX_RAW_CHARS));
        // String.isBlank() is unavailable on our minimum Android API without core desugaring.
        if (bounded.trim().isEmpty()) return Collections.emptyList();
        Map<String, String> unique = new LinkedHashMap<>();
        String[] lines = bounded.split("\\R", 257);
        for (int i = 0; i < Math.min(lines.length, 256); i++) {
            // Do not turn a paragraph or unexpectedly huge OCR line into an invented menu.
            if (lines[i].length() > 512) continue;
            String line = Normalizer.normalize(lines[i], Normalizer.Form.NFKC)
                    .replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
            if (line.isEmpty() || CONTACT.matcher(line).find()) continue;
            line = line.replaceFirst("^\\s*(?:[•·*●▪-]\\s*|\\d{1,2}[.)]\\s*)", "");
            line = UNIT_PRICE.matcher(line).replaceFirst("");
            line = PRICE_PER_UNIT.matcher(line).replaceFirst("");
            line = PRICE.matcher(line).replaceFirst("");
            line = line.replaceAll("^[\\s.·…:_-]+|[\\s.·…:_-]+$", "").trim();
            if (line.isEmpty() || PRICE_ONLY.matcher(line).matches() || HEADING.matcher(line).matches()
                    || !line.matches(".*[\\p{L}].*")) continue;
            int count = line.codePointCount(0, line.length());
            if (count > MAX_CANDIDATE_CHARS) line = line.substring(0, line.offsetByCodePoints(0, MAX_CANDIDATE_CHARS));
            String key = line.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
            unique.putIfAbsent(key, line);
            if (unique.size() == MAX_CANDIDATES) break;
        }
        return Collections.unmodifiableList(new ArrayList<>(unique.values()));
    }
}
