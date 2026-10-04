package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuBoardComparisonRequest;
import com.example.myserver.exception.ApiException;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class MenuBoardInputPolicyTest {
    @Test void preservesOrderAndNormalizesNamesWithoutConvertingThemIntoOfficialFacts() {
        assertThat(MenuBoardInputPolicy.names(request(List.of("  닭구이 정식  ", "Ｔｏｆｕ　Ｂｏｗｌ", "도시락12팩", "한우1++(200g)",
                "200g / 300g", "치킨 A+B 세트", "Chef's Salad · 소스 별도"))))
                .containsExactly("닭구이 정식", "Tofu Bowl", "도시락12팩", "한우1++(200g)", "200g / 300g", "치킨 A+B 세트", "Chef's Salad · 소스 별도");
    }

    @Test void acceptsLiteralPipeInActualMenuNamesWithoutLettingItHidePhoneOrWebContent() {
        assertThat(MenuBoardInputPolicy.names(request(List.of("육회 | 사시미")))).containsExactly("육회 | 사시미");
        for (String input : List.of("010|1234|5678", "육회 | secret@example.com", "육회 | www.example.com")) {
            assertThatThrownBy(() -> MenuBoardInputPolicy.names(request(List.of(input)))).isInstanceOf(ApiException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://example.com/menu", "WWW.example.com", "menu.example.com", "secret@example.com", "010-1234-5678",
            "+82 (10) 1234 5678", "12345678", "37.12345,127.12345", "봉우재로 137", "상봉동 105-91", "<script>salad</script>",
            "치킨\n볶음", "치킨\t구이", "치킨\u0000", "샐\u200b러드", "메뉴: 1", "123 Main Street https://x.com"})
    void rejectsNonMenuOrSensitiveInputWithoutEchoingIt(String name) {
        assertThatThrownBy(() -> MenuBoardInputPolicy.names(request(List.of(name))))
                .isInstanceOf(ApiException.class)
                .hasMessage("메뉴명만 1개에서 20개까지 입력하고 확인과 비교 동의를 완료해 주세요.")
                .hasMessageNotContaining(name);
    }

    @Test void rejectsDuplicatesAfterNfkcWhitespaceAndCaseNormalization() {
        for (List<String> names : List.of(List.of("Tofu Bowl", "ＴＯＦＵ　ＢＯＷＬ"), List.of("치킨  구이", "치킨 구이"),
                List.of("한우", "  한우  "))) {
            assertThatThrownBy(() -> MenuBoardInputPolicy.names(request(names))).isInstanceOf(ApiException.class);
        }
    }

    @Test void boundsRawAndNormalizedLengthsAndListSize() {
        assertThat(MenuBoardInputPolicy.names(request(List.of("가".repeat(80))))).containsExactly("가".repeat(80));
        assertThat(MenuBoardInputPolicy.names(request(IntStream.range(0, 20).mapToObj(i -> "정식" + i).toList()))).hasSize(20);
        for (List<String> names : List.of(List.of("가".repeat(81)), List.of("Ⅷ".repeat(21)), List.of(" ".repeat(81) + "밥"),
                IntStream.range(0, 21).mapToObj(i -> "정식" + i).toList(), List.<String>of(), Arrays.asList("정식", null), List.of(" "))) {
            assertThatThrownBy(() -> MenuBoardInputPolicy.names(request(names))).isInstanceOf(ApiException.class);
        }
    }

    @Test void requiresExplicitConfirmationAndExactConsentAndCannotValidateNullLists() {
        for (MenuBoardComparisonRequest request : List.of(new MenuBoardComparisonRequest(List.of("정식"), false, 1),
                new MenuBoardComparisonRequest(List.of("정식"), null, 1), new MenuBoardComparisonRequest(List.of("정식"), true, null),
                new MenuBoardComparisonRequest(List.of("정식"), true, 0), new MenuBoardComparisonRequest(List.of("정식"), true, 2),
                new MenuBoardComparisonRequest(null, true, 1))) {
            assertThatThrownBy(() -> MenuBoardInputPolicy.names(request)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> MenuBoardInputPolicy.names(null)).isInstanceOf(ApiException.class);
    }
    private static MenuBoardComparisonRequest request(List<String> names) { return new MenuBoardComparisonRequest(names, true, 1); }
}
