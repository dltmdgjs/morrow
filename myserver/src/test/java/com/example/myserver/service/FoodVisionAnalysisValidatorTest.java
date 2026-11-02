package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.exception.FoodVisionGenerationException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FoodVisionAnalysisValidatorTest {
    private final FoodVisionAnalysisValidator validator = new FoodVisionAnalysisValidator();

    @Test
    void acceptsZeroOrMultipleFoodsAndNormalizesAndDeduplicatesNames() {
        assertThat(validator.validate(new FoodVisionAnalysis(List.of())).foods()).isEmpty();

        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("  김  밥  ", FoodVisionConfidence.LOW),
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("배추\n김치", FoodVisionConfidence.MEDIUM))));

        assertThat(validated.foods()).containsExactly(
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("배추 김치", FoodVisionConfidence.MEDIUM));
    }

    @Test
    void rejectsNullBlankOverlongAndMissingConfidence() {
        assertInvalid(null);
        assertInvalid(new FoodVisionAnalysis(null));
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("   ", FoodVisionConfidence.HIGH))));
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("가".repeat(61), FoodVisionConfidence.HIGH))));
        assertInvalid(new FoodVisionAnalysis(java.util.Collections.singletonList(
                new FoodVisionDetection("김밥", null))));
    }

    @Test
    void rejectsMoreThanTenProviderDetectionsBeforeDeduplication() {
        List<FoodVisionDetection> foods = new ArrayList<>();
        for (int index = 0; index < 11; index++) {
            foods.add(new FoodVisionDetection("음식" + index, FoodVisionConfidence.LOW));
        }
        assertInvalid(new FoodVisionAnalysis(foods));
    }

    @ParameterizedTest
    @MethodSource("exactEnglishFoodNames")
    void localizesOnlyExactKnownEnglishFoodNames(String english, String korean) {
        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(english, FoodVisionConfidence.MEDIUM))));

        assertThat(validated.foods()).containsExactly(
                new FoodVisionDetection(korean, FoodVisionConfidence.MEDIUM));
    }

    private static Stream<Arguments> exactEnglishFoodNames() {
        return Stream.of(
                Arguments.of("  HAMBURGER  ", "햄버거"),
                Arguments.of("burger", "햄버거"),
                Arguments.of("CheeseBurger", "치즈버거"),
                Arguments.of("FrenchFries", "감자튀김"),
                Arguments.of("  FRENCH\t  FRIES ", "감자튀김"),
                Arguments.of("Fried\nRice", "볶음밥"),
                Arguments.of("pizza", "피자"),
                Arguments.of("sandwich", "샌드위치"),
                Arguments.of("salad", "샐러드"),
                Arguments.of("milk", "우유"),
                Arguments.of("bread", "빵"),
                Arguments.of("coffee", "커피"),
                Arguments.of("banana", "바나나"),
                Arguments.of("apple", "사과"),
                Arguments.of("kimchi", "김치"),
                Arguments.of("kimbap", "김밥"),
                Arguments.of("gimbap", "김밥"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "chicken", "meat", "grilled", "chicken salad", "grilled hamburger",
            "hamburger steak", "salad sandwich", "hamburgers", "burger deluxe",
            "rice", "milk 100 ml", "salad 150 kcal", "pizza🍕", "寿司", "料理"
    })
    void rejectsUnknownOrQualifiedNonKoreanNamesWithoutPartialMatching(String name) {
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(name, FoodVisionConfidence.HIGH))));
    }

    @Test
    void doesNotSilentlyDropUnknownEnglishDetectionFromValidAnalysis() {
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("unrecognized dish", FoodVisionConfidence.LOW))));
    }

    @Test
    void preservesKoreanMixedNamesAndNormalizesDecomposedHangul() {
        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("  BLT샌드위치\t  세트 ", FoodVisionConfidence.LOW),
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("김밥", FoodVisionConfidence.MEDIUM))));

        assertThat(validated.foods()).containsExactly(
                new FoodVisionDetection("BLT샌드위치 세트", FoodVisionConfidence.LOW),
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "햄버거 (hamburger)", "샐러드(chicken salad)", "햄버거（Hamburger）",
            "햄버거 (기본(hamburger))", "Hamburger 햄버거", "햄버거 HAMBURGER",
            "French\t Fries 감자튀김", "감자튀김 french fries", "gimbap 김밥", "김밥 KIMBAP"
    })
    void rejectsEnglishTranslationsAttachedToKoreanFoodNames(String name) {
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(name, FoodVisionConfidence.HIGH))));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "BLT샌드위치 세트", "BLT 샌드위치", "치킨 BLT샌드위치", "햄버거(기본)",
            "햄버거 （기본）", "햄버거 (치즈 추가)", "피자(불고기)", "버거킹",
            "Burger킹", "햄버거 Hamburger맛"
    })
    void doesNotExpandBilingualGuardToAcronymsKoreanDescriptionsOrPartialWords(String name) {
        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(name, FoodVisionConfidence.MEDIUM))));

        assertThat(validated.foods()).containsExactly(
                new FoodVisionDetection(name, FoodVisionConfidence.MEDIUM));
    }

    @Test
    void deduplicatesLocalizedAliasesWithStrongestConfidenceAndOriginalOrder() {
        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("burger", FoodVisionConfidence.LOW),
                new FoodVisionDetection("김밥", FoodVisionConfidence.MEDIUM),
                new FoodVisionDetection("햄버거", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("HAMBURGER", FoodVisionConfidence.MEDIUM),
                new FoodVisionDetection("gimbap", FoodVisionConfidence.HIGH))));

        assertThat(validated.foods()).containsExactly(
                new FoodVisionDetection("햄버거", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("김밥", FoodVisionConfidence.HIGH));
    }

    @Test
    void validatesOriginalProviderNameLengthBeforeLocalizationOrWhitespaceRemoval() {
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(" ".repeat(56) + "burger", FoodVisionConfidence.HIGH))));
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("김" + " ".repeat(60), FoodVisionConfidence.HIGH))));

        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("가".repeat(60), FoodVisionConfidence.HIGH))));
        assertThat(validated.foods().get(0).detectedName()).hasSize(60);
    }

    @Test
    void limitsNamesByUnicodeCodePointsRatherThanUtf16Length() {
        String mixedName = "가" + "😀".repeat(59);
        var validated = validator.validate(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(mixedName, FoodVisionConfidence.LOW))));

        assertThat(validated.foods().get(0).detectedName()).isEqualTo(mixedName);
        assertInvalid(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(mixedName + "😀", FoodVisionConfidence.LOW))));
    }

    private void assertInvalid(FoodVisionAnalysis analysis) {
        assertThatThrownBy(() -> validator.validate(analysis))
                .isInstanceOf(FoodVisionGenerationException.class);
    }
}
