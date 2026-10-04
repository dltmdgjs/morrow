package com.daniel.health.morrow.ui.menu;

import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class MenuBoardCandidateParserTest {
    @Test public void koreanAndEnglishNamesLosePrices() {
        assertEquals(Arrays.asList("김치찌개", "비빔밥", "Chicken Salad", "Pasta"),
                MenuBoardCandidateParser.parse("김치찌개 9,000원\n비빔밥 ··· 8000\nChicken Salad $12.50\nPasta 9.5"));
    }
    @Test public void priceOnlyAndHeadingsAreNotCandidates() {
        assertEquals(Collections.singletonList("두부덮밥"),
                MenuBoardCandidateParser.parse("MENU\n메뉴판\n가격\n9,000원\n₩ 10,000\n두부덮밥 8500"));
    }
    @Test public void unitPricesAreRemovedWithoutInventingNames() {
        assertEquals(Arrays.asList("등심", "차"),
                MenuBoardCandidateParser.parse("100g당 12,000원\n등심 100g당 12,000원\n차 1잔당 3000원\nper person 15000원"));
    }
    @Test public void phonesWebsitesAndEmailLinesAreDiscarded() {
        assertEquals(Collections.singletonList("김밥"), MenuBoardCandidateParser.parse(
                "02-1234-5678\n010 1234 5678\n전화 문의\nwww.menu.kr\nhttps://menu.test/a\nmenu@example.com\nmenu.co.kr\n김밥 4000"));
    }
    @Test public void compactAndInternationalPhoneNumbersAreNotMenuNames() {
        assertTrue(MenuBoardCandidateParser.parse("01012345678 예약\n+82 10 1234 5678 예약").isEmpty());
    }
    @Test public void reverseUnitPricesAreRemoved() {
        assertEquals(Collections.singletonList("등심"),
                MenuBoardCandidateParser.parse("10,000원/100g\n등심 10000원 / 100g"));
    }
    @Test public void unicodeSpaceCaseAndPriceDuplicatesCollapse() {
        assertEquals(Arrays.asList("Chicken Salad", "김치 찌개"), MenuBoardCandidateParser.parse(
                "Chicken Salad 12000\nchicken  salad 13000\nＣｈｉｃｋｅｎ　Ｓａｌａｄ 12000\n김치 찌개 9000\n김치찌개 10000"));
    }
    @Test public void bulletAndNumberedNamesArePreserved() {
        assertEquals(Arrays.asList("김밥", "순두부", "Sandwich"),
                MenuBoardCandidateParser.parse("1. 김밥 4000\n• 순두부 8000\n- Sandwich $8.00"));
    }
    @Test public void candidatesAreBoundedToTwenty() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) text.append("메뉴").append(i).append(" 9,000원\n");
        assertEquals(20, MenuBoardCandidateParser.parse(text.toString()).size());
    }
    @Test public void namesAreBoundedToEightyCodePoints() {
        List<String> result = MenuBoardCandidateParser.parse("가".repeat(100));
        assertEquals(80, result.get(0).codePointCount(0, result.get(0).length()));
    }
    @Test public void enormousLinesAndContentAfterRawLimitAreIgnored() {
        assertTrue(MenuBoardCandidateParser.parse("가".repeat(20_000) + "\n비빔밥").isEmpty());
    }
    @Test public void blankAndNullReturnNoCandidates() {
        assertTrue(MenuBoardCandidateParser.parse(null).isEmpty());
        assertTrue(MenuBoardCandidateParser.parse(" \n\r\t").isEmpty());
    }
    @Test public void resultsAreImmutable() {
        try { MenuBoardCandidateParser.parse("김밥").add("새 메뉴"); fail(); }
        catch (UnsupportedOperationException expected) { }
    }
    @Test public void numbersInsideActualNamesAreNotRemoved() {
        assertEquals(Arrays.asList("제육2인세트", "B12 샐러드"),
                MenuBoardCandidateParser.parse("제육2인세트 18000원\nB12 샐러드 9000"));
    }
}
