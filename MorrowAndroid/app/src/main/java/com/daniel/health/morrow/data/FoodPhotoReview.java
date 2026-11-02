package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Editable review of detected labels against server-provided FoodMaster candidates, never AI nutrition. */
public final class FoodPhotoReview {
    public static final int MAX_ITEMS = 10;
    public static final int MAX_CANDIDATES = 5;
    private static final BigDecimal MAX_RECORD_MACRO = new BigDecimal("999999.99");
    public final List<Item> items = new ArrayList<>();
    /** Detected foods with no usable catalog candidate are omitted, never assigned invented nutrition. */
    public final List<String> excludedNames = new ArrayList<>();

    public static final class Invalid extends IllegalArgumentException {
        public final String field;
        public Invalid(String field, String message) { super(message); this.field = field; }
    }

    private FoodPhotoReview() {}

    /** A missing/malformed detection envelope is an error, not an invented empty/zero analysis. */
    public static FoodPhotoReview parse(JsonObject response) {
        if (response == null || !response.has("detections") || !response.get("detections").isJsonArray())
            throw invalidResponse();
        JsonArray detections = response.getAsJsonArray("detections");
        if (detections.size() > MAX_ITEMS) throw new Invalid("items", "한 번에 음식 10개까지 확인할 수 있어요. 사진을 나눠 선택해주세요.");
        FoodPhotoReview review = new FoodPhotoReview();
        for (JsonElement element : detections) {
            if (!element.isJsonObject()) throw invalidResponse();
            JsonObject detection = element.getAsJsonObject();
            String name = text(detection, "detectedName", 150);
            String confidence = text(detection, "confidence", 6);
            if (!Set.of("HIGH", "MEDIUM", "LOW").contains(confidence)
                    || !detection.has("candidates") || !detection.get("candidates").isJsonArray()) throw invalidResponse();
            JsonArray candidates = detection.getAsJsonArray("candidates");
            if (candidates.size() > MAX_CANDIDATES) throw invalidResponse();
            Item item = new Item(name, confidence, optionalBoolean(detection, "preparationRequired"));
            Set<Long> seen = new HashSet<>();
            for (JsonElement candidate : candidates) {
                if (!candidate.isJsonObject()) continue;
                JsonObject clean = validatedCandidate(candidate.getAsJsonObject());
                if (clean != null && seen.add(masterId(clean))) item.candidates.add(clean);
            }
            // No catalog nutrition means no recordable food. Keep the exclusion visible without requiring a search.
            if (item.candidates.isEmpty()) review.excludedNames.add(name);
            // Image confidence identifies a label, not a matching catalog food. Retained items start unconfirmed.
            else review.items.add(item);
        }
        return review;
    }

    public Item addManual() {
        if (items.size() >= MAX_ITEMS) throw new Invalid("items", "한 번에 음식 10개까지 기록할 수 있어요.");
        Item item = new Item("직접 추가", "LOW", false); items.add(item); return item;
    }

    /** Count safe exact-name proposals without confirming foods or calculating their nutrients. */
    public int quickConfirmCount() {
        if (items.size() > MAX_ITEMS) return 0;
        int count = 0;
        for (Item item : items) if (item != null && item.quickCandidate() != null) count++;
        return count;
    }

    /** Called only by the user's explicit shared-card confirmation action; ambiguous items remain unconfirmed. */
    public int confirmQuickCandidates() {
        if (items.size() > MAX_ITEMS) return 0;
        int count = 0;
        for (Item item : items) {
            JsonObject candidate = item == null ? null : item.quickCandidate();
            if (candidate != null) { item.select(candidate); count++; }
        }
        return count;
    }

    public boolean ready() {
        if (items.isEmpty() || items.size() > MAX_ITEMS) return false;
        for (Item item : items) if (item == null || !item.ready()) return false;
        return true;
    }

    /** Batch request contains only date/meal and user-reviewed catalog ID/quantity pairs. */
    public JsonObject buildPayload(LocalDate date, String meal) {
        if (items.isEmpty() || items.size() > MAX_ITEMS) throw new Invalid("items", "기록할 음식을 1~10개 선택해주세요.");
        JsonArray selected = new JsonArray();
        for (Item item : items) {
            if (item == null || !item.isConfirmed())
                throw new Invalid("foodMasterId", "각 음식이 실제 먹은 음식과 같은지 확인하고 선택해주세요.");
            BigDecimal quantity = amount(item.amount);
            if (quantity == null) throw new Invalid("amount", "먹은 양을 0보다 큰 숫자로 소수점 둘째 자리까지 입력해주세요.");
            if (!item.ready()) throw new Invalid("amount", "먹은 양이 너무 커요. 입력한 양을 확인해주세요.");
            // Reuse established date/meal/quantity validation without manual-food fields.
            JsonObject single = RecordPayloads.build("FOOD", date, meal, masterId(item.selected), Map.of("amount", quantity.toPlainString()));
            JsonObject entry = new JsonObject();
            entry.add("foodMasterId", single.get("foodMasterId").deepCopy());
            entry.add("amount", single.get("amount").deepCopy());
            selected.add(entry);
        }
        JsonObject request = new JsonObject(); request.addProperty("date", date.toString());
        request.addProperty("mealType", meal); request.add("items", selected); return request;
    }

