package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.Normalizer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class FoodVisionCatalogMatchPolicyTest {
    @ParameterizedTest
    @ValueSource(strings = {"계란", "달걀", " 계 란 ", "계란\u00a0", "달\u2003걀"})
    void genericEggOffersOnlyExplicitWholeEggPreparationsAndRequiresConfirmation(String detectedName) {
        var match = FoodVisionCatalogMatchPolicy.resolve(detectedName);

        assertThat(match.preparationRequired()).isTrue();
        assertThat(match.eligibleSearchNames()).contains("날계란", "날달걀", "달걀_삶은것",
                "삶은계란", "삶은달걀", "달걀후라이", "달걀부침(달걀후라이)");
        assertThat(match.eligibleSearchNames()).doesNotContain("계란", "달걀", "계란덮밥", "달걀덮밥",
                "달걀말이", "달걀찜", "샌드위치_햄_달걀", "달걀_삶은것_노른자", "달걀_삶은것_흰자",
                "달걀부침(달걀후라이)_햄", "달걀샐러드");
    }

    @ParameterizedTest
    @ValueSource(strings = {"삶은 계란", "삶은 달걀", "달걀_삶은것", "계란_삶은것"})
    void boiledEggAliasesNeverIncludeFriedRawOrSeparatedParts(String detectedName) {
        var match = FoodVisionCatalogMatchPolicy.resolve(detectedName);

        assertThat(match.preparationRequired()).isFalse();
        assertThat(match.eligibleSearchNames()).contains("삶은계란", "삶은달걀", "달걀_삶은것");
        assertThat(match.eligibleSearchNames()).doesNotContain("날계란", "달걀후라이", "계란프라이",
                "달걀_삶은것_노른자", "달걀_삶은것_흰자", "계란덮밥", "달걀말이");
    }

    @ParameterizedTest
    @ValueSource(strings = {"계란 프라이", "달걀 프라이", "계란 후라이", "달걀후라이",
            "달걀부침(달걀후라이)"})
    void friedEggAliasesAreExplicitWholeNamesOnly(String detectedName) {
        var match = FoodVisionCatalogMatchPolicy.resolve(detectedName);

        assertThat(match.preparationRequired()).isFalse();
        assertThat(match.eligibleSearchNames()).contains("계란프라이", "달걀프라이", "계란후라이",
                "달걀후라이", "달걀부침(달걀후라이)");
        assertThat(match.eligibleSearchNames()).doesNotContain("달걀_삶은것", "날계란", "달걀말이",
                "달걀부침(달걀후라이)_햄", "달걀_삶은것_노른자");
    }

    @ParameterizedTest
    @ValueSource(strings = {"날계란", "날달걀", "계란_날것", "달걀_날것"})
    void rawEggAliasesDoNotInferCooking(String detectedName) {
        var match = FoodVisionCatalogMatchPolicy.resolve(detectedName);

        assertThat(match.preparationRequired()).isFalse();
        assertThat(match.eligibleSearchNames()).contains("날계란", "날달걀", "계란_날것", "달걀_날것");
        assertThat(match.eligibleSearchNames()).doesNotContain("계란", "달걀", "삶은계란", "달걀후라이");
    }

    @ParameterizedTest
    @ValueSource(strings = {"햄버거", "밥", "치킨", "계란 덮밥", "달걀말이", "달걀찜",
            "달걀_삶은것_노른자", "달걀_삶은것_흰자", "달걀부침(달걀후라이)_햄", "계란 샌드위치",
            "BLT 샌드위치", "100% _! 주스"})
    void otherFoodsNeverUseSubstringQualifierStrippingOrCompoundAliases(String detectedName) {
        var match = FoodVisionCatalogMatchPolicy.resolve(detectedName);

        assertThat(match.preparationRequired()).isFalse();
        assertThat(match.eligibleSearchNames()).containsExactly(FoodMasterService.normalizeKeyword(detectedName));
    }

    @Test
    void normalizesNfcWhitespaceAndCaseWithoutDiscardingQualifiers() {
        String nfdEgg = Normalizer.normalize(" 달 걀 ", Normalizer.Form.NFD);

        assertThat(FoodVisionCatalogMatchPolicy.resolve(nfdEgg).preparationRequired()).isTrue();
        assertThat(FoodVisionCatalogMatchPolicy.resolve("  BlT  샌드위치  ").normalizedName())
                .isEqualTo("blt샌드위치");
        assertThat(FoodVisionCatalogMatchPolicy.resolve("계란_삶은것_흰자").eligibleSearchNames())
                .containsExactly("계란_삶은것_흰자");
    }

    @Test
    void unicodeSeparatorsNormalizeOnlyPhotoPolicyAndKeepSpecificPreparationGroups() {
        var separated = FoodVisionCatalogMatchPolicy.resolve("삶은\u00a0달\u2003걀");
        var ordinary = FoodVisionCatalogMatchPolicy.resolve("삶은 달걀");

        assertThat(separated.normalizedName()).isEqualTo("삶은달걀");
        assertThat(separated.eligibleSearchNames()).isEqualTo(ordinary.eligibleSearchNames());
        assertThat(separated.preparationRequired()).isFalse();
        assertThat(FoodMasterService.normalizeKeyword("달\u2003걀")).isEqualTo("달\u2003걀");
    }

    @Test
    void callersCannotMutateReviewedAliasKeys() {
        var match = FoodVisionCatalogMatchPolicy.resolve("달걀");

        assertThatThrownBy(() -> match.eligibleSearchNames().add("계란덮밥"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\u00a0\u2003"})
    void invalidNamesAreRejectedBeforeSearch(String detectedName) {
        assertThatThrownBy(() -> FoodVisionCatalogMatchPolicy.resolve(detectedName))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
