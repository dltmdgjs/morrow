package com.daniel.health.morrow.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure synthetic text/bounds parsing: no OCR, provider, device storage or network calls. */
public final class MenuBoardDataTest {
    @Test public void editorLinesAndListRequestsShareNormalizationAndKeepConfirmedIndices() {
        List<String> result = MenuBoardSubmission.validatedNames("\n  검증용 샐러드 \n\n치킨 Ａ＋Ｂ 세트\r\n");
        assertEquals(Arrays.asList("검증용 샐러드", "치킨 A+B 세트"), result);
        assertEquals(result, MenuBoardSubmission.validatedNames(Arrays.asList("  검증용 샐러드 ", "치킨 Ａ＋Ｂ 세트")));
        try { result.add("임의 변경"); fail("Validated submission must be immutable"); } catch (UnsupportedOperationException expected) { }
        for (String name : Arrays.asList("도시락12팩", "한우1++(200g)", "200g / 300g", "치킨 A+B 세트", "B.M.T", "오트밀 [기본] · 1인분"))
            assertEquals(Collections.singletonList(name), MenuBoardSubmission.validatedNames(Collections.singletonList(name)));
    }

    @Test public void twentyNamesAreAcceptedWithoutTruncationAndTwentyOneOrLongRowsAreRejected() {
        List<String> names = new ArrayList<>(); for (int index = 1; index <= 20; index++) names.add("검증용 메뉴 " + index);
        assertEquals(names, MenuBoardSubmission.validatedNames(names)); names.add("검증용 메뉴 21"); reject(names);
        reject(null); reject(Collections.emptyList()); reject(Collections.singletonList(null)); reject(Collections.singletonList(" "));
        reject(Collections.singletonList("가".repeat(81)));
        // Raw and NFKC-normalized lengths both have an 80-unit bound, not only the stripped result.
        reject(Collections.singletonList(" ".repeat(80) + "가")); reject(Collections.singletonList("㍍".repeat(40)));
        try { MenuBoardSubmission.validatedNames("\n\n"); fail("Empty editor input must be rejected"); } catch (IllegalArgumentException expected) { }
    }

    @Test public void menuLabelsWithTranslationsAndAlternativeSeparatorRemainNamesOnly() {
        List<String> names = Arrays.asList("육회 | 사시미", "한우모듬 (Beef Mix)", "등심", "채끝등심", "안심");
        assertEquals(names, MenuBoardSubmission.validatedNames(names));
        // Allowing a name separator must not allow hidden provider links or contact fields.
        reject(Collections.singletonList("육회 | https://example.com"));
        reject(Collections.singletonList("등심 | 010-1234-5678"));
        reject(Collections.singletonList("등심 | 010|1234|5678"));
    }

    @Test public void duplicatesPersonalIdentifiersMarkupHiddenCharactersAndCoordinatesAreRejected() {
        reject(Arrays.asList("치킨 Ａ＋Ｂ", "치킨 A+B")); reject(Arrays.asList("CHICKEN", "chicken"));
        for (String name : Arrays.asList("https://menu.example.invalid", "www.example.invalid", "menu.example.invalid", "user@example.invalid",
                "010-1234-5678", "1588-1234", "12345678", "+82 10 1234 5678", "샐러드\n파스타", "샐러드\t파스타", "샐러드\u200B", "샐러드\u202E",
                "샐러드\uD800", "<b>샐러드</b>", "공릉로 232", "상계동 10-20", "37.55,127.08")) reject(Collections.singletonList(name));
    }

    @Test public void comparisonUsesZeroBasedConfirmedIndicesAndPlainImmutableAnnotationsOnly() {
        JsonObject response = response(3, 3, 2, 0);
        response.getAsJsonArray("selections").get(0).getAsJsonObject().addProperty("calories", 999);
        MenuBoardComparisonResult result = MenuBoardComparisonResult.parse(response, 3);
        assertEquals("COMPARED", result.status); assertEquals(3, result.inputMenuCount); assertEquals(3, result.comparedMenuCount);
        assertEquals(2, result.selections.get(0).menuIndex); assertEquals(0, result.selections.get(1).menuIndex);
        assertEquals("MENU_NAME", result.selections.get(0).comparisonBasis);
        assertEquals("<b>문자 그대로</b>", result.selections.get(0).reasons.get(4));
        try { result.selections.clear(); fail("Selections must be immutable"); } catch (UnsupportedOperationException expected) { }
        try { result.selections.get(0).reasons.clear(); fail("Reasons must be immutable"); } catch (UnsupportedOperationException expected) { }
        response.getAsJsonArray("selections").get(0).getAsJsonObject().getAsJsonArray("reasons").set(0, new JsonPrimitive("변경"));
        assertEquals("검증용 메뉴명 참고", result.selections.get(0).reasons.get(0));
    }

