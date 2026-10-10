package com.daniel.health.morrow.data;

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import static com.daniel.health.morrow.data.Jsons.*;

/** Food search display and quantity policy. Never converts grams and millilitres. */
public final class FoodCatalogSelection {
    private FoodCatalogSelection() {}

    public static JsonObject fromRecord(JsonObject record) {
        if (num(record, "foodMasterId") <= 0) return null;
        JsonObject catalog = new JsonObject();
        catalog.add("id", record.get("foodMasterId").deepCopy());
        catalog.addProperty("name", str(record, "foodName"));
        catalog.addProperty("baseUnit", str(record, "amountUnit", "g"));
        return catalog;
    }

    public static String unit(JsonObject catalog) { return str(catalog, "baseUnit", "g"); }

    public static String label(JsonObject catalog) {
        return str(catalog, "name") + "\n" + basis(catalog) + "\n" + nutrients(catalog);
    }

    public static String basis(JsonObject catalog) {
        return "기준 " + value(catalog, "baseAmount") + " " + unit(catalog)
                + " · " + value(catalog, "calories") + " kcal";
    }

    public static String nutrients(JsonObject catalog) {
        return "탄수화물 " + value(catalog, "carbohydrate") + " g · 단백질 "
                + value(catalog, "protein") + " g · 지방 " + value(catalog, "fat") + " g";
    }

    /** Use the selected food's provided weight, not its per-100 nutrition basis. */
    public static String defaultAmount(JsonObject catalog) {
        String serving = positiveAmount(catalog, "servingWeight");
        return serving.isEmpty() ? positiveAmount(catalog, "baseAmount") : serving;
    }

    private static String positiveAmount(JsonObject catalog, String key) {
        if (catalog == null || !catalog.has(key) || !catalog.get(key).isJsonPrimitive()) return "";
        try {
            BigDecimal amount = new BigDecimal(catalog.get(key).getAsString());
            return amount.signum() > 0 ? amount.stripTrailingZeros().toPlainString() : "";
        } catch (NumberFormatException ignored) { return ""; }
    }

    public static Selection selection(JsonObject previous, JsonObject chosen, String amount, boolean originalSnapshot) {
        String entered = amount == null ? "" : amount;
        String initial = defaultAmount(chosen);
        String changedNotice = initial.isEmpty() ? "선택한 음식의 단위로 섭취량을 입력해주세요."
                : "선택한 음식의 기본 중량으로 설정했어요. 먹은 양에 맞게 조절해주세요.";
        if (originalSnapshot) {
            return new Selection(initial, changedNotice, true);
        }
        if (previous == null) {
            if (!entered.trim().isEmpty()) {
                return new Selection(initial, changedNotice, false);
            }
            return new Selection(initial, "", false);
        }
        if (id(previous) != id(chosen) || !unit(previous).equals(unit(chosen))) {
            return new Selection(initial, changedNotice, false);
        }
        return new Selection(entered, "", false);
    }

    public static String confirmation(JsonObject originalRecord, JsonObject chosen) {
        return "기존 기록: " + str(originalRecord, "foodName") + " · 기록된 양 "
                + value(originalRecord, "amount") + " " + str(originalRecord, "amountUnit", "g")
                + " · " + value(originalRecord, "calories") + " kcal\n" + nutrients(originalRecord)
                + "\n\n현재 검색 항목: " + label(chosen)
                + "\n\n현재 기준으로 영양정보를 다시 계산합니다. g와 ml는 자동으로 변환하지 않아요."
                + (defaultAmount(chosen).isEmpty() ? " 섭취량을 다시 입력할까요?"
                        : " 섭취량을 선택한 음식의 기본 중량 " + defaultAmount(chosen) + " " + unit(chosen) + "으로 설정할까요?")
                + " 취소하면 기존 기록의 양·단위·영양 기준을 유지합니다.";
    }

    private static String value(JsonObject object, String key) {
        String raw = str(object, key, "미확인");
        try { return new BigDecimal(raw).stripTrailingZeros().toPlainString(); }
        catch (NumberFormatException ignored) { return raw; }
    }

    public static final class Selection {
        public final String amount, notice;
        public final boolean confirmationRequired;
        private Selection(String amount, String notice, boolean confirmationRequired) {
            this.amount = amount; this.notice = notice; this.confirmationRequired = confirmationRequired;
        }
    }
}
