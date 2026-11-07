package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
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
            item.resolution = CatalogResolution.parse(detection, item.candidates);
            // No catalog nutrition means no recordable food. Keep the exclusion visible without requiring a search.
            if (item.candidates.isEmpty()) review.excludedNames.add(name);
            else {
                // The first usable server result is an editable default, never a database write or an AI nutrition estimate.
                item.choose(item.candidates.get(0), true);
                review.items.add(item);
            }
        }
        return review;
    }

    public Item addManual() {
        if (items.size() >= MAX_ITEMS) throw new Invalid("items", "한 번에 음식 10개까지 기록할 수 있어요.");
        Item item = new Item("직접 추가", "LOW", false); items.add(item); return item;
    }

    /** Legacy UI compatibility only; parsed defaults are already selected independently of reference approval. */
    public int quickConfirmCount() {
        if (items.size() > MAX_ITEMS) return 0;
        int count = 0;
        for (Item item : items) if (item != null && item.quickCandidate() != null) count++;
        return count;
    }

    /** Legacy explicit action, not the first-candidate default policy or a save operation. */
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

    /** Batch request contains only date/meal and selected catalog ID/quantity pairs; the UI still confirms saving. */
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
        private boolean defaultSelection;
        private JsonObject confirmedCatalog;
        private CatalogResolution resolution = CatalogResolution.legacy();
        private Item(String name, String confidence, boolean preparationRequired) {
            detectedName = name; this.confidence = confidence; this.preparationRequired = preparationRequired;
        }

        /** Legacy proposal helper; neither confidence nor reference metadata controls the parsed default. */
        public JsonObject quickCandidate() {
            if (isConfirmed() || !Set.of("HIGH", "MEDIUM").contains(confidence) || preparationRequired
                    || candidates.isEmpty() || candidates.size() > MAX_CANDIDATES) return null;
            String detected = normalizedName(detectedName);
            // Older/malformed preparation metadata must not make a generic egg safe for shared-card confirmation.
            if ("계란".equals(detected) || "달걀".equals(detected)) return null;
            if (!resolution.legacy) {
                if (!resolution.referenceReady()) return null;
                Set<Long> present = new HashSet<>();
                for (JsonObject value : candidates) {
                    JsonObject clean = validatedCandidate(value);
                    if (clean == null || !present.add(masterId(clean))) return null;
                }
                if (!present.equals(new HashSet<>(resolution.choices.get(0).candidateIds))) return null;
                return referenceFor(resolution.choices.get(0));
            }
            JsonObject first = validatedCandidate(candidates.get(0));
            if (first == null || !detected.equals(normalizedName(first.get("name").getAsString())))
                return null;
            for (int index = 1; index < candidates.size(); index++) {
                JsonObject next = validatedCandidate(candidates.get(index));
                if (next == null || !sameNutritionProfile(first, next)) return null;
            }
            return first.deepCopy();
        }

        public boolean typeRequired() { return "TYPE_REQUIRED".equals(resolution.status); }
        public boolean profileRequired() { return "PROFILE_REQUIRED".equals(resolution.status); }
        public boolean noCatalogMatch() { return "NO_CATALOG_MATCH".equals(resolution.status); }
        public List<CatalogChoice> catalogChoices() { return resolution.choices; }

        /** Grouping only narrows the editor; reading groups never changes the current selection or quantity. */
        public List<JsonObject> candidatesFor(CatalogChoice choice) {
            List<JsonObject> values = new ArrayList<>();
            if (choice == null || !resolution.choices.contains(choice)) return values;
            for (long id : choice.candidateIds) {
                JsonObject value = candidate(id); if (value != null) values.add(value);
            }
            return values;
        }

        /** This reference remains safe to select only while its validated candidate still exists. */
        public JsonObject referenceFor(CatalogChoice choice) {
            if (choice == null || !resolution.choices.contains(choice) || choice.suggestedFoodMasterId == null
                    || !choice.candidateIds.contains(choice.suggestedFoodMasterId) || candidates.size() > MAX_CANDIDATES) return null;
            JsonObject reference = candidate(choice.suggestedFoodMasterId);
            if (reference == null) return null;
            Set<Long> present = new HashSet<>();
            for (JsonObject value : candidates) {
                if (!choice.candidateIds.contains(safeId(value))) continue;
                JsonObject clean = validatedCandidate(value);
                if (clean == null || !present.add(masterId(clean)) || !sameQuantityNutritionProfile(reference, clean)) return null;
            }
            return present.equals(new HashSet<>(choice.candidateIds)) ? reference : null;
        }

        public String displayName(JsonObject catalog) {
            long id = safeId(catalog);
            for (CatalogChoice choice : resolution.choices)
                if (choice.candidateIds.contains(id)) return choice.label;
            return catalog == null ? detectedName : catalog.get("name").getAsString();
        }

        public String referenceBasis(JsonObject catalog) {
            if (!resolution.referenceReady() || safeId(catalog) != resolution.suggestedFoodMasterId
                    || referenceFor(resolution.choices.get(0)) == null) return "";
            return resolution.referenceBasis;
        }

        private JsonObject candidate(long id) {
            for (JsonObject value : candidates) {
                JsonObject clean = validatedCandidate(value);
                if (clean != null && masterId(clean) == id) return clean.deepCopy();
            }
            return null;
        }

        /** Explicitly changing a result retains its image confidence and the server's original candidate order. */
        public void select(JsonObject catalog) {
            JsonObject clean = validatedCandidate(catalog);
            if (clean == null) throw new Invalid("foodMasterId", "영양정보가 확인된 음식 항목을 선택해주세요.");
            if (isConfirmed() && selected.equals(clean)) {
                defaultSelection = false;
                return; // Explicitly accepting the same food must not discard an edited quantity.
            }
            choose(clean, false);
        }

        private void choose(JsonObject catalog, boolean asDefault) {
            JsonObject clean = validatedCandidate(catalog);
            if (clean == null) throw new Invalid("foodMasterId", "영양정보가 확인된 음식 항목을 선택해주세요.");
            selected = clean.deepCopy();
            confirmedCatalog = clean.deepCopy();
            confirmed = true;
            defaultSelection = asDefault;
            amount = FoodCatalogSelection.defaultAmount(clean);
            for (int index = 0; index < candidates.size(); index++) {
                if (safeId(candidates.get(index)) == masterId(clean)) { candidates.set(index, clean); return; }
            }
            if (candidates.size() >= MAX_CANDIDATES) candidates.remove(candidates.size() - 1);
            candidates.add(clean);
        }

        /** Indicates a still-valid automatic choice, not a user confirmation or a save. */
        public boolean isDefaultSelection() { return defaultSelection && isConfirmed(); }

        /** Compatibility name: a validated selection snapshot, whether automatic or explicitly chosen by the user. */
        public boolean isConfirmed() {
            JsonObject clean = validatedCandidate(selected);
            return confirmed && clean != null
                    && confirmedCatalog != null && confirmedCatalog.equals(clean);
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

    /** Server-reviewed kind groups. IDs refer only to complete candidates from the same response. */
    public static final class CatalogChoice {
        public final String canonicalFoodId, label;
        public final List<Long> candidateIds;
        public final Long suggestedFoodMasterId;
        private CatalogChoice(String canonicalFoodId, String label, List<Long> ids, Long suggested) {
            this.canonicalFoodId = canonicalFoodId; this.label = label;
            candidateIds = Collections.unmodifiableList(new ArrayList<>(ids)); suggestedFoodMasterId = suggested;
        }
    }

    private static final class CatalogResolution {
        private static final String[] FIELDS = {"selectionStatus", "canonicalFoodId", "suggestedFoodMasterId",
                "referenceBasis", "catalogPolicyVersion", "selectionRequired", "choices"};
        final boolean legacy, selectionRequired;
        final String status, canonicalFoodId, referenceBasis, policyVersion;
        final Long suggestedFoodMasterId;
        final List<CatalogChoice> choices;
        private CatalogResolution(boolean legacy, String status, String canonical, Long suggested, String basis,
                String version, boolean required, List<CatalogChoice> choices) {
            this.legacy = legacy; this.status = status; canonicalFoodId = canonical; suggestedFoodMasterId = suggested;
            referenceBasis = basis; policyVersion = version; selectionRequired = required;
            this.choices = Collections.unmodifiableList(new ArrayList<>(choices));
        }
        static CatalogResolution legacy() { return new CatalogResolution(true, "LEGACY", null, null, null, null, true, List.of()); }
        static CatalogResolution invalid() { return new CatalogResolution(false, "INVALID", null, null, null, null, true, List.of()); }
        boolean referenceReady() {
            return "REFERENCE_READY".equals(status) && !selectionRequired && canonicalFoodId != null
                    && suggestedFoodMasterId != null && referenceBasis != null && supportedPolicyVersion(policyVersion)
                    && choices.size() == 1 && canonicalFoodId.equals(choices.get(0).canonicalFoodId)
                    && suggestedFoodMasterId.equals(choices.get(0).suggestedFoodMasterId)
                    && choices.get(0).candidateIds.contains(suggestedFoodMasterId);
        }
        static CatalogResolution parse(JsonObject detection, List<JsonObject> candidates) {
            boolean present = false;
            for (String field : FIELDS) if (detection.has(field)) present = true;
            if (!present) return legacy();
            try {
                for (String field : FIELDS) if (!detection.has(field)) return invalid();
                String status = text(detection, "selectionStatus", 20);
                if (!Set.of("LEGACY", "REFERENCE_READY", "TYPE_REQUIRED", "PROFILE_REQUIRED", "NO_CATALOG_MATCH").contains(status)) return invalid();
                if (!detection.get("selectionRequired").isJsonPrimitive()
                        || !detection.getAsJsonPrimitive("selectionRequired").isBoolean()) return invalid();
                boolean required = detection.get("selectionRequired").getAsBoolean();
                String canonical = nullableText(detection, "canonicalFoodId", 80);
                if (canonical != null && !canonical.matches("[a-z][a-z0-9-]{0,79}")) return invalid();
                Long suggested = nullableId(detection.get("suggestedFoodMasterId"));
                String basis = nullableText(detection, "referenceBasis", 80), version = nullableText(detection, "catalogPolicyVersion", 100);
                if (!detection.get("choices").isJsonArray() || detection.getAsJsonArray("choices").size() > MAX_CANDIDATES) return invalid();
                Set<Long> available = new HashSet<>(); for (JsonObject candidate : candidates) available.add(masterId(candidate));
                Set<String> canonicalIds = new HashSet<>(); Set<Long> groupedIds = new HashSet<>(); List<CatalogChoice> choices = new ArrayList<>();
                for (JsonElement element : detection.getAsJsonArray("choices")) {
                    if (!element.isJsonObject()) return invalid();
                    JsonObject object = element.getAsJsonObject();
                    String id = text(object, "canonicalFoodId", 80), label = text(object, "label", 40);
                    if (!id.matches("[a-z][a-z0-9-]{0,79}") || !canonicalIds.add(id)
                            || !object.has("candidateIds") || !object.get("candidateIds").isJsonArray()
                            || !object.has("suggestedFoodMasterId")) return invalid();
                    JsonArray array = object.getAsJsonArray("candidateIds"); if (array.size() > MAX_CANDIDATES) return invalid();
                    List<Long> ids = new ArrayList<>();
                    for (JsonElement value : array) {
                        Long candidateId = nullableId(value);
                        if (candidateId == null || !available.contains(candidateId) || !groupedIds.add(candidateId)) return invalid();
                        ids.add(candidateId);
                    }
                    Long reference = nullableId(object.get("suggestedFoodMasterId"));
                    if (reference != null && !ids.contains(reference)) return invalid();
                    choices.add(new CatalogChoice(id, label, ids, reference));
                }
                if ("LEGACY".equals(status)) {
                    // Disabled catalogs deliberately retain the old, exact-name compatibility path only.
                    if (canonical != null || suggested != null || basis != null || version != null
                            || !choices.isEmpty() || !required) return invalid();
                    return legacy();
                }
                if (!supportedPolicyVersion(version)) return invalid();
                if ("NO_CATALOG_MATCH".equals(status)) {
                    if (canonical != null || !required || suggested != null || !choices.isEmpty()) return invalid();
                    return new CatalogResolution(false, status, null, null, basis, version, true, List.of());
                }
                if (canonical == null) return invalid();
                if ("REFERENCE_READY".equals(status)) {
                    CatalogResolution value = new CatalogResolution(false, status, canonical, suggested, basis, version, required, choices);
                    return value.referenceReady() && available.contains(suggested) && groupedIds.equals(available) ? value : invalid();
                }
                if (!required || suggested != null) return invalid();
                if ("PROFILE_REQUIRED".equals(status) && (choices.size() != 1 || !canonical.equals(choices.get(0).canonicalFoodId)
                        || choices.get(0).suggestedFoodMasterId != null)) return invalid();
                return new CatalogResolution(false, status, canonical, null, basis, version, true, choices);
            } catch (RuntimeException ignored) { return invalid(); }
        }
        private static String nullableText(JsonObject object, String key, int max) {
            return object.get(key).isJsonNull() ? null : text(object, key, max);
        }
        private static Long nullableId(JsonElement element) {
            if (element == null) throw invalidResponse();
            if (element.isJsonNull()) return null;
            JsonObject wrapper = new JsonObject(); wrapper.add("id", element); return masterId(wrapper);
        }
        private static boolean supportedPolicyVersion(String version) {
            if (version == null || !version.matches("reviewed-food-identities-[0-9]{4}-[0-9]{2}-[0-9]{2}-v1")) return false;
            try { LocalDate.parse(version.substring("reviewed-food-identities-".length(), version.length() - 3)); return true; }
            catch (RuntimeException invalid) { return false; }
        }
    }

    private static String normalizedName(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFC).replaceAll("[\\s\\p{Z}]+", "").toLowerCase(Locale.ROOT);
    }

    /** ID-only catalog duplicates are interchangeable only when their full nutrition and quantity basis agree. */
    private static boolean sameNutritionProfile(JsonObject first, JsonObject next) {
        return normalizedName(first.get("name").getAsString()).equals(normalizedName(next.get("name").getAsString()))
                && sameQuantityNutritionProfile(first, next);
    }

    /** Reviewed aliases may have different display names, never a different quantity or nutrition profile. */
    private static boolean sameQuantityNutritionProfile(JsonObject first, JsonObject next) {
        if (!first.get("baseUnit").getAsString().equals(next.get("baseUnit").getAsString())) return false;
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
