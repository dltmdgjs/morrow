package com.example.myserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.food.FoodMasterRecordRequest;
import com.example.myserver.dto.food.FoodRecordRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.service.FoodMasterService;
import com.example.myserver.service.FoodRecordService;
import com.example.myserver.service.MemberService;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional
class FoodMasterIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 8, 12);

    @Autowired FoodMasterRepository masters;
    @Autowired FoodMasterService catalog;
    @Autowired FoodRecordService records;
    @Autowired MemberService members;

    Long memberId;
    Long otherId;

    @BeforeEach
    void setUp() {
        memberId = member("food-main@example.com", "음식회원");
        otherId = member("food-other@example.com", "다른회원");
    }

    @Test
    void catalogEditPreservesIdentityAndUnitAndRecalculatesQuantity() {
        FoodMaster master = masters.save(master(31, "감사 사과", "감사사과", "57", "14", "0.3", "0.2"));
        var original = records.createFromMaster(memberId, request(master.getId(), "100"));
        var updated = records.updateFromMaster(memberId, original.id(), request(master.getId(), "200"));
        assertThat(updated.id()).isEqualTo(original.id());
        assertThat(updated.foodMasterId()).isEqualTo(master.getId());
        assertThat(updated.amountUnit()).isEqualTo(FoodUnit.G);
        assertThat(updated.calories()).isEqualTo(114);
        assertThat(updated.carbohydrate()).isEqualByComparingTo("28");
        assertThat(updated.protein()).isEqualByComparingTo("0.60");
        assertThat(records.date(memberId, DATE, MealType.LUNCH)).hasSize(1);
        var lookup = catalog.get(master.getId());
        assertThat(lookup.id()).isEqualTo(master.getId());
        assertThat(lookup.baseUnit()).isEqualTo(FoodUnit.G);
        assertThat(lookup.calories()).isEqualByComparingTo("57");
    }

    @Test
    void searchNormalizesWhitespaceAndReturnsOnlyCompleteRowsInDeterministicOrder() {
        masters.save(master(3, "닭 가슴 살", "닭가슴살", "170", "0", "30", "4"));
        masters.save(master(2, "닭가슴살", "닭가슴살", "165", "0", "31", "3.6"));
        masters.save(master(1, "매운 닭가슴살", "매운닭가슴살", "180", "1", "32", "4"));
        masters.save(master(4, "불완전 닭가슴살", "불완전닭가슴살", "160", null, "30", "3"));

        var result = catalog.search("  닭 가슴 살 ");

        assertThat(result).hasSize(3);
        assertThat(result).extracting(response -> response.name())
                .containsExactly("닭가슴살", "닭 가슴 살", "매운 닭가슴살");
        assertThat(result).allMatch(response -> response.nutritionComplete());
    }

    @Test
    void searchUsesBaseAmountWhenSourceServingWeightIsMissing() {
        masters.save(new FoodMaster(
                "test-data", 20, "모듬찰떡", "모듬찰떡", new BigDecimal("100"), FoodUnit.G,
                null, new BigDecimal("233"), new BigDecimal("42.59"), new BigDecimal("6.31"),
                new BigDecimal("4.12"), null, null, null));

        var result = catalog.search("모듬 찰떡");

        assertThat(result).singleElement().satisfies(food ->
                assertThat(food.servingWeight()).isEqualByComparingTo("100"));
    }

    @Test
    void createFromMasterStoresCalculatedSnapshotAndLink() {
        FoodMaster master = masters.save(master(10, "닭가슴살", "닭가슴살", "165", "0", "31", "3.6"));

        var saved = records.createFromMaster(memberId, request(master.getId(), "150"));

        assertThat(saved.foodName()).isEqualTo("닭가슴살");
        assertThat(saved.amount()).isEqualByComparingTo("150");
        assertThat(saved.calories()).isEqualTo(248);
        assertThat(saved.protein()).isEqualByComparingTo("46.50");
        assertThat(saved.fat()).isEqualByComparingTo("5.40");
        assertThat(saved.foodMasterId()).isEqualTo(master.getId());
        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.G);
    }

    @Test
    void recordSnapshotDoesNotChangeWhenMasterNutritionChanges() {
        FoodMaster master = masters.save(master(11, "김밥", "김밥", "140", "19.98", "4.84", "4.55"));
        var saved = records.createFromMaster(memberId, request(master.getId(), "230"));
        master.reviseNutrition(
                new BigDecimal("999"), new BigDecimal("88"), new BigDecimal("77"),
                new BigDecimal("66"), null, null, null);
        masters.flush();

        var loaded = records.date(memberId, DATE, MealType.LUNCH).get(0);

        assertThat(loaded.foodName()).isEqualTo("김밥");
        assertThat(loaded.calories()).isEqualTo(saved.calories());
        assertThat(loaded.carbohydrate()).isEqualByComparingTo(saved.carbohydrate());
    }

    @Test
    void updateFromMasterKeepsMemberOwnership() {
        FoodMaster master = masters.save(master(12, "사과", "사과", "57", "14", "0.3", "0.2"));
        var saved = records.createFromMaster(memberId, request(master.getId(), "100"));

        assertThatThrownBy(() -> records.updateFromMaster(otherId, saved.id(), request(master.getId(), "200")))
                .isInstanceOf(RecordNotFoundException.class);
    }

    @Test
    void legacyCreateAndManualUpdateStayCompatibleAndClearLineage() {
        FoodMaster master = masters.save(master(13, "사과", "사과", "57", "14", "0.3", "0.2"));
        var linked = records.createFromMaster(memberId, request(master.getId(), "100"));
        var manual = new FoodRecordRequest(
                DATE, MealType.LUNCH, "직접 수정", new BigDecimal("80"), 50,
                new BigDecimal("10"), new BigDecimal("1"), BigDecimal.ZERO);

        var updated = records.update(memberId, linked.id(), manual);
        var legacy = records.create(memberId, manual);

        assertThat(updated.foodMasterId()).isNull();
        assertThat(updated.amountUnit()).isNull();
        assertThat(legacy.foodName()).isEqualTo("직접 수정");
        assertThat(legacy.foodMasterId()).isNull();
    }

    private Long member(String email, String name) {
        return members.create(new MemberRequest(
                email, "password", name, Gender.FEMALE, 30, new BigDecimal("165"),
                new BigDecimal("55"), 1800, ActivityLevel.LIGHT)).id();
    }

    private static FoodMasterRecordRequest request(Long id, String amount) {
        return new FoodMasterRecordRequest(DATE, MealType.LUNCH, id, new BigDecimal(amount));
    }

    private static FoodMaster master(
            long row, String name, String searchName, String calories, String carbohydrate,
            String protein, String fat) {
        return new FoodMaster(
                "test-data", row, name, searchName, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), decimal(calories), decimal(carbohydrate), decimal(protein),
                decimal(fat), null, null, null);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
