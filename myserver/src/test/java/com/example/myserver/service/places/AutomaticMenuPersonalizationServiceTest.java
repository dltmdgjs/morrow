package com.example.myserver.service.places;

import com.example.myserver.dto.places.*;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AutomaticMenuPersonalizationServiceTest {
    final ObjectMapper json = new ObjectMapper();
    final Clock clock = Clock.fixed(Instant.parse("2026-10-04T00:00:00Z"), ZoneId.of("Asia/Seoul"));
    final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    final MenuComparisonGenerator generator = mock(MenuComparisonGenerator.class);
    final Entry menu = new Entry("SECRET_GOOGLE_BRANCH", "name-only", "확인된 치킨 정식", null,
            "https://menus.example.com/item", LocalDate.of(2026,10,4), LocalDate.of(2026,10,11),
            null, null, null, null, "UNKNOWN", null, false);
    final String ref = OfficialMenuCatalog.comparisonRef(menu);
    AutomaticMenuPersonalizationService service;
    @BeforeEach void setup() {
        service = new AutomaticMenuPersonalizationService(catalog, generator, json, clock, true, Duration.ofSeconds(1));
        when(catalog.find(menu.placeId())).thenReturn(List.of(menu));
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, menu));
        when(generator.generate(any())).thenReturn(selection("MENU_NAME", "C_GOAL"));
    }
    @AfterEach void close() { service.close(); }
    @Test void separateV2ConsentRequiredAndDisabledOrMissingGoalsNeverSendData() {
        for (Integer consent : new Integer[]{null, 0, 1, 3})
            assertThat(service.compare(99L, consent, context("밥", false), places()).status()).isEqualTo("NOT_CONSENTED");
        var old = MenuComparisonServiceTest.context(true, 4, "READY");
        assertThat(service.compare(99L, 2, old, places()).status()).isEqualTo("REVIEW_REQUIRED");
        try (var disabled = new CloseableService(new AutomaticMenuPersonalizationService(catalog,generator,json,clock,false,Duration.ofSeconds(1)))) {
            assertThat(disabled.service.compare(99L,2,context("밥",false),places()).status()).isEqualTo("DISABLED");
        }
        verifyNoInteractions(generator, catalog);
    }
    @Test void nameOnlyMenuUsesDetailedOwnedRecordsWithoutIdentityGoogleLocationOrNutritionGuess() throws Exception {
        var result = service.compare(99L, 2, context("계란",true), places());
        assertThat(result.status()).isEqualTo("COMPARED");
        assertThat(result.rankings().get(0).comparisonBasis()).isEqualTo("MENU_NAME");
        var capture = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator).generate(capture.capture());
        var input = capture.getValue(); String body = json.writeValueAsString(input);
        assertThat(body).contains("계란", "러닝", "durationMinutes", "caloriesBurned", "weightGoalDirection")
                .doesNotContain("SECRET_GOOGLE", "99", "latitude", "longitude", "placeId", "memberId", "email", "sourceUrl", ref, "2026-10");
        assertThat(input.menus().get(0).comparisonMode()).isEqualTo("NAME_ONLY");
        assertThat(input.menus().get(0).calories()).isNull();
        assertThat(input.evidence()).extracting(MenuComparisonInput.Evidence::id).contains("C_FOODS","C_EXERCISES")
                .doesNotContain("M0_CALORIES","M0_PROTEIN");
        assertThat(input.evidence()).filteredOn(value -> "C_EXERCISES".equals(value.id())).singleElement()
                .satisfies(value -> assertThat(value.text()).contains("러닝 30분", "240 kcal", "추정치", "추가 섭취 허용량이 아니에요"));
    }
    @Test void radiusAndRefreshWithSameOwnCandidatesReuseButFoodExerciseAndAccountChangesInvalidate() {
        service.compare(99L,2,context("밥",false),places()); service.compare(99L,2,context("밥",false),places());
        verify(generator,times(1)).generate(any());
        service.compare(99L,2,context("계란",false),places());
        service.compare(99L,2,context("계란",true),places());
        service.compare(100L,2,context("계란",true),places());
        verify(generator,times(4)).generate(any());
    }
    @Test void exerciseEvidenceUsesOnlyNamedTimedTodayRecordsAndKeepsUnknownBurnDistinctFromZero() {
        var base = context("밥", false);
        var records = List.of(new ExerciseObservation(1,"이전 운동",30,200,"AEROBIC"),
                new ExerciseObservation(0," ",30,200,null),
                new ExerciseObservation(0,"시간 없음",null,200,null),
                new ExerciseObservation(0,"걷기",30,150,"AEROBIC"),
                new ExerciseObservation(0,"스트레칭",10,null,null),
                new ExerciseObservation(0,"호흡 운동",5,0,null),
                new ExerciseObservation(0,"오류 소모량",5,-1,null),
                new ExerciseObservation(0,"다섯 번째",20,80,null));
        var details = new DiningRecordContext(base.diningRecordContext().targets(),
                base.diningRecordContext().foodRecords(),1,false,records,records.size(),false,List.of());
        var context = new Personalization(base.status(),base.asOfDate(),base.dailyCalorieGoal(),base.latestWeight(),
                base.latestWeightDate(),base.goalWeight(),base.today(),base.recent(),base.proteinComparisonBasis(),
                base.guidance(),base.limitations(),details);
        var input = AutomaticMenuPersonalizationService.input(List.of(ref), Map.of(ref,menu), context);
        assertThat(input.evidence()).filteredOn(value -> "C_EXERCISES".equals(value.id())).singleElement()
                .satisfies(value -> assertThat(value.text())
                        .contains("걷기 30분 (기록된 예상 소모량 150 kcal)", "스트레칭 10분 (소모 칼로리 미기록)",
                                "호흡 운동 5분 (기록된 예상 소모량 0 kcal)", "오류 소모량 5분 (소모 칼로리 미기록)")
                        .doesNotContain("이전 운동", "시간 없음", "다섯 번째", "-1 kcal"));
    }
    @Test void changingOnlyExerciseNameDurationOrBurnInvalidatesPersonalizationCache() {
        var base = context("밥", true);
        var observations = List.of(new ExerciseObservation(0,"러닝",30,240,"AEROBIC"),
                new ExerciseObservation(0,"러닝",40,240,"AEROBIC"),
                new ExerciseObservation(0,"러닝",40,300,"AEROBIC"),
                new ExerciseObservation(0,"걷기",40,300,"AEROBIC"));
        for (var observation : observations) {
            var details = new DiningRecordContext(base.diningRecordContext().targets(),
                    base.diningRecordContext().foodRecords(),1,false,List.of(observation),1,false,List.of());
            var snapshot = new Personalization(base.status(),base.asOfDate(),base.dailyCalorieGoal(),base.latestWeight(),
                    base.latestWeightDate(),base.goalWeight(),base.today(),base.recent(),base.proteinComparisonBasis(),
                    base.guidance(),base.limitations(),details);
            service.compare(99L,2,snapshot,places());
            service.compare(99L,2,snapshot,places());
        }
        verify(generator,times(4)).generate(any());
    }
    @Test void explicitPreviousDayIsIncludedOnlyInConsentedInputsAndChangesTheSnapshot() throws Exception {
        var prior = new PreviousDayContext(true,1,500L,new BigDecimal("60"),new BigDecimal("25"),new BigDecimal("12"),
                true,1,25L,180L,List.of(new FoodObservation(1,"DINNER","합성 전날 식사")),false,
                List.of(new ExerciseObservation(1,"합성 전날 걷기",25,180,null)),false);
        var snapshot = withPrevious(prior);
        var input = AutomaticMenuPersonalizationService.input(List.of(ref),Map.of(ref,menu),snapshot);
        assertThat(input.recordContext().previousDay()).isEqualTo(prior);
        assertThat(input.evidence()).filteredOn(value -> "C_PREVIOUS_DAY".equals(value.id())).singleElement()
                .satisfies(value -> assertThat(value.text()).contains("어제 식사 기록 1건", "500 kcal", "어제 운동 기록 1건", "25분", "180 kcal"));
        assertThat(MealGuidanceService.input(snapshot,true).evidence()).extracting(MealGuidanceInput.Evidence::id).contains("PREVIOUS_DAY");
        assertThat(json.writeValueAsString(MealGuidanceService.input(snapshot,false))).doesNotContain("previousDay", "합성 전날", "PREVIOUS_DAY");
        assertThat(json.writeValueAsString(input)).doesNotContain("memberId", "latitude", "longitude", "email", "placeId", "sourceUrl");
        service.compare(99L,2,snapshot,places()); service.compare(99L,2,snapshot,places());
        var changed = new PreviousDayContext(prior.foodRecorded(),prior.foodRecordCount(),prior.calories(),prior.carbohydrate(),
                prior.protein(),prior.fat(),true,1,25L,240L,prior.foodRecords(),false,
                List.of(new ExerciseObservation(1,"합성 전날 러닝",25,240,null)),false);
        service.compare(99L,2,withPrevious(changed),places());
        verify(generator,times(2)).generate(any());
        assertThat(MealGuidanceDirections.ALL.get("PROTEIN_OPTIONS").relevantEvidence()).contains("PREVIOUS_DAY");
        assertThat(MealGuidanceDirections.ALL.get("EXERCISE_RECOVERY").relevantEvidence()).doesNotContain("PREVIOUS_DAY");
    }
    private static Personalization withPrevious(PreviousDayContext previous) {
        var base = context("밥",false); var old = base.diningRecordContext();
        var details = new DiningRecordContext(old.targets(),old.foodRecords(),old.foodRecordCount(),old.foodDetailsTruncated(),
                old.exerciseRecords(),old.exerciseRecordCount(),old.exerciseDetailsTruncated(),old.todayMealTotals(),previous);
        return new Personalization(base.status(),base.asOfDate(),base.dailyCalorieGoal(),base.latestWeight(),base.latestWeightDate(),
                base.goalWeight(),base.today(),base.recent(),base.proteinComparisonBasis(),base.guidance(),base.limitations(),details);
    }
    @Test void exerciseAndVarietySelectionsRequireActualRecordEvidenceAndRemainQualitative() {
        when(generator.generate(any())).thenReturn(selection("EXERCISE_MEAL","C_EXERCISES"));
        assertThat(service.compare(99L,2,context("밥",true),places()).rankings().get(0).reasons())
                .anyMatch(reason -> reason.contains("러닝"));
        assertThat(service.compare(100L,2,context("밥",false),places()).status()).isEqualTo("UNAVAILABLE");
        when(generator.generate(any())).thenReturn(selection("MENU_VARIETY","C_FOODS"));
        assertThat(service.compare(101L,2,context("계란",false),places()).rankings().get(0).reasons())
                .anyMatch(reason -> reason.contains("계란"));
    }
    @Test void providerFailureIsCachedAndStaleOrUnapprovedMenusNeverCallModel() {
        when(generator.generate(any())).thenThrow(new IllegalStateException("SECRET_PROVIDER_BODY"));
        assertThat(service.compare(99L,2,context("밥",false),places()).status()).isEqualTo("UNAVAILABLE");
        service.compare(99L,2,context("밥",false),places()); verify(generator,times(1)).generate(any());
        when(catalog.comparisonEntries(any())).thenReturn(Map.of());
        assertThat(service.compare(99L,2,context("밥",false),places()).status()).isEqualTo("NO_ELIGIBLE_MENUS");
        verify(generator,times(1)).generate(any());
    }
    @Test void exactEmptySelectionIsANormalNoUsefulChoiceAndRefreshReusesItWithoutProviderRetry() {
        when(generator.generate(any())).thenReturn("{\"selections\":[]}");
        var snapshot = context("밥", false);
        var result = service.compare(99L, 2, snapshot, places());
        assertThat(result.status()).isEqualTo("NO_USEFUL_SELECTION");
        assertThat(result.inputMenuCount()).isEqualTo(1);
        assertThat(result.comparedMenuCount()).isZero();
        assertThat(result.rankings()).isEmpty();
        assertThat(service.compare(99L, 2, snapshot, places())).isSameAs(result);
        verify(generator, times(1)).generate(any());
    }
    @Test void malformedEmptyExtraAndFabricatedSelectionsStillFailClosedRatherThanBecomingNormalNoChoice() {
        List<String> invalid = List.of("{}", "{\"selections\":null}", "{\"selections\":{}}", "{\"selections\":[],\"menu\":\"invented\"}",
                "{\"selections\":[],\"selections\":[]}", selection("MENU_NAME", "FAKE_RECORD"),
                "{\"selections\":[{\"optionId\":\"M99\",\"evidenceIds\":[\"C_GOAL\",\"M99_NAME\"],\"focus\":\"MENU_NAME\"}]}");
        for (int index = 0; index < invalid.size(); index++) {
            when(generator.generate(any())).thenReturn(invalid.get(index));
            var result = service.compare(200L + index, 2, context("밥", false), places());
            assertThat(result.status()).as(invalid.get(index)).isEqualTo("UNAVAILABLE");
            assertThat(result.rankings()).isEmpty();
        }
        verify(generator, times(invalid.size())).generate(any());
    }
    @Test void duplicateBranchMenuFactsDoNotDuplicateModelOptions() {
        var duplicate = new NearbyRestaurantsResponse("Google","Google Maps","POPULARITY",
                List.of(places().restaurants().get(0), places().restaurants().get(0)));
        assertThat(service.compare(99L,2,context("밥",false),duplicate).inputMenuCount()).isEqualTo(1);
    }
    @Test void v1GuidanceNeverIncludesV2DetailsAndV2SnapshotIncludesThem() throws Exception {
        var context = context("계란",true);
        assertThat(json.writeValueAsString(MealGuidanceService.input(context)))
                .doesNotContain("recordContext", "계란", "러닝", "caloriesBurned");
        assertThat(json.writeValueAsString(MealGuidanceService.input(context,true)))
                .contains("recordContext","계란","러닝");
    }
    static Personalization context(String food, boolean exercised) {
        var base = MenuComparisonServiceTest.context(true,4,"READY");
        var details = new DiningRecordContext(null,List.of(new FoodObservation(0,"LUNCH",food)),1,false,
                exercised ? List.of(new ExerciseObservation(0,"러닝",30,240,"AEROBIC")) : List.of(),exercised ? 1 : 0,false,List.of());
        return new Personalization(base.status(),base.asOfDate(),base.dailyCalorieGoal(),base.latestWeight(),base.latestWeightDate(),
                base.goalWeight(),base.today(),base.recent(),base.proteinComparisonBasis(),base.guidance(),base.limitations(),details);
    }
    NearbyRestaurantsResponse places() {
        return new NearbyRestaurantsResponse("Google","Google Maps","POPULARITY",List.of(new NearbyRestaurantsResponse.Restaurant(
                menu.placeId(),"SECRET_GOOGLE_NAME","SECRET_GOOGLE_ADDRESS",37.5,127,100,"https://maps.google.com/",List.of(),List.of("restaurant"))));
    }
    static String selection(String focus,String evidence) { return "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\""+evidence+"\",\"M0_NAME\"],\"focus\":\""+focus+"\"}]}"; }
    record CloseableService(AutomaticMenuPersonalizationService service) implements AutoCloseable { public void close(){service.close();} }
}
