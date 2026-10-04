package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.*;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.MenuComparisonGenerator;
import com.example.myserver.service.places.MenuComparisonInput;
import com.example.myserver.service.places.OfficialMenuCatalog;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Isolated H2 and mocked generator: never calls Google, OpenAI, or a user database. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:menu-comparison-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.ai.dining.enabled=true"})
@AutoConfigureMockMvc
@Transactional
class MenuComparisonHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String VALID_OUTPUT = "{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],\"focus\":\"INFORMATION\"}]}";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired ChatMessageRepository messages;
    @Autowired RewardEventRepository rewards;
    @MockitoBean Clock clock;
    @MockitoBean GooglePlacesClient places;
    @MockitoBean OfficialMenuCatalog catalog;
    @MockitoBean MenuComparisonGenerator generator;
    private Entry entry;
    private String reference;

    @BeforeEach void fixtures() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        entry = new Entry("synthetic-google-place", "synthetic-official-meal", "Synthetic official meal", "1 official portion",
                "https://menus.example.com/meal", TODAY, TODAY.plusDays(7), 600,
                decimal("60"), decimal("45"), decimal("20"));
        reference = OfficialMenuCatalog.comparisonRef(entry);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(reference, entry));
        when(generator.generate(any())).thenReturn(VALID_OUTPUT);
    }

    @Test void comparisonRequiresAuthenticationAndMemberOwnershipBeforeAnyProviderAccess() throws Exception {
        Member owner = member(true), other = member(true);
        mvc.perform(post(path(owner)).contentType(MediaType.APPLICATION_JSON).content(validInput()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(validInput()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(generator, places, catalog);
    }

    @Test void rejectsExtraGoogleHealthFieldsMissingConsentAndInvalidOrEmptyReferences() throws Exception {
        Member owner = member(true);
        for (String input : List.of(
                "{\"menuRefs\":[\"" + reference + "\"],\"consentVersion\":1,\"googleRestaurants\":[{\"placeId\":\"synthetic\"}]}",
                "{\"menuRefs\":[\"" + reference + "\"],\"consentVersion\":1,\"latitude\":37.5}",
                "{\"menuRefs\":[\"" + reference + "\"],\"consentVersion\":1,\"dailyCalorieGoal\":1800}",
                "{\"menuRefs\":[\"" + reference + "\"]}",
                "{\"menuRefs\":[\"" + reference + "\"],\"consentVersion\":0}",
                "{\"menuRefs\":[\"" + reference + "\"],\"consentVersion\":2}",
                "{\"menuRefs\":[],\"consentVersion\":1}",
                "{\"menuRefs\":[null],\"consentVersion\":1}",
                "{\"menuRefs\":[\"not-a-reference\"],\"consentVersion\":1}")) {
            compare(owner, input).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(generator, places, catalog);
    }

    @Test void duplicateReferencesFailBeforeCatalogResolutionOrModelCall() throws Exception {
        compare(member(true), json.writeValueAsString(Map.of("menuRefs", List.of(reference, reference), "consentVersion", 1)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(generator, places, catalog);
    }

    @Test void successfulComparisonUsesOneAllowlistedModelCallAndLeavesLocalRecordsUnchanged() throws Exception {
        Member owner = member(true);
        FoodRecord food = foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Synthetic private food name",
                decimal("1"), 600, decimal("90"), decimal("15"), decimal("20")));
        exercises.save(new ExerciseRecord(owner, TODAY, "Synthetic private exercise", 30, 9000));
        weights.save(new WeightRecord(owner, TODAY, decimal("71")));
        entities.flush();
        long memberCount = members.count(), foodCount = foods.count(), exerciseCount = exercises.count();
        long weightCount = weights.count(), chatCount = messages.count(), rewardCount = rewards.count();
        Long ownerId = owner.getId(), foodId = food.getId();

        var result = compare(owner, validInput()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("COMPARED"))
                .andExpect(jsonPath("$.provider").value("OPENAI"))
                .andExpect(jsonPath("$.inputMenuCount").value(1))
                .andExpect(jsonPath("$.comparedMenuCount").value(1))
                .andExpect(jsonPath("$.rankings[0].comparisonRef").value(reference))
                .andExpect(jsonPath("$.rankings[0].comparisonBasis").value("NUTRITION"))
                .andExpect(jsonPath("$.rankings[0].reasons[1]").value(org.hamcrest.Matchers.containsString("1800 kcal")))
                .andExpect(jsonPath("$.rankings[0].reasons[2]").value(org.hamcrest.Matchers.containsString("1 official portion")))
                .andReturn();
        var input = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(generator, times(1)).generate(input.capture());
        verifyNoInteractions(places);
        verify(catalog, times(2)).comparisonEntries(List.of(reference));
        assertThat(input.getValue().savedDailyCalorieGoal()).isEqualTo(1800);
        assertThat(input.getValue().today().foodRecorded()).isTrue();
        assertThat(input.getValue().today().calories()).isEqualTo(600);
        assertThat(input.getValue().today().protein()).isEqualByComparingTo("15");
        assertThat(input.getValue().menus()).singleElement().satisfies(menu -> {
            assertThat(menu.optionId()).isEqualTo("M0"); assertThat(menu.officialName()).isEqualTo("Synthetic official meal");
            assertThat(menu.calories()).isEqualByComparingTo("600");
            assertThat(menu.comparisonMode()).isEqualTo("NUTRITION_AVAILABLE");
        });
        assertThat(json.writeValueAsString(input.getValue())).doesNotContain("synthetic-google-place", "menus.example.com",
                reference, "Synthetic private", "@example.invalid", "\"memberId\"", "\"placeId\"", "\"latitude\"",
                "\"longitude\"", "\"address\"", "\"rating\"", "\"userRatingCount\"", "\"photos\"", "\"latestWeight\"", "\"exerciseMinutes\"");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("selections", "evidenceIds", "M0_PORTION");
        entities.flush(); entities.clear();
        assertThat(members.count()).isEqualTo(memberCount); assertThat(foods.count()).isEqualTo(foodCount);
        assertThat(exercises.count()).isEqualTo(exerciseCount); assertThat(weights.count()).isEqualTo(weightCount);
        assertThat(messages.count()).isEqualTo(chatCount); assertThat(rewards.count()).isEqualTo(rewardCount);
        assertThat(members.findById(ownerId).orElseThrow().getDailyCalorieGoal()).isEqualTo(1800);
        FoodRecord unchanged = foods.findById(foodId).orElseThrow();
        assertThat(unchanged.getCalories()).isEqualTo(600); assertThat(unchanged.getProtein()).isEqualByComparingTo("15");
        assertThat(unchanged.getFoodName()).isEqualTo("Synthetic private food name");
    }

    @Test void confirmedMenuNameWithoutPortionOrNutritionCanBeComparedWithoutInventingNumbers() throws Exception {
        Member owner = member(true);
        useNameOnlyMenu(null, null, null, null);
        when(generator.generate(any())).thenReturn(modelSelection("MENU_NAME", List.of("C_GOAL", "M0_NAME")));
        long memberCount = members.count(), foodCount = foods.count(), exerciseCount = exercises.count();
        long weightCount = weights.count(), chatCount = messages.count(), rewardCount = rewards.count();

        var result = compare(owner, validInput()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("COMPARED"))
                .andExpect(jsonPath("$.inputMenuCount").value(1))
                .andExpect(jsonPath("$.comparedMenuCount").value(1))
                .andExpect(jsonPath("$.rankings[0].comparisonRef").value(reference))
                .andExpect(jsonPath("$.rankings[0].comparisonBasis").value("MENU_NAME"))
                .andExpect(jsonPath("$.rankings[0].reasons[2]").value(org.hamcrest.Matchers.containsString(entry.name())))
                .andExpect(jsonPath("$.rankings[0].limitations[1]").value(org.hamcrest.Matchers.containsString("메뉴명 기준")))
                .andReturn();
        var input = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(generator, times(1)).generate(input.capture());
        verify(catalog, times(2)).comparisonEntries(List.of(reference));
        verifyNoInteractions(places);
        assertThat(input.getValue().menus()).singleElement().satisfies(menu -> {
            assertThat(menu.officialName()).isEqualTo(entry.name());
            assertThat(menu.comparisonMode()).isEqualTo("NAME_ONLY");
            assertThat(menu.portion()).isNull(); assertThat(menu.calories()).isNull();
            assertThat(menu.carbohydrate()).isNull(); assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
        assertThat(input.getValue().evidence()).extracting(MenuComparisonInput.Evidence::id)
                .contains("C_GOAL", "M0_NAME").doesNotContain("M0_PORTION", "M0_CALORIES", "M0_PROTEIN", "M0_MACROS", "M0_WITH_TODAY");
        assertThat(json.writeValueAsString(input.getValue())).doesNotContain("synthetic-google-place", "menus.example.com",
                reference, "\"placeId\"", "\"latitude\"", "\"longitude\"", "\"rating\"", "\"photos\"");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("selections", "evidenceIds", "M0_NAME");
        entities.flush(); entities.clear();
        assertThat(members.count()).isEqualTo(memberCount); assertThat(foods.count()).isEqualTo(foodCount);
        assertThat(exercises.count()).isEqualTo(exerciseCount); assertThat(weights.count()).isEqualTo(weightCount);
        assertThat(messages.count()).isEqualTo(chatCount); assertThat(rewards.count()).isEqualTo(rewardCount);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INFORMATION", "CALORIES", "PROTEIN", "COMPOSITION"})
    void nameOnlyMenuCannotBePublishedUnderAnyQuantitativeFocus(String focus) throws Exception {
        Member owner = member(true);
        useNameOnlyMenu(null, null, null, null);
        // Each case has an isolated member/Mockito fixture and keeps the real per-member limiter intact.
        // Valid personal/name evidence cannot make an unsupported quantitative focus trustworthy.
        when(generator.generate(any())).thenReturn(modelSelection(focus, List.of("C_GOAL", "M0_NAME")));
        compare(owner, validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.rankings").isEmpty());
        verify(generator, times(1)).generate(any()); verifyNoInteractions(places);
    }

    @Test void unknownPortionWithReportedNutritionStillSendsOnlyMenuNameFacts() throws Exception {
        useNameOnlyMenu(decimal("600"), decimal("60"), decimal("45"), decimal("20"));
        when(generator.generate(any())).thenReturn(modelSelection("MENU_NAME", List.of("C_TODAY", "M0_NAME")));
        compare(member(true), validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPARED"))
                .andExpect(jsonPath("$.rankings[0].comparisonBasis").value("MENU_NAME"));
        var input = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(generator, times(1)).generate(input.capture());
        assertThat(input.getValue().menus()).singleElement().satisfies(menu -> {
            assertThat(menu.comparisonMode()).isEqualTo("NAME_ONLY");
            assertThat(menu.calories()).isNull(); assertThat(menu.carbohydrate()).isNull();
            assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
        assertThat(input.getValue().evidence()).extracting(MenuComparisonInput.Evidence::id)
                .doesNotContain("M0_PORTION", "M0_CALORIES", "M0_PROTEIN", "M0_MACROS", "M0_WITH_TODAY");
        verifyNoInteractions(places);
    }

    @Test void nameOnlyComparisonDoesNotBypassPreviewOrUnapprovedSourceResolution() throws Exception {
        Member owner = member(true);
        useNameOnlyMenu(null, null, null, null);
        Entry preview = new Entry(entry.placeId(), entry.menuId(), entry.name(), entry.portion(), entry.sourceUrl(),
                entry.checkedAt(), entry.expiresAt(), entry.calories(), entry.carbohydrate(), entry.protein(), entry.fat(),
                entry.portionStatus(), entry.nutritionSourceUrl(), true);
        assertThat(OfficialMenuCatalog.comparisonRef(preview)).isNull();
        // Adversarially returning a preview for an otherwise valid ref must still be rejected by the service.
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(reference, preview));
        compare(owner, validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_ELIGIBLE_MENUS"))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.rankings").isEmpty());
        // The catalog omits an unapproved source; a menu-name fallback must not replace it or call a provider.
        when(catalog.comparisonEntries(any())).thenReturn(Map.of());
        compare(owner, validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_ELIGIBLE_MENUS"))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.rankings").isEmpty());
        verifyNoInteractions(generator, places);
    }

    @Test void missingOrExpiredReferenceDoesNotCallModelOrReplaceWithDifferentMenu() throws Exception {
        when(catalog.comparisonEntries(any())).thenReturn(Map.of());
        compare(member(true), validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_ELIGIBLE_MENUS"))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.rankings").isEmpty());
        verifyNoInteractions(generator, places);
    }

    @Test void incompleteProfileRequiresReviewWithoutModelCall() throws Exception {
        compare(member(false), validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.rankings").isEmpty());
        verifyNoInteractions(generator, places);
    }

    @Test void modelFailureReturnsHonestUnavailableWithoutLeakingProviderDetailsOrRetrying() throws Exception {
        when(generator.generate(any())).thenThrow(new IllegalStateException("Synthetic provider secret body"));
        var response = compare(member(true), validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.rankings").isEmpty()).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("Synthetic provider secret body");
        verify(generator, times(1)).generate(any()); verifyNoInteractions(places);
    }

    @Test void unverifiedModelFieldsCannotBeShownAsNamesNutritionOrRecommendationText() throws Exception {
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],"
                + "\"focus\":\"INFORMATION\",\"reason\":\"Invented model recommendation\",\"calories\":1}]}");
        var response = compare(member(true), validInput()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.rankings").isEmpty()).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("Invented model recommendation");
        verify(generator, times(1)).generate(any()); verifyNoInteractions(places);
    }

    private ResultActions compare(Member owner, String input) throws Exception {
        return mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(input));
    }
    private String validInput() throws Exception { return json.writeValueAsString(Map.of("menuRefs", List.of(reference), "consentVersion", 1)); }
    private void useNameOnlyMenu(BigDecimal calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {
        entry = new Entry("synthetic-google-place", "synthetic-confirmed-name-only", "검수용 닭고기 채소 메뉴", null,
                "https://menus.example.com/name-only", TODAY, TODAY.plusDays(7), calories,
                carbohydrate, protein, fat, "UNKNOWN", null, false);
        reference = OfficialMenuCatalog.comparisonRef(entry);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(reference, entry));
    }
    private String modelSelection(String focus, List<String> evidenceIds) throws Exception {
        return json.writeValueAsString(Map.of("selections", List.of(Map.of("optionId", "M0", "evidenceIds", evidenceIds, "focus", focus))));
    }
    private static String path(Member owner) { return "/api/members/" + owner.getId() + "/dining/menu-comparisons"; }
    private Member member(boolean complete) {
        String email = "menu-comparison-" + UUID.randomUUID() + "@example.invalid";
        return members.save(complete ? new Member(email, "fixture", "Synthetic private profile", Gender.MALE, 30,
                decimal("175"), decimal("65"), 1800, ActivityLevel.MODERATE)
                : new Member(email, "fixture", "Synthetic private profile"));
    }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
