package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.*;
import com.example.myserver.service.places.*;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

/** Real controller/auth/health summary with synthetic H2 records; no external providers or production database. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:menu-board-comparison-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.ai.dining.enabled=true"})
@AutoConfigureMockMvc
@Transactional
@ExtendWith(OutputCaptureExtension.class)
class MenuBoardComparisonHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 4);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String OUTPUT = "{\"selections\":[{\"optionId\":\"M1\",\"evidenceIds\":[\"C_GOAL\",\"M1_NAME\"],\"focus\":\"MENU_NAME\"}]}";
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

    @BeforeEach void fixtures() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        when(generator.generate(any())).thenReturn(OUTPUT);
    }

    @Test void authenticatedMemberOwnershipIsRequiredBeforeAnyProviderOrCatalogAccess() throws Exception {
        Member owner = member(true), other = member(true);
        mvc.perform(post(path(owner)).contentType(MediaType.APPLICATION_JSON).content(input()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(input()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(generator, catalog, places);
    }

    @Test void malformedJsonAndDuplicateUnknownFieldsDoNotExposeSubmittedTextInLogsOrResponses(CapturedOutput output) throws Exception {
        Member owner = member(true);
        for (String input : List.of(
                "{\"menuNames\":[\"MALFORMED_PRIVATE_VALUE@example.invalid\" \"missing comma\"],\"confirmed\":true,\"consentVersion\":1}",
                "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1,\"MALFORMED_PRIVATE_VALUE@example.invalid\":1,\"MALFORMED_PRIVATE_VALUE@example.invalid\":2}")) {
            var response = compare(owner, input).andExpect(status().isBadRequest()).andExpect(header().string("Cache-Control", "no-store")).andReturn();
            assertThat(response.getResponse().getContentAsString()).doesNotContain("MALFORMED_PRIVATE_VALUE", "missing comma");
        }
        assertThat(output.getAll()).doesNotContain("MALFORMED_PRIVATE_VALUE", "missing comma");
        verifyNoInteractions(generator, catalog, places);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"menuNames\":[\"정식\"],\"consentVersion\":1}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":false,\"consentVersion\":1}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":2}",
            "{\"menuNames\":[],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[null],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[123],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":\"true\",\"consentVersion\":1}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":\"1\"}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":false,\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1} {}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1,\"latitude\":37.5}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1,\"restaurantName\":\"SECRET_RESTAURANT\"}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1,\"image\":\"SECRET_IMAGE\"}",
            "{\"menuNames\":[\"정식\"],\"confirmed\":true,\"consentVersion\":1,\"googleRestaurants\":[]}",
            "{\"menuNames\":[\"https://example.com/menu\"],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"private@example.invalid\"],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"010-1234-5678\"],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"Tofu Bowl\",\"ＴＯＦＵ　ＢＯＷＬ\"],\"confirmed\":true,\"consentVersion\":1}",
            "{\"menuNames\":[\"상봉동 105-91\"],\"confirmed\":true,\"consentVersion\":1}"})
    void rejectsInvalidConfirmationConsentFieldsAndSensitiveOrDuplicateNames(String body) throws Exception {
        var result = compare(member(true), body).andExpect(status().isBadRequest()).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("SECRET_RESTAURANT", "SECRET_IMAGE", "private@example.invalid", "010-1234-5678");
        verifyNoInteractions(generator, catalog, places);
    }

    @Test void confirmedNamesWorkWithoutAnyCatalogApprovalAndOnlyProduceIndexedSelections() throws Exception {
        Member owner = member(true);
        FoodRecord food = foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Synthetic private food name",
                decimal("1"), 600, decimal("90"), decimal("15"), decimal("20")));
        exercises.save(new ExerciseRecord(owner, TODAY, "Synthetic private exercise", 30, 9000));
        weights.save(new WeightRecord(owner, TODAY, decimal("71")));
        entities.flush();
        long[] before = counts(); Long ownerId = owner.getId(), foodId = food.getId();

        var result = compare(owner, input()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("COMPARED"))
                .andExpect(jsonPath("$.inputMenuCount").value(2))
                .andExpect(jsonPath("$.comparedMenuCount").value(2))
                .andExpect(jsonPath("$.selections[0].menuIndex").value(1))
                .andExpect(jsonPath("$.selections[0].comparisonBasis").value("MENU_NAME"))
                .andExpect(jsonPath("$.selections[0].reasons[1]").value(org.hamcrest.Matchers.containsString("1800 kcal")))
                .andExpect(jsonPath("$.selections[0].reasons[2]").value(org.hamcrest.Matchers.containsString("사용자가 직접 확인")))
                .andExpect(jsonPath("$.selections[0].limitations[0]").value(org.hamcrest.Matchers.containsString("서버가 검증한 자료는 아니")))
                .andReturn();
        var capture = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(generator, times(1)).generate(capture.capture());
        verifyNoInteractions(catalog, places);
        MenuComparisonInput payload = capture.getValue();
        assertThat(payload.menus()).extracting(MenuComparisonInput.Menu::officialName).containsExactly("닭구이 정식", "Tofu Bowl");
        assertThat(payload.menus()).allSatisfy(menu -> {
            assertThat(menu.comparisonMode()).isEqualTo("NAME_ONLY"); assertThat(menu.portion()).isNull(); assertThat(menu.calories()).isNull();
            assertThat(menu.carbohydrate()).isNull(); assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
        assertThat(payload.savedDailyCalorieGoal()).isEqualTo(1800); assertThat(payload.today().calories()).isEqualTo(600);
        assertThat(payload.today().protein()).isEqualByComparingTo("15");
        assertThat(json.writeValueAsString(payload)).doesNotContain("Synthetic private", "@example.invalid", "memberId", "placeId", "latitude", "longitude",
                "photos", "rating", "sourceUrl", "comparisonRef", "latestWeight", "exerciseMinutes");
        var response = json.readTree(result.getResponse().getContentAsString());
        assertThat(response.properties()).extracting(Map.Entry::getKey).containsExactlyInAnyOrder("status", "inputMenuCount", "comparedMenuCount", "selections");
        assertThat(result.getResponse().getContentAsString()).doesNotContain("닭구이 정식", "Tofu Bowl", "calories", "evidenceIds", "M1_NAME");
        entities.flush(); entities.clear(); assertThat(counts()).containsExactly(before);
        assertThat(members.findById(ownerId).orElseThrow().getDailyCalorieGoal()).isEqualTo(1800);
        FoodRecord unchanged = foods.findById(foodId).orElseThrow();
        assertThat(unchanged.getFoodName()).isEqualTo("Synthetic private food name");
        assertThat(unchanged.getCalories()).isEqualTo(600); assertThat(unchanged.getProtein()).isEqualByComparingTo("15");
    }

    @Test void incompleteProfileDoesNotSubmitNamesToTheProvider() throws Exception {
        compare(member(false), input()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.inputMenuCount").value(2))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.selections").isEmpty());
        verifyNoInteractions(generator, catalog, places);
    }

    @Test void inventedMenuOrNutritionAndProviderErrorsAreNeverShownOrRetried() throws Exception {
        Member owner = member(true);
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M1\",\"evidenceIds\":[\"C_GOAL\",\"M1_NAME\"],\"focus\":\"MENU_NAME\","
                + "\"menuName\":\"Invented menu\",\"calories\":100,\"reason\":\"PRIVATE_MODEL_BODY\"}]}");
        var invalid = compare(owner, input()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.comparedMenuCount").value(0)).andExpect(jsonPath("$.selections").isEmpty()).andReturn();
        when(generator.generate(any())).thenThrow(new IllegalStateException("PRIVATE_PROVIDER_BODY"));
        var failed = compare(owner, input()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.selections").isEmpty()).andReturn();
        assertThat(invalid.getResponse().getContentAsString()).doesNotContain("Invented menu", "PRIVATE_MODEL_BODY", "calories");
        assertThat(failed.getResponse().getContentAsString()).doesNotContain("PRIVATE_PROVIDER_BODY");
        verify(generator, times(2)).generate(any()); verifyNoInteractions(catalog, places);
    }

    @Test void bothComparisonApisShareTheExistingThreeRequestsPerMemberLimit() throws Exception {
        Member owner = member(true);
        Entry entry = new Entry("synthetic-place", "synthetic-approved", "Synthetic approved meal", "1 portion",
                "https://menus.example.com/meal", TODAY, TODAY.plusDays(7), 600, decimal("60"), decimal("45"), decimal("20"));
        String ref = OfficialMenuCatalog.comparisonRef(entry);
        when(catalog.comparisonEntries(any())).thenReturn(Map.of(ref, entry));
        compare(owner, input()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPARED"));
        compare(owner, input()).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPARED"));
        when(generator.generate(any())).thenReturn("{\"selections\":[{\"optionId\":\"M0\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],\"focus\":\"INFORMATION\"}]}");
        mvc.perform(post("/api/members/" + owner.getId() + "/dining/menu-comparisons").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("menuRefs", List.of(ref), "consentVersion", 1))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPARED"));
        compare(owner, input()).andExpect(status().isTooManyRequests());
        verify(generator, times(3)).generate(any()); verify(catalog, times(2)).comparisonEntries(List.of(ref)); verifyNoInteractions(places);
    }

    private ResultActions compare(Member member, String body) throws Exception {
        return mvc.perform(post(path(member)).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(body));
    }
    private String input() throws Exception { return json.writeValueAsString(Map.of("menuNames", List.of("닭구이 정식", "Tofu Bowl"), "confirmed", true, "consentVersion", 1)); }
    private long[] counts() { return new long[] {members.count(), foods.count(), exercises.count(), weights.count(), messages.count(), rewards.count()}; }
    private static String path(Member member) { return "/api/members/" + member.getId() + "/dining/menu-board-comparisons"; }
    private Member member(boolean complete) {
        String email = "board-comparison-" + UUID.randomUUID() + "@example.invalid";
        return members.save(complete ? new Member(email, "fixture", "Synthetic private profile", Gender.MALE, 30,
                decimal("175"), decimal("65"), 1800, ActivityLevel.MODERATE) : new Member(email, "fixture", "Synthetic private profile"));
    }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
