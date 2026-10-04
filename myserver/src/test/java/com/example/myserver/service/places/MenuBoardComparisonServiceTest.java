package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuBoardComparisonRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MenuBoardComparisonServiceTest {
    private final PersonalDiningContextService contexts = mock(PersonalDiningContextService.class);
    private final MenuComparisonGenerator generator = mock(MenuComparisonGenerator.class);
    private final ObjectMapper json = new ObjectMapper();
    private final MenuComparisonBudget budget = new MenuComparisonBudget();
    private MenuBoardComparisonService service;
    private static final MenuBoardComparisonRequest REQUEST = new MenuBoardComparisonRequest(List.of("닭구이 정식", "Tofu Bowl"), true, 1);
    @BeforeEach void setup() {
        service = new MenuBoardComparisonService(contexts, generator, json, true, budget);
        when(contexts.create(1L)).thenReturn(MenuComparisonServiceTest.context(true, 4, "READY"));
        when(generator.generate(any())).thenReturn(MenuComparisonServiceTest.nameOutput("M1", "C_GOAL", "M1_NAME"));
    }

    @Test void usesUserConfirmedNamesOnlyAndReturnsIndicesWithoutInventingOrEchoingNames() throws Exception {
        var response = service.compare(1L, REQUEST);
        assertThat(response.status()).isEqualTo("COMPARED");
        assertThat(response.inputMenuCount()).isEqualTo(2); assertThat(response.comparedMenuCount()).isEqualTo(2);
        assertThat(response.selections()).singleElement().satisfies(selection -> {
            assertThat(selection.menuIndex()).isEqualTo(1); assertThat(selection.comparisonBasis()).isEqualTo("MENU_NAME");
            assertThat(selection.reasons()).hasSizeBetween(1, 5).allSatisfy(text -> assertThat(text).hasSizeLessThanOrEqualTo(500));
            assertThat(selection.reasons()).anyMatch(text -> text.contains("사용자가 직접 확인"));
            assertThat(selection.limitations()).hasSizeBetween(1, 3).anyMatch(text -> text.contains("서버가 검증한 자료는 아니"));
            assertThat(selection.limitations()).anyMatch(text -> text.contains("알레르기 안전성"));
        });
        var capture = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator, times(1)).generate(capture.capture());
        assertThat(capture.getValue().menus()).extracting(MenuComparisonInput.Menu::officialName).containsExactlyElementsOf(REQUEST.menuNames());
        assertThat(capture.getValue().menus()).allSatisfy(menu -> {
            assertThat(menu.comparisonMode()).isEqualTo("NAME_ONLY"); assertThat(menu.portion()).isNull();
            assertThat(menu.calories()).isNull(); assertThat(menu.carbohydrate()).isNull(); assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
        assertThat(capture.getValue().evidence()).extracting(MenuComparisonInput.Evidence::id)
                .contains("C_GOAL", "C_TODAY", "M0_NAME", "M1_NAME").doesNotContain("M0_PORTION", "M0_CALORIES", "M0_PROTEIN");
        assertThat(json.writeValueAsString(capture.getValue())).doesNotContain("memberId", "placeId", "Google", "latitude", "longitude", "sourceUrl",
                "comparisonRef", "latestWeight", "goalWeight", "exercise", "email", "SECRET");
        assertThat(json.writeValueAsString(response)).doesNotContain("닭구이 정식", "Tofu Bowl", "officialName", "calories", "evidenceIds", "M1_NAME");
    }

    @Test void changedPersonalRecordsProduceFreshContextAndNoCachedMenuScore() {
        service.compare(1L, REQUEST);
        when(contexts.create(1L)).thenReturn(MenuComparisonServiceTest.context(false, 0, "READY"));
        service.compare(1L, REQUEST);
        var capture = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator, times(2)).generate(capture.capture());
        assertThat(capture.getAllValues().get(0).today().calories()).isEqualTo(900);
        assertThat(capture.getAllValues().get(1).today().calories()).isNull();
        assertThat(capture.getAllValues().get(1).recent().caloriesPerRecordedDay()).isNull();
    }

    @Test void twentyNamesRemainInSubmittedOrderAndSelectionNineteenDoesNotRenameOrSkipAnyInput() {
        List<String> names = java.util.stream.IntStream.range(0, 20).mapToObj(index -> "정식 " + index).toList();
        when(generator.generate(any())).thenReturn(MenuComparisonServiceTest.nameOutput("M19", "C_GOAL", "M19_NAME"));
        var result = service.compare(1L, new MenuBoardComparisonRequest(names, true, 1));
        assertThat(result.status()).isEqualTo("COMPARED"); assertThat(result.inputMenuCount()).isEqualTo(20);
        assertThat(result.comparedMenuCount()).isEqualTo(20); assertThat(result.selections()).extracting(selection -> selection.menuIndex()).containsExactly(19);
        var capture = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator, times(1)).generate(capture.capture());
        assertThat(capture.getValue().menus()).extracting(MenuComparisonInput.Menu::officialName).containsExactlyElementsOf(names);
    }

    @Test void disabledInvalidConsentAndUnreadyContextDoNotUseAProvider() {
        assertThat(new MenuBoardComparisonService(contexts, generator, json, false, budget).compare(1L, REQUEST).status()).isEqualTo("UNAVAILABLE");
        assertThatThrownBy(() -> service.compare(1L, new MenuBoardComparisonRequest(List.of("정식"), false, 1))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(contexts, generator);
        when(contexts.create(1L)).thenReturn(MenuComparisonServiceTest.context(false, 0, "GOAL_REVIEW_REQUIRED"));
        var result = service.compare(1L, REQUEST);
        assertThat(result.status()).isEqualTo("REVIEW_REQUIRED"); assertThat(result.comparedMenuCount()).isZero(); assertThat(result.selections()).isEmpty();
        verifyNoInteractions(generator);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not JSON", "{\"selections\":[]}", "{\"selections\":[],\"selections\":[]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]} {}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"PROTEIN\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M1_NAME\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\",\"reason\":\"MODEL_SECRET 500 kcal\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}],\"menuName\":\"Invented dish\"}",
            "{\"selections\":[{\"optionId\":\"M00\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M20\",\"evidenceIds\":[\"C_GOAL\",\"M20_NAME\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"M0_NAME\",\"M1_NAME\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"C_TODAY\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_FAKE\"],\"focus\":\"MENU_NAME\"}]}",
            "{\"selections\":[{\"optionId\":0,\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}]}"})
    void rejectsForgedOrUnsupportedModelOutputWithoutPublishingIt(String output) throws Exception {
        when(generator.generate(any())).thenReturn(output);
        var response = service.compare(1L, REQUEST);
        assertThat(response.status()).isEqualTo("UNAVAILABLE"); assertThat(response.comparedMenuCount()).isZero(); assertThat(response.selections()).isEmpty();
        assertThat(json.writeValueAsString(response)).doesNotContain("MODEL_SECRET", "Invented dish", "500 kcal");
        verify(generator, times(1)).generate(any());
    }

    @Test void rejectsDuplicateSelectionsAndMoreThanThreeWithoutReducingThemSilently() {
        String selection = "{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_NAME\"],\"focus\":\"MENU_NAME\"}";
        when(generator.generate(any())).thenReturn("{\"selections\":[" + selection + "," + selection + "]}");
        assertThat(service.compare(1L, REQUEST).status()).isEqualTo("UNAVAILABLE");
        when(generator.generate(any())).thenReturn("{\"selections\":[" + String.join(",", java.util.Collections.nCopies(4, selection)) + "]}");
        assertThat(service.compare(1L, new MenuBoardComparisonRequest(List.of("정식", "샐러드", "비빔밥", "파스타"), true, 1)).status()).isEqualTo("UNAVAILABLE");
    }

    @Test void providerFailureDoesNotLeakDetailsRetryOrKeepTheSharedPermit() {
        when(generator.generate(any())).thenThrow(new IllegalStateException("PRIVATE_NAMES_AND_PROVIDER_BODY"));
        var response = service.compare(1L, REQUEST);
        assertThat(response.status()).isEqualTo("UNAVAILABLE"); assertThat(response.toString()).doesNotContain("PRIVATE");
        verify(generator, times(1)).generate(any());
        assertThat(budget.tryAcquire()).isTrue(); assertThat(budget.tryAcquire()).isTrue(); assertThat(budget.tryAcquire()).isFalse();
        budget.release(); budget.release();
    }

    @Test void officialAndBoardComparisonsShareTwoPermitsWithoutBypassingCatalogApproval() {
        OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
        var official = MenuComparisonServiceTest.menu("a", "Approved synthetic meal", "1 portion", "KNOWN", false);
        String ref = OfficialMenuCatalog.comparisonRef(official);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, official));
        var officialService = new MenuComparisonService(catalog, contexts, generator, json, true, budget);
        assertThat(budget.tryAcquire()).isTrue(); assertThat(budget.tryAcquire()).isTrue();
        assertThat(service.compare(1L, REQUEST).status()).isEqualTo("UNAVAILABLE");
        assertThat(officialService.compare(1L, MenuComparisonServiceTest.request(ref)).status()).isEqualTo("UNAVAILABLE");
        verifyNoInteractions(generator); budget.release(); budget.release();
        when(catalog.comparisonEntries(any())).thenReturn(Map.of());
        assertThat(officialService.compare(1L, MenuComparisonServiceTest.request(ref)).status()).isEqualTo("NO_ELIGIBLE_MENUS");
        assertThat(service.compare(1L, REQUEST).status()).isEqualTo("COMPARED"); verify(generator, times(1)).generate(any());
    }
}
