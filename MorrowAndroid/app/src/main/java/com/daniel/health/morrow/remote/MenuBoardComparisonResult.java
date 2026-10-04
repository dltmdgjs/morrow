package com.daniel.health.morrow.remote;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Detached, plain-text menu-name annotations. No numeric nutrition or external metadata is accepted. */
public final class MenuBoardComparisonResult {
    public final String status;
    public final int inputMenuCount, comparedMenuCount;
    public final List<Selection> selections;

    private MenuBoardComparisonResult(String status, int input, int compared, List<Selection> selections) {
        this.status = status; this.inputMenuCount = input; this.comparedMenuCount = compared;
        this.selections = Collections.unmodifiableList(new ArrayList<>(selections));
    }

    public static MenuBoardComparisonResult parse(JsonObject response, int expectedInputCount) {
        int expected = expectedInputCount >= 1 && expectedInputCount <= MenuBoardSubmission.MAX_NAMES ? expectedInputCount : 0;
        MenuBoardComparisonResult unavailable = new MenuBoardComparisonResult("UNAVAILABLE", expected, 0, Collections.emptyList());
        if (response == null || expected == 0) return unavailable;
        String status = string(response, "status");
        int input = integer(response, "inputMenuCount"), compared = integer(response, "comparedMenuCount");
        if (input != expected || compared < 0 || compared > input) return unavailable;
        JsonElement array = response.get("selections");
        if (array == null || !array.isJsonArray() || array.getAsJsonArray().size() > 3) return unavailable;
        if ("REVIEW_REQUIRED".equals(status) || "UNAVAILABLE".equals(status)) {
            if (compared != 0 || array.getAsJsonArray().size() != 0) return unavailable;
            return new MenuBoardComparisonResult(status, input, 0, Collections.emptyList());
        }
        if (!"COMPARED".equals(status) || compared != input || array.getAsJsonArray().size() < 1
                || array.getAsJsonArray().size() > compared) return unavailable;
        List<Selection> selected = new ArrayList<>();
        Set<Integer> unique = new LinkedHashSet<>();
        for (JsonElement item : array.getAsJsonArray()) {
            if (!item.isJsonObject()) return unavailable;
            JsonObject data = item.getAsJsonObject();
            int index = integer(data, "menuIndex");
            if (index < 0 || index >= input || !unique.add(index) || !"MENU_NAME".equals(string(data, "comparisonBasis"))) return unavailable;
            List<String> reasons = lines(data.get("reasons"), true, 5);
            List<String> limitations = lines(data.get("limitations"), false, 3);
            if (reasons == null || limitations == null) return unavailable;
            selected.add(new Selection(index, reasons, limitations));
        }
        return new MenuBoardComparisonResult(status, input, compared, selected);
    }

    public static final class Selection {
        public final int menuIndex;
        public final String comparisonBasis = "MENU_NAME";
        public final List<String> reasons, limitations;
        private Selection(int index, List<String> reasons, List<String> limitations) {
            this.menuIndex = index;
            this.reasons = Collections.unmodifiableList(new ArrayList<>(reasons));
            this.limitations = Collections.unmodifiableList(new ArrayList<>(limitations));
        }
    }

    private static String string(JsonObject data, String key) {
        JsonElement value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }
    private static int integer(JsonObject data, String key) {
        JsonElement value = data.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return -1;
        try { double number = value.getAsDouble(); return Double.isFinite(number) && number >= 0 && number <= 20 && number == Math.rint(number) ? (int) number : -1; }
        catch (RuntimeException malformed) { return -1; }
    }
    private static List<String> lines(JsonElement value, boolean required, int maximum) {
        if (value == null || value.isJsonNull()) return required ? null : Collections.emptyList();
        if (!value.isJsonArray() || value.getAsJsonArray().size() > maximum) return null;
        List<String> result = new ArrayList<>();
        for (JsonElement item : value.getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) return null;
            String text = item.getAsString().trim();
            if (text.isEmpty() || text.length() > 500 || text.chars().anyMatch(character -> Character.isISOControl(character) && character != '\n')) return null;
            result.add(text);
        }
        return required && result.isEmpty() ? null : Collections.unmodifiableList(result);
    }
}
