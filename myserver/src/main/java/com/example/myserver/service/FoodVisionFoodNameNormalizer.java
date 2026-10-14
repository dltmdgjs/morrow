package com.example.myserver.service;

import com.example.myserver.exception.FoodVisionGenerationException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A deliberately small compatibility fallback for unambiguous English food labels.
 * These aliases localize names only; they do not identify database rows, infer
 * ingredients, or provide nutrition. Qualified or unknown labels must be retried
 * or selected manually instead of being shortened into a different food.
 */
public final class FoodVisionFoodNameNormalizer {
    private static final Pattern ENGLISH_PARENTHETICAL = Pattern.compile(
            "\\([^()]*[A-Za-z][^()]*\\)|（[^（）]*[A-Za-z][^（）]*）");
    private static final Map<String, String> EXACT_ENGLISH_ALIASES = Map.ofEntries(
            Map.entry("hamburger", "햄버거"),
            Map.entry("burger", "햄버거"),
            Map.entry("cheeseburger", "치즈버거"),
            Map.entry("frenchfries", "감자튀김"),
            Map.entry("french fries", "감자튀김"),
            Map.entry("fried rice", "볶음밥"),
            Map.entry("pizza", "피자"),
            Map.entry("sandwich", "샌드위치"),
            Map.entry("salad", "샐러드"),
            Map.entry("milk", "우유"),
            Map.entry("bread", "빵"),
            Map.entry("coffee", "커피"),
            Map.entry("banana", "바나나"),
            Map.entry("apple", "사과"),
            Map.entry("kimchi", "김치"),
            Map.entry("kimbap", "김밥"),
            Map.entry("gimbap", "김밥"));

    private FoodVisionFoodNameNormalizer() {}

    public static String normalize(String source) {
        if (source == null
                || source.codePointCount(0, source.length())
                        > FoodVisionAnalysisValidator.MAX_NAME_CODE_POINTS) {
            throw new FoodVisionGenerationException();
        }
        String name = Normalizer.normalize(source.strip(), Normalizer.Form.NFC)
                .replaceAll("\\s+", " ");
        if (name.isBlank()) {
            throw new FoodVisionGenerationException();
        }

        boolean containsHangul = name.codePoints().anyMatch(
                codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HANGUL);
        if (containsHangul) {
            // Bilingual translations are not Korean catalog search terms. Never
            // remove a qualifier or a substring to force a database match.
            if (ENGLISH_PARENTHETICAL.matcher(name).find() || hasExactAliasAtEdge(name)) {
                throw new FoodVisionGenerationException();
            }
        } else {
            name = EXACT_ENGLISH_ALIASES.get(name.toLowerCase(Locale.ROOT));
            if (name == null) {
                throw new FoodVisionGenerationException();
            }
        }

        if (name.codePointCount(0, name.length())
                > FoodVisionAnalysisValidator.MAX_NAME_CODE_POINTS) {
            throw new FoodVisionGenerationException();
        }
        return name;
    }

    private static boolean hasExactAliasAtEdge(String name) {
        String lowerCase = name.toLowerCase(Locale.ROOT);
        return EXACT_ENGLISH_ALIASES.keySet().stream().anyMatch(alias ->
                lowerCase.startsWith(alias + " ") || lowerCase.endsWith(" " + alias));
    }
}
