package com.example.myserver.service.places;

import com.example.myserver.dto.places.*;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MenuComparisonServiceTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 4);
    private final ObjectMapper json = new ObjectMapper();
    private final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    private final PersonalDiningContextService contexts = mock(PersonalDiningContextService.class);
    private final MenuComparisonGenerator generator = mock(MenuComparisonGenerator.class);
    private final Entry menu = menu("a", "Approved synthetic meal", "1 portion", "KNOWN", false);
    private final String ref = OfficialMenuCatalog.comparisonRef(menu);
    private MenuComparisonService service;
    @BeforeEach void setup() {
        service = new MenuComparisonService(catalog, contexts, generator, json, true);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, menu));
        when(contexts.create(1L)).thenReturn(context(false, 2, "READY"));
        when(generator.generate(any())).thenReturn(output("M0", "C_GOAL", "M0_PORTION"));
    }
    @Test void approvedMenuIsComparedWithoutSendingGoogleIdentityLocationWeightExerciseOrCatalogIdentifiers() throws Exception {
        var response = service.compare(1L, request(ref));
        assertThat(response.status()).isEqualTo("COMPARED");
        assertThat(response.comparedMenuCount()).isEqualTo(1);
        assertThat(response.rankings()).hasSize(1);
        assertThat(response.rankings().get(0).comparisonRef()).isEqualTo(ref);
        assertThat(response.rankings().get(0).comparisonBasis()).isEqualTo("NUTRITION");
        var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(generator, times(1)).generate(capture.capture());
        String payload = json.writeValueAsString(capture.getValue());
        assertThat(payload).contains("Approved synthetic meal", "savedDailyCalorieGoal", "null")
                .doesNotContain("Google", "placeId", "latitude", "longitude", "memberId", "email", "name@", "latestWeight",
                        "goalWeight", "exercise", "sourceUrl", "comparisonRef", ref, "SECRET_ADDRESS", "SECRET_GOOGLE_NAME");
        assertThat(capture.getValue().today().calories()).isNull();
        assertThat(capture.getValue().recent().caloriesPerRecordedDay()).isNull();
        assertThat(response.rankings().get(0).reasons()).anyMatch(reason -> reason.contains("하루 목표"));
    }
    @Test void changedRecordsProduceDifferentInputsInsteadOfCachedStaticScores() {
        service.compare(1L, request(ref));
        when(contexts.create(1L)).thenReturn(context(true, 4, "READY"));
        service.compare(1L, request(ref));
        var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(generator, times(2)).generate(capture.capture());
        assertThat(capture.getAllValues().get(0).today().calories()).isNull();
        assertThat(capture.getAllValues().get(1).today().calories()).isEqualTo(900L);
        assertThat(capture.getAllValues().get(1).recent().caloriesPerRecordedDay()).isEqualByComparingTo("1600");
    }
    @Test void disabledConsentErrorsAndDuplicateRefsNeverCallModel() {
        assertThat(new MenuComparisonService(catalog, contexts, generator, json, false).compare(1L, request(ref)).status()).isEqualTo("UNAVAILABLE");
        assertThatThrownBy(() -> service.compare(1L, new MenuComparisonRequest(List.of(ref), null))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.compare(1L, new MenuComparisonRequest(List.of(ref, ref), 1))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(generator, contexts, catalog);
    }
    @Test void unknownExpiredOrHeldReferencesNeverCallModel() {
        when(catalog.comparisonEntries(any())).thenReturn(Map.of());
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("NO_ELIGIBLE_MENUS");
        Entry preview = menu("c", "Held synthetic meal", "1 portion", "KNOWN", true);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, preview));
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("NO_ELIGIBLE_MENUS");
        verifyNoInteractions(generator, contexts);
    }
    @Test void confirmedNameWithoutPortionOrNutritionSupportsQualitativeComparisonWithoutInventingNumbers() {
        Entry namesOnly = new Entry("own-branch", "name-only", "닭구이 정식 · 합성 메뉴", null,
                "https://menus.example.com/item", DAY, DAY.plusDays(7), null, null, null, null, "UNKNOWN", null, false);
        String nameRef = OfficialMenuCatalog.comparisonRef(namesOnly);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(nameRef, namesOnly));
        when(generator.generate(any())).thenReturn(nameOutput("M0", "C_TODAY", "M0_NAME"));
        var result = service.compare(1L, request(nameRef));
        assertThat(result.status()).isEqualTo("COMPARED");
        assertThat(result.rankings().get(0).comparisonBasis()).isEqualTo("MENU_NAME");
        assertThat(result.rankings().get(0).reasons()).anyMatch(value -> value.contains(namesOnly.name()));
        assertThat(result.rankings().get(0).limitations()).anyMatch(value -> value.contains("메뉴명 기준"));
        var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator).generate(capture.capture());
        var input = capture.getValue(); var option = input.menus().get(0);
        assertThat(option.comparisonMode()).isEqualTo("NAME_ONLY");
        assertThat(option.portion()).isNull(); assertThat(option.calories()).isNull();
        assertThat(option.carbohydrate()).isNull(); assertThat(option.protein()).isNull(); assertThat(option.fat()).isNull();
        assertThat(input.evidence()).extracting(MenuComparisonInput.Evidence::id).contains("M0_NAME", "C_TODAY")
                .doesNotContain("M0_CALORIES", "M0_PROTEIN", "M0_MACROS", "M0_PORTION", "M0_WITH_TODAY");
    }
    @Test void unknownPortionDoesNotLetPublishedNumbersBecomeQuantitativeEvidence() {
        Entry unknown = menu("b", "Partial synthetic meal", null, "UNKNOWN", false);
        String unknownRef = OfficialMenuCatalog.comparisonRef(unknown);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(unknownRef, unknown));
        when(generator.generate(any())).thenReturn(nameOutput("M0", "C_GOAL", "M0_NAME"));
        assertThat(service.compare(1L, request(unknownRef)).status()).isEqualTo("COMPARED");
        var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator).generate(capture.capture());
        assertThat(capture.getValue().menus().get(0).comparisonMode()).isEqualTo("NAME_ONLY");
        assertThat(capture.getValue().menus().get(0).calories()).isNull();
        assertThat(capture.getValue().menus().get(0).protein()).isNull();
        assertThat(unknown.calories()).isEqualByComparingTo("500"); // Original published facts are never overwritten.
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"CALORIES\"}]}");
        assertThat(service.compare(1L, request(unknownRef)).status()).isEqualTo("UNAVAILABLE");
    }
    @Test void knownPortionWithoutAnyNutritionIsAlsoNameOnly() {
        Entry namesOnly = new Entry("own-branch", "portion-no-nutrition", "확인된 합성 정식", "1 portion",
                "https://menus.example.com/item", DAY, DAY.plusDays(7), null, null, null, null, "KNOWN", null, false);
        String nameRef = OfficialMenuCatalog.comparisonRef(namesOnly);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(nameRef, namesOnly));
        when(generator.generate(any())).thenReturn(nameOutput("M0", "C_GOAL", "M0_NAME"));
        assertThat(service.compare(1L, request(nameRef)).rankings().get(0).comparisonBasis()).isEqualTo("MENU_NAME");
        when(generator.generate(any())).thenReturn(output("M0", "C_GOAL", "M0_PORTION"));
        assertThat(service.compare(1L, request(nameRef)).status()).isEqualTo("UNAVAILABLE");
    }
    @Test void nameFocusCannotSmuggleNutritionEvidenceEvenWhenNumbersAreAvailable() {
        when(generator.generate(any())).thenReturn(nameOutput("M0", "C_GOAL", "M0_NAME"));
        assertThat(service.compare(1L, request(ref)).rankings().get(0).comparisonBasis()).isEqualTo("MENU_NAME");
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\",\"M0_PROTEIN\"],\"focus\":\"MENU_NAME\"}]}");
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("UNAVAILABLE");
        when(generator.generate(any())).thenReturn(nameOutput("M0", "C_GOAL", "M99_NAME"));
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("UNAVAILABLE");
    }
    @Test void goalNeedsReviewDoesNotCallModel() {
        when(contexts.create(1L)).thenReturn(context(false, 0, "GOAL_REVIEW_REQUIRED"));
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("REVIEW_REQUIRED");
        verifyNoInteractions(generator);
    }
    @Test void exactEmptySelectionIsANormalNoUsefulChoiceWithoutRetryOrInventedRankings() {
        when(generator.generate(any())).thenReturn("{\"selections\":[]}");
        var result = service.compare(1L, request(ref));
        assertThat(result.status()).isEqualTo("NO_USEFUL_SELECTION");
        assertThat(result.inputMenuCount()).isEqualTo(1);
        assertThat(result.comparedMenuCount()).isZero();
        assertThat(result.rankings()).isEmpty();
        verify(generator, times(1)).generate(any());
    }
    @Test void inventedRefsNumbersFreeProseDuplicateSelectionsAndWrongEvidenceAllFallBack() {
        for (String invalid : List.of("not JSON", "{\"selections\":null}", "{\"selections\":{}}", output("M99", "C_GOAL", "M99_PORTION"),
                output("M0", "C_GOAL", "M0_FAKE"), output("M0", "M0_PORTION", "M0_PROTEIN"),
                "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],\"focus\":\"INFORMATION\",\"reason\":\"Skip meals\"}]}",
                "{\"selections\":[],\"calories\":0}", output("M0", "C_GOAL", "C_GOAL"),
                output("M0", "C_GOAL", "M0_PORTION") + " {}",
                "{\"selections\":[],\"selections\":[]}")) {
            when(generator.generate(any())).thenReturn(invalid);
            var result = service.compare(1L, request(ref));
            assertThat(result.status()).as(invalid).isEqualTo("UNAVAILABLE"); assertThat(result.rankings()).isEmpty();
        }
    }
    @Test void providerFailureDoesNotLeakErrorAndDoesNotRetry() {
        when(generator.generate(any())).thenThrow(new IllegalStateException("SECRET_PROMPT_AND_PROVIDER_BODY"));
        var result = service.compare(1L, request(ref));
        assertThat(result.status()).isEqualTo("UNAVAILABLE"); verify(generator, times(1)).generate(any());
        assertThat(result.toString()).doesNotContain("SECRET");
    }
    @Test void malformedJsonAndWrongShapeHaveClosedDiagnosticsWithoutRetainingProviderText() {
        var input = MenuComparisonService.input(List.of(ref), Map.of(ref, menu), context(false, 2, "READY"));
        for (String output : List.of("PRIVATE_PROVIDER_TEXT", "{\"selections\":[],\"selections\":[]}")) {
            assertThatThrownBy(() -> service.validate(output, input, List.of(ref), Map.of(ref, menu)))
                    .isInstanceOf(DiningAiDiagnostics.ValidationFailure.class)
                    .satisfies(failure -> {
                        assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
                        assertThat(failure.getMessage()).isEqualTo("Unverified menu comparison");
                        assertThat(failure.getCause()).isNull();
                    });
        }
        for (String output : List.of("[]", "{\"selections\":[],\"PRIVATE_FIELD\":true}")) {
            assertThatThrownBy(() -> service.validate(output, input, List.of(ref), Map.of(ref, menu)))
                    .satisfies(failure -> assertThat(DiningAiDiagnostics.reason(failure))
                            .isEqualTo(DiningAiDiagnostics.Reason.RESPONSE_SHAPE));
        }
    }
    @Test void expiryDuringProviderCallInvalidatesOutput() {
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, menu), Map.of());
        assertThat(service.compare(1L, request(ref)).status()).isEqualTo("NO_ELIGIBLE_MENUS");
    }
    @Test void partialNutritionStaysUnknownInInputAndResult() {
        Entry partial = new Entry("own-branch", "partial", "Synthetic partial", "1 portion", "https://menus.example.com/item",
                DAY, DAY.plusDays(7), null, null, new BigDecimal("35"), null, "KNOWN", null, false);
        String partialRef = OfficialMenuCatalog.comparisonRef(partial);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(partialRef, partial));
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_TODAY\",\"M0_PROTEIN\"],\"focus\":\"PROTEIN\"}]}");
        var response = service.compare(1L, request(partialRef));
        var capture = org.mockito.ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator).generate(capture.capture());
        assertThat(capture.getValue().menus().get(0).calories()).isNull();
        assertThat(capture.getValue().menus().get(0).carbohydrate()).isNull();
        assertThat(response.status()).isEqualTo("COMPARED");
        assertThat(response.rankings().get(0).limitations()).anyMatch(value -> value.contains("공개되지"));
    }
    @Test void actualCatalogReferencesIgnoreGoogleBranchIdentityButChangeWhenOwnFactsChangeAndExpire() {
        Entry sameFacts = new Entry("different-Google-ID", menu.menuId(), menu.name(), menu.portion(), menu.sourceUrl(), menu.checkedAt(),
                menu.expiresAt(), menu.calories(), menu.carbohydrate(), menu.protein(), menu.fat(), menu.portionStatus(), menu.nutritionSourceUrl(), false);
        assertThat(OfficialMenuCatalog.comparisonRef(sameFacts)).isEqualTo(ref);
        assertThat(OfficialMenuCatalog.comparisonRef(menu("a", "Changed fact", "1 portion", "KNOWN", false))).isNotEqualTo(ref);
        assertThat(OfficialMenuCatalog.comparisonRef(menu("a", "Held", "1 portion", "KNOWN", true))).isNull();
        var properties = new OfficialMenuCatalogProperties(); properties.setAllowedSourceHosts(List.of("menus.example.com"));
        properties.setEntries(List.of(menu, sameFacts));
        ZoneId zone = ZoneId.of("Asia/Seoul");
        Clock current = mock(Clock.class); when(current.getZone()).thenReturn(zone);
        when(current.instant()).thenReturn(DAY.atStartOfDay(zone).toInstant());
        var actual = new OfficialMenuCatalog(properties, current);
        assertThat(actual.comparisonEntries(List.of(ref))).hasSize(1);
        when(current.instant()).thenReturn(DAY.plusDays(8).atStartOfDay(zone).toInstant());
        assertThat(actual.comparisonEntries(List.of(ref))).isEmpty();
    }
    static MenuComparisonRequest request(String ref) { return new MenuComparisonRequest(List.of(ref), 1); }
    static String output(String option, String context, String fact) { return "{\"selections\":[{\"optionId\":\"" + option
            + "\",\"evidenceIds\":[\"" + context + "\",\"" + fact + "\"],\"focus\":\"INFORMATION\"}]}"; }
    static String nameOutput(String option, String context, String fact) {
        return output(option, context, fact).replace("INFORMATION", "MENU_NAME");
    }
    static Entry menu(String id, String name, String portion, String portionStatus, boolean preview) {
        return new Entry("own-branch-" + id, id, name, portion, "https://menus.example.com/item", DAY, DAY.plusDays(7),
                new BigDecimal("500"), new BigDecimal("50"), new BigDecimal("30"), new BigDecimal("15"), portionStatus, null, preview);
    }
    static Personalization context(boolean recorded, int days, String status) {
        return new Personalization(status, DAY, 2000, new BigDecimal("SECRET".length()), DAY, new BigDecimal("65"),
                new Today(recorded, recorded ? 2 : 0, recorded ? 900L : null, recorded ? new BigDecimal("90") : null,
                        recorded ? new BigDecimal("30") : null, recorded ? new BigDecimal("20") : null, true, 60L),
                new Recent(DAY.minusDays(6), DAY, 7, days, days == 0 ? null : new BigDecimal("1600"),
                        new BigDecimal("150"), new BigDecimal("60"), new BigDecimal("50"), 3, 120), "NONE", List.of(), List.of());
    }
}
