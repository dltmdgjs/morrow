package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.exception.FoodVisionGenerationException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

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

    private void assertInvalid(FoodVisionAnalysis analysis) {
        assertThatThrownBy(() -> validator.validate(analysis))
                .isInstanceOf(FoodVisionGenerationException.class);
    }
}
