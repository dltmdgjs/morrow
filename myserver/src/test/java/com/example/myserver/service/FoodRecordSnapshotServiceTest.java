package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.food.FoodMasterBatchItemRequest;
import com.example.myserver.dto.food.FoodMasterBatchRecordRequest;
import com.example.myserver.dto.food.FoodMasterRecordRequest;
import com.example.myserver.exception.FoodMasterNotFoundException;
import com.example.myserver.repository.FoodRecordRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FoodRecordSnapshotServiceTest {
    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);
    private final FoodRecordRepository repo = mock(FoodRecordRepository.class);
    private final MemberService members = mock(MemberService.class);
    private final FoodMasterService masters = mock(FoodMasterService.class);
    private final GamificationService gamification = mock(GamificationService.class);
    private final FoodRecordService service = new FoodRecordService(repo, members, masters,
            new FoodNutritionCalculationService(), gamification);
    private final Member member = new Member("record-service-unit@example.com", "encoded", "기록 회원");

    @BeforeEach
    void setUp() { when(gamification.lockMember(7L)).thenReturn(member); }

    @Test
    void newRecordUsesTheEffectiveUnitWithoutChangingTheMaster() {
        FoodMaster master = master(11L, "현재 음식");
        when(masters.requireComplete(11L)).thenReturn(master);
        when(masters.effectiveUnit(master)).thenReturn(FoodUnit.G);

        var saved = service.createFromMaster(7L, request(11L, "150", null));

        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.G);
        assertThat(saved.calories()).isEqualTo(248);
        assertThat(saved.foodMasterId()).isEqualTo(11L);
        assertThat(master.getBaseUnit()).isEqualTo(FoodUnit.ML);
        verify(repo).save(any(FoodRecord.class));
    }

    @Test
    void everyBatchItemStoresItsEffectiveUnit() {
        FoodMaster first = master(11L, "첫 음식");
        FoodMaster second = master(12L, "둘 음식");
        when(masters.requireComplete(any(java.util.Collection.class))).thenReturn(Map.of(11L, first, 12L, second));
        when(masters.effectiveUnit(first)).thenReturn(FoodUnit.G);
        when(masters.effectiveUnit(second)).thenReturn(FoodUnit.ML);

        var saved = service.createBatchFromMaster(7L, new FoodMasterBatchRecordRequest(DATE, MealType.LUNCH,
                List.of(new FoodMasterBatchItemRequest(11L, decimal("100")),
                        new FoodMasterBatchItemRequest(12L, decimal("200")))));

        assertThat(saved).extracting(response -> response.amountUnit()).containsExactly(FoodUnit.G, FoodUnit.ML);
        assertThat(first.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(second.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    @Test
    void sameFoodMetadataEditDoesNotLookupAMissingOrIncompleteCurrentMaster() {
        FoodRecord record = existing(master(11L, "과거 음식"));
        record.getFoodMaster().reviseNutrition(decimal("999"), null, null, null, null, null, null);

        var saved = service.updateFromMaster(7L, 91L,
                new FoodMasterRecordRequest(DATE.plusDays(1), MealType.DINNER, 11L, decimal("150")));

        assertThat(saved.date()).isEqualTo(DATE.plusDays(1));
        assertThat(saved.mealType()).isEqualTo(MealType.DINNER);
        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.ML);
        assertThat(saved.calories()).isEqualTo(248);
        assertThat(saved.foodName()).isEqualTo("과거 음식");
        verifyNoInteractions(masters);
    }

    @Test
    void sameFoodAmountChangeScalesTheSavedSnapshotEvenWhenTheCurrentMasterIsIncomplete() {
        FoodRecord record = existing(master(11L, "과거 음식"));
        record.getFoodMaster().reviseNutrition(decimal("999"), null, null, null, null, null, null);

        var saved = service.updateFromMaster(7L, 91L, request(11L, "200", false));

        assertThat(saved.calories()).isEqualTo(331);
        assertThat(saved.carbohydrate()).isEqualByComparingTo("40");
        assertThat(saved.protein()).isEqualByComparingTo("62");
        assertThat(saved.fat()).isEqualByComparingTo("7.2");
        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.ML);
        verifyNoInteractions(masters);
    }

    @Test
    void explicitCurrentMasterSelectionRefreshesTheSameIdSnapshotAndEffectiveUnit() {
        FoodMaster master = master(11L, "현재 음식");
        FoodRecord record = existing(master);
        master.reviseNutrition(decimal("250"), decimal("40"), decimal("15"), decimal("9"), null, null, null);
        ReflectionTestUtils.setField(master, "name", "명시적으로 선택한 현재 이름");
        when(masters.requireComplete(11L)).thenReturn(master);
        when(masters.effectiveUnit(master)).thenReturn(FoodUnit.G);

        var saved = service.updateFromMaster(7L, 91L, request(11L, "150", true));

        assertThat(saved.id()).isEqualTo(91L);
        assertThat(saved.foodMasterId()).isEqualTo(11L);
        assertThat(saved.foodName()).isEqualTo("명시적으로 선택한 현재 이름");
        assertThat(saved.calories()).isEqualTo(375);
        assertThat(saved.protein()).isEqualByComparingTo("22.5");
        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.G);
        assertThat(master.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    @Test
    void replacingTheFoodIdUsesTheNewMasterAndLeavesOriginalMasterUntouched() {
        FoodMaster oldMaster = master(11L, "과거 음식");
        existing(oldMaster);
        FoodMaster replacement = master(12L, "교체 음식");
        replacement.reviseNutrition(decimal("100"), decimal("10"), decimal("2"), decimal("1"), null, null, null);
        when(masters.requireComplete(12L)).thenReturn(replacement);
        when(masters.effectiveUnit(replacement)).thenReturn(FoodUnit.G);

        var saved = service.updateFromMaster(7L, 91L, request(12L, "200", null));

        assertThat(saved.foodMasterId()).isEqualTo(12L);
        assertThat(saved.foodName()).isEqualTo("교체 음식");
        assertThat(saved.calories()).isEqualTo(200);
        assertThat(saved.amountUnit()).isEqualTo(FoodUnit.G);
        assertThat(oldMaster.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    @Test
    void missingOrIncompleteNewMasterAndExplicitRefreshAreRejectedWithoutChangingHistory() {
        for (Long requestedId : List.of(11L, 99L)) {
            FoodRecord record = existing(master(11L, "과거 음식"));
            when(masters.requireComplete(requestedId)).thenThrow(new FoodMasterNotFoundException());

            assertThatThrownBy(() -> service.updateFromMaster(7L, 91L, request(requestedId, "200", true)))
                    .isInstanceOf(FoodMasterNotFoundException.class);
            assertThat(record.getFoodName()).isEqualTo("과거 음식");
            assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.ML);
            assertThat(record.getAmount()).isEqualByComparingTo("150");
            assertThat(record.getCalories()).isEqualTo(248);
        }
        verify(masters, never()).effectiveUnit(any());
    }

    @Test
    void incompleteMasterCannotBeUsedAsANewSnapshotEvenIfReturnedByTheCatalog() {
        FoodRecord record = existing(master(11L, "과거 음식"));
        FoodMaster incomplete = master(12L, "불완전 음식");
        incomplete.reviseNutrition(decimal("100"), null, decimal("5"), decimal("2"), null, null, null);
        when(masters.requireComplete(12L)).thenReturn(incomplete);

        assertThatThrownBy(() -> service.updateFromMaster(7L, 91L, request(12L, "200", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(record.getFoodMaster().getId()).isEqualTo(11L);
        assertThat(record.getCalories()).isEqualTo(248);
        verify(masters, never()).effectiveUnit(any());
    }

    private FoodRecord existing(FoodMaster master) {
        FoodRecord record = new FoodRecord(member, DATE, MealType.LUNCH, master, FoodUnit.ML,
                decimal("150"), 248, decimal("30"), decimal("46.5"), decimal("5.4"));
        ReflectionTestUtils.setField(record, "id", 91L);
        when(repo.findByIdAndMemberId(91L, 7L)).thenReturn(Optional.of(record));
        return record;
    }

    private static FoodMaster master(Long id, String name) {
        FoodMaster master = new FoodMaster("service-snapshot-fixture", id, name, name.replace(" ", ""),
                decimal("100"), FoodUnit.ML, decimal("100"), decimal("165"), decimal("20"),
                decimal("31"), decimal("3.6"), null, null, null);
        ReflectionTestUtils.setField(master, "id", id);
        return master;
    }

    private static FoodMasterRecordRequest request(Long id, String amount, Boolean current) {
        return new FoodMasterRecordRequest(DATE, MealType.LUNCH, id, decimal(amount), current);
    }

    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
