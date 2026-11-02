package com.example.myserver.service.places;

import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.MemberService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PersonalDiningRecordContextTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);

    @Test void incompleteDailySumsRemainUnknownInTodayAndRecordedDayAveragesWithoutNullGuidanceErrors() {
        MemberService members = mock(MemberService.class);
        FoodRecordRepository foods = mock(FoodRecordRepository.class);
        ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
        WeightRecordRepository weights = mock(WeightRecordRepository.class);
        when(members.require(1L)).thenReturn(new Member("fixture@example.invalid", "fixture", "Fixture", Gender.MALE,
                30, new BigDecimal("175"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE));
        var partial = mock(FoodRecordRepository.RecordAnalysisDailyTotals.class);
        when(partial.getDate()).thenReturn(TODAY);
        when(partial.getRecordCount()).thenReturn(2L);
        when(partial.getCaloriesCount()).thenReturn(1L);
        when(partial.getCalories()).thenReturn(100L); // SQL's partial SUM must not become the full day's total.
        when(partial.getCarbohydrateCount()).thenReturn(2L);
        when(partial.getCarbohydrate()).thenReturn(new BigDecimal("40"));
        when(partial.getProteinCount()).thenReturn(0L);
        when(partial.getFatCount()).thenReturn(1L);
        when(partial.getFat()).thenReturn(new BigDecimal("5"));
        var known = mock(FoodRecordRepository.RecordAnalysisDailyTotals.class);
        when(known.getDate()).thenReturn(TODAY.minusDays(2));
        when(known.getRecordCount()).thenReturn(1L);
        when(known.getCaloriesCount()).thenReturn(1L);
        when(known.getCalories()).thenReturn(600L);
        when(known.getCarbohydrateCount()).thenReturn(1L);
        when(known.getCarbohydrate()).thenReturn(new BigDecimal("60"));
        when(known.getProteinCount()).thenReturn(1L);
        when(known.getProtein()).thenReturn(new BigDecimal("30"));
        when(known.getFatCount()).thenReturn(1L);
        when(known.getFat()).thenReturn(new BigDecimal("10"));
        when(foods.aggregateAnalysisDays(any(), any(), any())).thenReturn(List.of(known, partial));
        when(exercises.aggregateDays(any(), any(), any())).thenReturn(List.of());
        when(foods.findDiningObservations(any(), any(), any(), any())).thenReturn(List.of());
        when(exercises.findDiningObservations(any(), any(), any(), any())).thenReturn(List.of());
        when(foods.aggregateDiningMeals(any(), any())).thenReturn(List.of());
        var service = new PersonalDiningContextService(members, foods, exercises, weights,
                Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")));

        var legacy = service.create(1L);
        var discovery = service.createForMenuDiscovery(1L);
        for (var snapshot : List.of(legacy, discovery)) {
            assertThat(snapshot.today().foodRecorded()).isTrue();
            assertThat(snapshot.today().foodRecordCount()).isEqualTo(2);
            assertThat(snapshot.today().calories()).isNull();
            assertThat(snapshot.today().protein()).isNull();
            assertThat(snapshot.today().fat()).isNull();
            assertThat(snapshot.today().carbohydrate()).isEqualByComparingTo("40");
            assertThat(snapshot.recent().foodRecordedDays()).isEqualTo(2);
            assertThat(snapshot.recent().averageCaloriesPerRecordedDay()).isNull();
            assertThat(snapshot.recent().averageProteinPerRecordedDay()).isNull();
            assertThat(snapshot.recent().averageFatPerRecordedDay()).isNull();
            assertThat(snapshot.recent().averageCarbohydratePerRecordedDay()).isEqualByComparingTo("50.0");
            assertThat(snapshot.proteinComparisonBasis()).isEqualTo("NONE");
            assertThat(String.join(" ", snapshot.guidance())).doesNotContain("null", "오늘 기록 0 kcal", "평균 0");
        }
        assertThat(String.join(" ", legacy.guidance())).contains("열량 미확인", "단백질 미확인", "평균 열량은 계산하지 않았어요");
        verify(foods, org.mockito.Mockito.never()).aggregateDays(any(), any(), any());
    }

    @Test void partialMealNutritionRemainsNullAndProjectionQueriesHaveExplicitCaps() {
        MemberService members = mock(MemberService.class);
        FoodRecordRepository foods = mock(FoodRecordRepository.class);
        ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
        WeightRecordRepository weights = mock(WeightRecordRepository.class);
        when(members.require(1L)).thenReturn(new Member("fixture@example.invalid", "fixture", "Fixture", Gender.MALE,
                30, new BigDecimal("175"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE));
        when(foods.aggregateAnalysisDays(any(), any(), any())).thenReturn(List.of());
        when(exercises.aggregateDays(any(), any(), any())).thenReturn(List.of());
        when(foods.findDiningObservations(any(), any(), any(), any())).thenReturn(List.of());
        when(exercises.findDiningObservations(any(), any(), any(), any())).thenReturn(List.of());
        var meal = mock(FoodRecordRepository.DiningMealTotals.class);
        when(meal.getMealType()).thenReturn(MealType.LUNCH);
        when(meal.getRecordCount()).thenReturn(2L);
        when(meal.getCaloriesCount()).thenReturn(1L);
        when(meal.getCalories()).thenReturn(100L);
        when(meal.getCarbohydrateCount()).thenReturn(2L);
        when(meal.getCarbohydrate()).thenReturn(new BigDecimal("40"));
        when(meal.getProteinCount()).thenReturn(0L);
        when(meal.getFatCount()).thenReturn(1L);
        when(meal.getFat()).thenReturn(new BigDecimal("5"));
        when(foods.aggregateDiningMeals(1L, TODAY)).thenReturn(List.of(meal));
        var service = new PersonalDiningContextService(members, foods, exercises, weights,
                Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")));

        var context = service.createForMenuDiscovery(1L).diningRecordContext();
        assertThat(context.todayMealTotals()).singleElement().satisfies(observed -> {
            assertThat(observed.recordCount()).isEqualTo(2);
            assertThat(observed.calories()).isNull();
            assertThat(observed.carbohydrate()).isEqualByComparingTo("40");
            assertThat(observed.protein()).isNull();
            assertThat(observed.fat()).isNull();
        });
        verify(foods).findDiningObservations(eq(1L), eq(TODAY.minusDays(6)), eq(TODAY), eq(PageRequest.of(0, 21)));
        verify(exercises).findDiningObservations(eq(1L), eq(TODAY.minusDays(6)), eq(TODAY), eq(PageRequest.of(0, 13)));
        verify(foods).findDiningObservations(eq(1L), eq(TODAY.minusDays(1)), eq(TODAY.minusDays(1)), eq(PageRequest.of(0, 5)));
        verify(exercises).findDiningObservations(eq(1L), eq(TODAY.minusDays(1)), eq(TODAY.minusDays(1)), eq(PageRequest.of(0, 5)));
        assertThat(context.previousDay().foodRecorded()).isFalse();
        assertThat(context.previousDay().foodRecordCount()).isZero();
        assertThat(context.previousDay().calories()).isNull();
        assertThat(context.previousDay().protein()).isNull();
        assertThat(context.previousDay().exerciseRecorded()).isFalse();
        assertThat(context.previousDay().exerciseMinutes()).isNull();
        assertThat(context.previousDay().caloriesBurned()).isNull();
        assertThat(context.previousDay().foodRecords()).isEmpty();
        assertThat(context.previousDay().exerciseRecords()).isEmpty();
    }

    @Test void previousDayIncompleteAggregatesStayUnknownAndDoNotBecomeTodaysTotals() {
        MemberService members = mock(MemberService.class);
        FoodRecordRepository foods = mock(FoodRecordRepository.class);
        ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
        WeightRecordRepository weights = mock(WeightRecordRepository.class);
        when(members.require(1L)).thenReturn(new Member("fixture@example.invalid", "fixture", "Fixture", Gender.MALE,
                30, new BigDecimal("175"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE));
        var food = mock(FoodRecordRepository.RecordAnalysisDailyTotals.class);
        when(food.getDate()).thenReturn(TODAY.minusDays(1));
        when(food.getRecordCount()).thenReturn(2L);
        when(food.getCaloriesCount()).thenReturn(1L);
        when(food.getCalories()).thenReturn(100L);
        when(food.getCarbohydrateCount()).thenReturn(2L);
        when(food.getCarbohydrate()).thenReturn(new BigDecimal("40"));
        when(food.getProteinCount()).thenReturn(1L);
        when(food.getProtein()).thenReturn(new BigDecimal("10"));
        when(food.getFatCount()).thenReturn(2L);
        when(food.getFat()).thenReturn(BigDecimal.ZERO);
        var exercise = mock(ExerciseRecordRepository.RecordAnalysisDailyTotals.class);
        when(exercise.getDate()).thenReturn(TODAY.minusDays(1));
        when(exercise.getRecordCount()).thenReturn(2L);
        when(exercise.getMinutesCount()).thenReturn(2L);
        when(exercise.getMinutes()).thenReturn(50L);
        when(exercise.getCaloriesBurnedCount()).thenReturn(1L);
        when(exercise.getCaloriesBurned()).thenReturn(100L);
        when(foods.aggregateAnalysisDays(any(), any(), any())).thenReturn(List.of(food));
        when(exercises.aggregateDays(any(), any(), any())).thenReturn(List.of(exercise));
        when(exercises.aggregateAnalysisDays(1L, TODAY.minusDays(1), TODAY.minusDays(1))).thenReturn(List.of(exercise));
        var service = new PersonalDiningContextService(members, foods, exercises, weights,
                Clock.fixed(TODAY.atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant(), ZoneId.of("Asia/Seoul")));

        var snapshot = service.createForMenuDiscovery(1L);
        var previous = snapshot.diningRecordContext().previousDay();
        assertThat(previous.foodRecorded()).isTrue();
        assertThat(previous.foodRecordCount()).isEqualTo(2);
        assertThat(previous.calories()).isNull();
        assertThat(previous.carbohydrate()).isEqualByComparingTo("40");
        assertThat(previous.protein()).isNull();
        assertThat(previous.fat()).isEqualByComparingTo("0");
        assertThat(previous.exerciseRecorded()).isTrue();
        assertThat(previous.exerciseRecordCount()).isEqualTo(2);
        assertThat(previous.exerciseMinutes()).isEqualTo(50);
        assertThat(previous.caloriesBurned()).isNull();
        assertThat(previous.foodDetailsTruncated()).isTrue();
        assertThat(previous.exerciseDetailsTruncated()).isTrue();
        assertThat(snapshot.today().foodRecorded()).isFalse();
        assertThat(snapshot.today().calories()).isNull();
        assertThat(snapshot.today().exerciseRecorded()).isFalse();
        assertThat(snapshot.today().exerciseMinutes()).isNull();
        verify(foods).aggregateAnalysisDays(1L, TODAY.minusDays(1), TODAY.minusDays(1));
        verify(exercises).aggregateAnalysisDays(1L, TODAY.minusDays(1), TODAY.minusDays(1));
    }

    @Test void legacyConstructorsKeepOptionalFieldsAbsentAndNewMenuPersonalizationIsAdditive() {
        var json = new ObjectMapper();
        var oldDiningContext = new NearbyRecommendationsResponse.DiningRecordContext(null, List.of(), 0,
                false, List.of(), 0, false, List.of());
        assertThat(oldDiningContext.previousDay()).isNull();
        assertThat(json.valueToTree(oldDiningContext).has("previousDay")).isFalse();
        Personalization legacy = new Personalization("READY", null, 2000, null, null, null,
                null, null, "NONE", List.of(), List.of());
        assertThat(json.valueToTree(legacy).has("diningRecordContext")).isFalse();
        var five = new NearbyRecommendationsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", legacy, List.of());
        var six = new NearbyRecommendationsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", legacy, List.of(), null);
        var seven = new NearbyRecommendationsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", legacy, List.of(), null, null);
        for (var response : List.of(five, six, seven)) {
            assertThat(response.menuPersonalization()).isNull();
            assertThat(json.valueToTree(response).has("menuPersonalization")).isFalse();
            assertThat(json.valueToTree(response).has("mealGuidance")).isFalse();
        }
        var comparison = MenuComparisonResponse.empty("NO_VERIFIED_MENUS", 0);
        var enhanced = new NearbyRecommendationsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", legacy,
                List.of(), null, null, comparison);
        assertThat(enhanced.menuPersonalization()).isSameAs(comparison);
        assertThat(json.valueToTree(enhanced).path("menuPersonalization").path("status").asText()).isEqualTo("NO_VERIFIED_MENUS");
    }
}