    /** Portion totals use the same database-basis rounding as the existing meal editor. */
    public FoodNutritionPreview.Preview preview(JsonObject member) {
        if (!ready()) return FoodNutritionPreview.calculate(false, null, null, false, Map.of("amount", ""), member);
        BigDecimal calories = BigDecimal.ZERO, carb = BigDecimal.ZERO, protein = BigDecimal.ZERO, fat = BigDecimal.ZERO;
        for (Item item : items) {
            FoodNutritionPreview.Preview value = item.preview(member);
            calories = calories.add(value.calories); carb = carb.add(value.carbohydrate);
            protein = protein.add(value.protein); fat = fat.add(value.fat);
        }
        JsonObject total = new JsonObject(); total.addProperty("baseAmount", 1);
        total.addProperty("calories", calories); total.addProperty("carbohydrate", carb);
        total.addProperty("protein", protein); total.addProperty("fat", fat);
        return FoodNutritionPreview.calculate(false, total, null, false, Map.of("amount", "1"), member);
    }

    public static final class Item {
        public final String detectedName, confidence;
        public final boolean preparationRequired;
        public final List<JsonObject> candidates = new ArrayList<>();
        public JsonObject selected;
        public String amount = "";
        private boolean confirmed;
        private JsonObject confirmedCatalog;
        private Item(String name, String confidence, boolean preparationRequired) {
            detectedName = name; this.confidence = confidence; this.preparationRequired = preparationRequired;
        }

        /** Exact-name proposal only, not automatic food selection. Alias, cooking and nutrition ambiguity require choice. */
        public JsonObject quickCandidate() {
            if (isConfirmed() || !Set.of("HIGH", "MEDIUM").contains(confidence) || preparationRequired
                    || candidates.isEmpty() || candidates.size() > MAX_CANDIDATES) return null;
            String detected = normalizedName(detectedName);
            // Older/malformed preparation metadata must not make a generic egg safe for shared-card confirmation.
            if ("계란".equals(detected) || "달걀".equals(detected)) return null;
            JsonObject first = validatedCandidate(candidates.get(0));
            if (first == null || !detected.equals(normalizedName(first.get("name").getAsString())))
                return null;
            for (int index = 1; index < candidates.size(); index++) {
                JsonObject next = validatedCandidate(candidates.get(index));
                if (next == null || !sameNutritionProfile(first, next)) return null;
            }
            return first.deepCopy();
        }

        /** Explicitly choosing a LOW/unmatched search result does not promote its image confidence. */
        public void select(JsonObject catalog) {
            JsonObject clean = validatedCandidate(catalog);
            if (clean == null) throw new Invalid("foodMasterId", "영양정보가 확인된 음식 항목을 선택해주세요.");
            if (requiresPreparationSelection(clean))
                throw new Invalid("foodMasterId", "계란의 조리 방법까지 확인해주세요. 삶은 계란이나 계란 프라이처럼 실제 먹은 항목을 선택해주세요.");
            selected = clean.deepCopy();
            confirmedCatalog = clean.deepCopy();
            confirmed = true;
            amount = FoodCatalogSelection.defaultAmount(clean);
            candidates.removeIf(value -> value == null || safeId(value) == masterId(clean));
            candidates.add(0, clean);
            while (candidates.size() > MAX_CANDIDATES) candidates.remove(candidates.size() - 1);
        }

        /** Public draft fields cannot turn an unreviewed/replaced catalog object into a confirmed food. */
        public boolean isConfirmed() {
            JsonObject clean = validatedCandidate(selected);
            return confirmed && clean != null && !requiresPreparationSelection(clean)
                    && confirmedCatalog != null && confirmedCatalog.equals(clean);
        }

        private boolean requiresPreparationSelection(JsonObject catalog) {
            if (!preparationRequired) return false;
            String name = Normalizer.normalize(catalog.get("name").getAsString(), Normalizer.Form.NFC)
                    .replaceAll("[\\s\\p{Z}]+", "");
            return "계란".equals(name) || "달걀".equals(name);
        }

        public boolean ready() {
            if (!isConfirmed() || FoodPhotoReview.amount(amount) == null) return false;
            FoodNutritionPreview.Preview value = preview(null);
            return value.quantityValid && value.calories != null && macroFits(value.carbohydrate)
                    && macroFits(value.protein) && macroFits(value.fat);
        }

