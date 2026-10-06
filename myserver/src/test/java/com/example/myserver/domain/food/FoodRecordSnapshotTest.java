package com.example.myserver.domain.food;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.myserver.domain.member.Member;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FoodRecordSnapshotTest {
    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);
    private final Member member = new Member("snapshot-unit@example.com", "encoded", "기록 회원");

    @Test
    void explicitRecordUnitNeverMutatesTheMaster() {
        FoodMaster master = master();
        FoodRecord record = new FoodRecord(member, DATE, MealType.LUNCH, master, FoodUnit.G,
                decimal("100"), 100, decimal("20"), decimal("5"), decimal("2"));

        assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.G);
        assertThat(master.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(record.getFoodMaster()).isSameAs(master);
    }

    @Test
    void metadataOnlyEditKeepsEverySnapshotFieldAndTheOriginalAmountRepresentation() {
        FoodRecord record = record(decimal("150.00"), 248, decimal("30.00"), decimal("46.50"), decimal("5.40"));
        FoodMaster master = record.getFoodMaster();
        master.reviseNutrition(decimal("999"), decimal("88"), decimal("77"), decimal("66"), null, null, null);
        ReflectionTestUtils.setField(master, "name", "현재 변경된 이름");

        record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, decimal("150"));

        assertThat(record.getDate()).isEqualTo(DATE.plusDays(1));
        assertThat(record.getMealType()).isEqualTo(MealType.DINNER);
        assertThat(record.getFoodName()).isEqualTo("과거 음식");
        assertThat(record.getFoodMaster()).isSameAs(master);
        assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.ML);
        assertThat(record.getAmount()).isEqualTo(decimal("150.00"));
        assertThat(record.getCalories()).isEqualTo(248);
        assertThat(record.getCarbohydrate()).isEqualTo(decimal("30.00"));
        assertThat(record.getProtein()).isEqualTo(decimal("46.50"));
        assertThat(record.getFat()).isEqualTo(decimal("5.40"));
    }

    @Test
    void amountChangeScalesSavedNutritionAndPreservesTheOriginalUnit() {
        FoodRecord record = record(decimal("150"), 248, decimal("30"), decimal("46.5"), decimal("5.4"));
        record.getFoodMaster().reviseNutrition(decimal("999"), null, null, null, null, null, null);

        record.updateSnapshot(DATE.plusDays(2), MealType.SNACK, decimal("200"));

        assertThat(record.getAmount()).isEqualByComparingTo("200");
        assertThat(record.getCalories()).isEqualTo(331);
        assertThat(record.getCarbohydrate()).isEqualByComparingTo("40");
        assertThat(record.getProtein()).isEqualByComparingTo("62");
        assertThat(record.getFat()).isEqualByComparingTo("7.2");
        assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.ML);
        assertThat(record.getFoodName()).isEqualTo("과거 음식");
    }

    @Test
    void nullZeroOrNegativeNewAmountsFailWithoutChangingTheRecord() {
        for (BigDecimal invalid : new BigDecimal[] {null, BigDecimal.ZERO, decimal("-1")}) {
            FoodRecord record = record(decimal("100"), 100, decimal("20"), decimal("5"), decimal("2"));
            assertThatThrownBy(() -> record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, invalid))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(record.getDate()).isEqualTo(DATE);
            assertThat(record.getAmount()).isEqualByComparingTo("100");
            assertThat(record.getCalories()).isEqualTo(100);
        }
    }

    @Test
    void nullZeroOrNegativeOriginalAmountsCannotBecomeAnImplicitCurrentMasterRecalculation() {
        for (BigDecimal invalid : new BigDecimal[] {null, BigDecimal.ZERO, decimal("-1")}) {
            FoodRecord record = record(invalid, 100, decimal("20"), decimal("5"), decimal("2"));
            assertThatThrownBy(() -> record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, decimal("200")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(record.getDate()).isEqualTo(DATE);
            assertThat(record.getAmount()).isEqualTo(invalid);
        }
    }

    @Test
    void incompleteHistoricalNutritionAllowsMetadataOnlyButRejectsAmountScaling() {
        FoodRecord record = record(decimal("100"), null, null, decimal("5"), decimal("2"));
        record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, decimal("100.0"));
        assertThat(record.getCalories()).isNull();
        assertThat(record.getCarbohydrate()).isNull();

        assertThatThrownBy(() -> record.updateSnapshot(DATE.plusDays(2), MealType.SNACK, decimal("200")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(record.getDate()).isEqualTo(DATE.plusDays(1));
        assertThat(record.getAmount()).isEqualByComparingTo("100");
    }

    @Test
    void missingOrNegativeMacroFieldsAndCalorieOverflowFailAtomically() {
        FoodRecord[] invalidRecords = {
            record(decimal("100"), 100, decimal("20"), null, decimal("2")),
            record(decimal("100"), 100, decimal("20"), decimal("5"), null),
            record(decimal("100"), -1, decimal("20"), decimal("5"), decimal("2")),
            record(decimal("100"), 100, decimal("-1"), decimal("5"), decimal("2")),
            record(decimal("100"), Integer.MAX_VALUE, decimal("20"), decimal("5"), decimal("2")),
        };
        for (FoodRecord record : invalidRecords) {
            Integer before = record.getCalories();
            assertThatThrownBy(() -> record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, decimal("200")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(record.getDate()).isEqualTo(DATE);
            assertThat(record.getCalories()).isEqualTo(before);
            assertThat(record.getAmount()).isEqualByComparingTo("100");
        }
    }

    @Test
    void realZeroNutritionIsValidAndNeverTreatedAsMissing() {
        FoodRecord record = record(decimal("100"), 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        record.updateSnapshot(DATE.plusDays(1), MealType.DINNER, decimal("200"));
        assertThat(record.getCalories()).isZero();
        assertThat(record.getCarbohydrate()).isEqualByComparingTo("0");
        assertThat(record.getProtein()).isEqualByComparingTo("0");
        assertThat(record.getFat()).isEqualByComparingTo("0");
        assertThat(record.getAmount()).isEqualByComparingTo("200");
    }

    private FoodRecord record(BigDecimal amount, Integer calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
        return new FoodRecord(member, DATE, MealType.LUNCH, master(), amount, calories, carbohydrate, protein, fat);
    }

    private static FoodMaster master() {
        return new FoodMaster("snapshot-fixture", 1, "과거 음식", "과거음식", decimal("100"), FoodUnit.ML,
                decimal("100"), decimal("100"), decimal("20"), decimal("5"), decimal("2"), null, null, null);
    }

    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
