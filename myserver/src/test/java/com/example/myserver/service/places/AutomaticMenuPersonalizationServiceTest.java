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
    }
    @Test void radiusAndRefreshWithSameOwnCandidatesReuseButFoodExerciseAndAccountChangesInvalidate() {
        service.compare(99L,2,context("밥",false),places()); service.compare(99L,2,context("밥",false),places());
        verify(generator,times(1)).generate(any());
        service.compare(99L,2,context("계란",false),places());
        service.compare(99L,2,context("계란",true),places());
        service.compare(100L,2,context("계란",true),places());
        verify(generator,times(4)).generate(any());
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