        public FoodNutritionPreview.Preview preview(JsonObject member) {
            if (!isConfirmed()) return FoodNutritionPreview.calculate(false, null, null, false, Map.of("amount", ""), member);
            JsonObject clean = validatedCandidate(selected);
            String quantity = FoodPhotoReview.amount(amount) == null ? "" : amount.trim();
            return FoodNutritionPreview.calculate(false, clean, null, false, Map.of("amount", quantity), member);
        }
    }

    private static String normalizedName(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("[\\s\\p{Z}]+", "").toLowerCase(Locale.ROOT);
    }

    /** ID-only catalog duplicates are interchangeable only when their full nutrition and quantity basis agree. */
    private static boolean sameNutritionProfile(JsonObject first, JsonObject next) {
        if (!normalizedName(first.get("name").getAsString()).equals(normalizedName(next.get("name").getAsString()))
                || !first.get("baseUnit").getAsString().equals(next.get("baseUnit").getAsString())) return false;
        for (String key : new String[]{"baseAmount", "calories", "carbohydrate", "protein", "fat"})
            if (first.get(key).getAsBigDecimal().compareTo(next.get(key).getAsBigDecimal()) != 0) return false;
        return new BigDecimal(FoodCatalogSelection.defaultAmount(first))
                .compareTo(new BigDecimal(FoodCatalogSelection.defaultAmount(next))) == 0;
    }

    /** Sanitize search/analysis candidates before display or selection; partial nutrition stays unselectable. */
    public static JsonObject validatedCandidate(JsonObject candidate) {
        try {
            if (candidate == null || !candidate.has("nutritionComplete") || !candidate.get("nutritionComplete").isJsonPrimitive()
                    || !candidate.getAsJsonPrimitive("nutritionComplete").isBoolean() || !candidate.get("nutritionComplete").getAsBoolean()) return null;
            long id = masterId(candidate);
            String name = text(candidate, "name", 150), unit = text(candidate, "baseUnit", 2);
            if (!Set.of("g", "ml").contains(unit)) return null;
            BigDecimal base = number(candidate.get("baseAmount"), true, 8);
            if (base == null) return null;
            JsonObject clean = new JsonObject(); clean.addProperty("id", id); clean.addProperty("name", name);
            clean.addProperty("baseUnit", unit); clean.addProperty("baseAmount", base); clean.addProperty("nutritionComplete", true);
            for (String nutrient : new String[]{"calories", "carbohydrate", "protein", "fat"}) {
                BigDecimal value = number(candidate.get(nutrient), false, 8);
                if (value == null) return null;
                clean.addProperty(nutrient, value);
            }
            BigDecimal serving = number(candidate.get("servingWeight"), true, 6);
            if (serving != null) clean.addProperty("servingWeight", serving);
            return clean;
        } catch (RuntimeException ignored) { return null; }
    }

    public static long masterId(JsonObject catalog) {
        JsonElement element = catalog == null ? null : catalog.get("id");
        if (element == null || !element.isJsonPrimitive()) throw invalidResponse();
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) throw invalidResponse();
        String raw = primitive.getAsString();
        if (!raw.matches("[0-9]{1,19}")) throw invalidResponse();
        try { long value = Long.parseLong(raw); if (value > 0) return value; }
        catch (NumberFormatException ignored) { }
        throw invalidResponse();
    }

    private static long safeId(JsonObject candidate) { try { return masterId(candidate); } catch (RuntimeException ignored) { return -1; } }
    private static boolean macroFits(BigDecimal value) { return value != null && value.signum() >= 0 && value.compareTo(MAX_RECORD_MACRO) <= 0; }
    private static BigDecimal amount(String raw) { return number(raw == null ? null : new JsonPrimitive(raw.trim()), true, 6); }
    private static BigDecimal number(JsonElement element, boolean positive, int digits) {
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) return null;
        String raw = primitive.getAsString(); if (raw.length() > 64) return null;
        try {
            BigDecimal value = new BigDecimal(raw);
            if (value.signum() < (positive ? 1 : 0) || value.scale() > 2 || value.scale() < -digits
                    || (long) value.precision() - value.scale() > digits) return null;
            return value;
        } catch (NumberFormatException ignored) { return null; }
    }
    private static String text(JsonObject object, String key, int max) {
        JsonElement element = object == null ? null : object.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) throw invalidResponse();
        String value = element.getAsString().trim();
        if (value.isEmpty() || value.length() > max) throw invalidResponse();
        return value;
    }
    private static boolean optionalBoolean(JsonObject object, String key) {
        if (!object.has(key)) return false;
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw invalidResponse();
        return value.getAsBoolean();
    }
    private static Invalid invalidResponse() { return new Invalid("response", "사진 분석 결과를 확인하지 못했어요. 다시 선택해주세요."); }
}