    @Test public void invalidBasisIndicesCountsSelectionLimitsAndMalformedTextsFailClosed() {
        for (JsonElement basis : Arrays.asList(JsonNull.INSTANCE, new JsonPrimitive("NUTRITION"), new JsonPrimitive("MENU_NAME "),
                new JsonPrimitive(true), new JsonPrimitive(1), new JsonObject())) {
            JsonObject bad = response(2, 2, 0); bad.getAsJsonArray("selections").get(0).getAsJsonObject().add("comparisonBasis", basis); rejected(bad, 2);
        }
        for (JsonElement index : Arrays.asList(new JsonPrimitive(-1), new JsonPrimitive(2), new JsonPrimitive(.5), new JsonPrimitive("0"), JsonNull.INSTANCE)) {
            JsonObject bad = response(2, 2, 0); bad.getAsJsonArray("selections").get(0).getAsJsonObject().add("menuIndex", index); rejected(bad, 2);
        }
        rejected(response(2, 2, 0, 0), 2); rejected(response(2, 2, 0, 1, 0, 1), 2);
        rejected(response(1, 1, 0), 2); rejected(response(21, 21, 0), 21); rejected(response(2, 0, 0), 2); rejected(response(2, 1, 0, 1), 2);
        for (JsonElement reasons : Arrays.asList(JsonNull.INSTANCE, new JsonArray(), new JsonPrimitive("not-an-array"),
                strings("a", "b", "c", "d", "e", "f"), strings("a".repeat(501)), strings("bad\u0001text"))) {
            JsonObject bad = response(2, 2, 0); bad.getAsJsonArray("selections").get(0).getAsJsonObject().add("reasons", reasons); rejected(bad, 2);
        }
        JsonObject missing = response(2, 2, 0); missing.getAsJsonArray("selections").get(0).getAsJsonObject().remove("comparisonBasis"); rejected(missing, 2);
    }

    @Test public void reviewAndUnavailableNeverShowSelectionsOrInventComparedCounts() {
        for (String status : Arrays.asList("REVIEW_REQUIRED", "UNAVAILABLE")) {
            JsonObject response = response(2, 0); response.addProperty("status", status);
            MenuBoardComparisonResult result = MenuBoardComparisonResult.parse(response, 2);
            assertEquals(status, result.status); assertEquals(2, result.inputMenuCount); assertEquals(0, result.comparedMenuCount); assertTrue(result.selections.isEmpty());
            response.add("selections", response(2, 1, 0).get("selections")); rejected(response, 2);
        }
        assertEquals("UNAVAILABLE", MenuBoardComparisonResult.parse(null, 2).status);
    }

    @Test public void comparedMustCoverAllInputsEvenWhenOnlyTheBestThreeSelectionsAreShown() {
        // A valid selection count does not make a partial comparison a completed response.
        for (int input = 2; input <= MenuBoardSubmission.MAX_NAMES; input++) {
            for (int compared = 1; compared < input; compared++) {
                rejected(response(input, compared, 0), input);
            }
        }
        MenuBoardComparisonResult complete = MenuBoardComparisonResult.parse(response(20, 20, 17, 1, 0), 20);
        assertEquals("COMPARED", complete.status);
        assertEquals(20, complete.inputMenuCount);
        assertEquals(20, complete.comparedMenuCount);
        assertEquals(3, complete.selections.size());
    }

    private static void reject(List<String> names) {
        try { MenuBoardSubmission.validatedNames(names); fail("Unconfirmed or unsafe menu text must be rejected"); }
        catch (IllegalArgumentException expected) { assertFalse(expected.getMessage().contains("@")); }
    }
    private static void rejected(JsonObject response, int expectedCount) {
        MenuBoardComparisonResult result = MenuBoardComparisonResult.parse(response, expectedCount);
        assertEquals("UNAVAILABLE", result.status); assertTrue(result.selections.isEmpty()); assertEquals(0, result.comparedMenuCount);
    }
    private static JsonObject response(int input, int compared, int... indices) {
        JsonObject response = new JsonObject(); response.addProperty("status", "COMPARED"); response.addProperty("inputMenuCount", input); response.addProperty("comparedMenuCount", compared);
        JsonArray selected = new JsonArray();
        for (int index : indices) {
            JsonObject selection = new JsonObject(); selection.addProperty("menuIndex", index); selection.addProperty("comparisonBasis", "MENU_NAME");
            selection.add("reasons", strings("검증용 메뉴명 참고", "검증용 기록 참고", "영양값은 미확인", "분량은 미확인", "<b>문자 그대로</b>"));
            selection.add("limitations", strings("검증용 한계 안내")); selected.add(selection);
        }
        response.add("selections", selected); return response;
    }
    private static JsonArray strings(String... values) { JsonArray result = new JsonArray(); for (String value : values) result.add(value); return result; }
}
