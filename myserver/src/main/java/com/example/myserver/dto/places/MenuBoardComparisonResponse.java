package com.example.myserver.dto.places;

import java.util.List;

/** Indices refer to the submitted list. Never echoes or generates menu names or nutritional values. */
public record MenuBoardComparisonResponse(String status, int inputMenuCount, int comparedMenuCount,
        List<Selection> selections) {
    public record Selection(int menuIndex, String comparisonBasis, List<String> reasons, List<String> limitations) {}
    public static MenuBoardComparisonResponse empty(String status, int count) {
        return new MenuBoardComparisonResponse(status, count, 0, List.of());
    }
}
