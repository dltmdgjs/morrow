package com.example.myserver;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.gamification.RewardEvent;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RewardEventRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.MealGuidanceGenerator;
import com.example.myserver.service.places.MealGuidanceInput;
import com.example.myserver.service.places.MenuComparisonGenerator;
import com.example.myserver.service.places.MenuComparisonInput;
import com.example.myserver.service.places.OfficialMenuCatalog;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP/controller/context/ranker path; isolated H2 records and both external AI/provider adapters mocked. */
@SpringBootTest(properties = {"app.ai.dining-guidance.enabled=true", "app.ai.dining-record-menu.enabled=true"})
@AutoConfigureMockMvc
@Transactional
class RecordMenuPersonalizationHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String SALAD_PLACE = "google-place-private-salad";
    private static final String BOWL_PLACE = "google-place-private-bowl";
    private static final String ORDINARY_PLACE = "google-place-private-ordinary";
    private static final String SALAD_NAME = "치킨 플레이트 샐러드";
    private static final String BOWL_NAME = "소고기 덮밥";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired RewardEventRepository rewards;
    @Autowired EntityManager entities;
    @MockitoBean Clock clock;
    @MockitoBean GooglePlacesClient google;
    @MockitoBean OfficialMenuCatalog catalog;
    @MockitoBean MealGuidanceGenerator guidanceGenerator;
    @MockitoBean MenuComparisonGenerator menuGenerator;

    @BeforeEach void fixtures() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        var candidates = new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                place(SALAD_PLACE, "Google provider-only salad name", 20),
                place(BOWL_PLACE, "Google provider-only bowl name", 900),
                place(ORDINARY_PLACE, "Google provider-only ordinary name", 1000)));
        when(google.searchRecommendationCandidates(any())).thenReturn(candidates);
        var salad = menu(SALAD_PLACE, "verified-salad", SALAD_NAME);
        var bowl = menu(BOWL_PLACE, "verified-bowl", BOWL_NAME);
        when(catalog.find(SALAD_PLACE)).thenReturn(List.of(salad));
        when(catalog.find(BOWL_PLACE)).thenReturn(List.of(bowl));
        when(catalog.find(ORDINARY_PLACE)).thenReturn(List.of());
        doAnswer(call -> {
            List<String> refs = call.getArgument(0);
            var result = new LinkedHashMap<String, Entry>();
            for (var entry : List.of(salad, bowl)) {
                String ref = OfficialMenuCatalog.comparisonRef(entry);
                if (refs.contains(ref)) result.put(ref, entry);
            }
            return result;
        }).when(catalog).comparisonEntries(any());
        when(guidanceGenerator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\"]}]}");
        doAnswer(call -> {
            MenuComparisonInput input = call.getArgument(0);
            boolean active = input.savedDailyCalorieGoal() == 2400 && input.recordContext().exerciseRecords().stream()
                    .anyMatch(exercise -> exercise.daysAgo() == 0 && "러닝".equals(exercise.exerciseName()) && exercise.durationMinutes() == 45);
            var option = input.menus().stream().filter(value -> (active ? BOWL_NAME : SALAD_NAME).equals(value.officialName())).findFirst().orElseThrow();
            String focus = active ? "EXERCISE_MEAL" : "MENU_VARIETY";
            String evidence = active ? "C_EXERCISES" : "C_FOODS";
            return "{\"selections\":[{\"optionId\":\"" + option.optionId() + "\",\"evidenceIds\":[\""
                    + option.optionId() + "_NAME\",\"" + evidence + "\",\"C_GOAL\"],\"focus\":\"" + focus + "\"}]}";
        }).when(menuGenerator).generate(any());
    }

    @Test void v2EndpointUsesGoalsActualFoodsAndExercisesToChangeMenuChoiceCardOrderAndReasons() throws Exception {
        Member ordinary = fixtureAccount(1800, "볶음밥", false);
        Member active = fixtureAccount(2400, "계란", true);
        var before = snapshot();
        JsonNode ordinaryResult = search(ordinary, 2);
        JsonNode activeResult = search(active, 2);

        assertThat(ordinaryResult.path("ranking").asText()).isEqualTo("PERSONALIZED_MENU_CHOICES");
        assertThat(activeResult.path("ranking").asText()).isEqualTo("PERSONALIZED_MENU_CHOICES");
        assertThat(ordinaryResult.path("restaurants").get(0).path("placeId").asText()).isEqualTo(SALAD_PLACE);
        assertThat(activeResult.path("restaurants").get(0).path("placeId").asText()).isEqualTo(BOWL_PLACE);
        assertThat(ordinaryResult.path("restaurants").get(0).path("recommendedMenus").get(0).path("name").asText()).isEqualTo(SALAD_NAME);
        assertThat(activeResult.path("restaurants").get(0).path("recommendedMenus").get(0).path("name").asText()).isEqualTo(BOWL_NAME);
        assertThat(ordinaryResult.path("restaurants").get(0).path("recommendationReasons").toString()).contains("볶음밥", "1800");
        assertThat(activeResult.path("restaurants").get(0).path("recommendationReasons").toString()).contains("러닝 45분", "2400");
        assertThat(activeResult.path("restaurants").get(0).path("recommendationBasis").asText()).isEqualTo("RECORD_MENU_GUIDANCE");
        assertThat(activeResult.path("menuPersonalization").path("status").asText()).isEqualTo("COMPARED");
        assertThat(activeResult.path("policy").path("comparedMenuRestaurantCount").asInt()).isEqualTo(1);

        var menuInputs = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(menuGenerator, times(2)).generate(menuInputs.capture());
        var low = menuInputs.getAllValues().get(0);
        var workout = menuInputs.getAllValues().get(1);
        assertThat(low.savedDailyCalorieGoal()).isEqualTo(1800);
        assertThat(low.recordContext().foodRecords()).singleElement().satisfies(food -> {
            assertThat(food.foodName()).isEqualTo("볶음밥");
            assertThat(food.mealType()).isEqualTo("LUNCH");
            assertThat(food.daysAgo()).isZero();
        });
        assertThat(low.recordContext().targets().proteinGrams()).isEqualByComparingTo("90.0");
        assertThat(workout.recordContext().exerciseRecords()).singleElement().satisfies(exercise -> {
            assertThat(exercise.exerciseName()).isEqualTo("러닝");
            assertThat(exercise.durationMinutes()).isEqualTo(45);
            assertThat(exercise.caloriesBurned()).isEqualTo(455);
            assertThat(exercise.category()).isNull();
        });
        assertThat(workout.recordContext().targets().calories()).isEqualTo(2400); // Not goal + burned calories.
        assertThat(workout.weightGoalDirection()).isEqualTo("LOSE");
        var guidanceInputs = ArgumentCaptor.forClass(MealGuidanceInput.class);
        verify(guidanceGenerator, times(2)).generate(guidanceInputs.capture());
        assertThat(guidanceInputs.getAllValues()).allMatch(input -> input.recordContext() != null);
        for (var input : menuInputs.getAllValues()) assertPrivateOwnedPayload(json.valueToTree(input), ordinary, active);
        for (var input : guidanceInputs.getAllValues()) assertPrivateOwnedPayload(json.valueToTree(input), ordinary, active);
        var locations = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(google, times(2)).searchRecommendationCandidates(locations.capture());
        assertThat(locations.getAllValues()).allSatisfy(location -> {
            assertThat(location.mealGuidanceConsentVersion()).isNull();
            assertThat(json.valueToTree(location).size()).isEqualTo(4);
            assertThat(location.effectiveRadius()).isEqualTo(1500);
        });
        verify(google, never()).searchRelatedRecommendationCandidates(any(), any());
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void approvedNameOnlyMenusRemainEligibleButNeverAcquireMadeUpNutritionOrPortions() throws Exception {
        Member owner = fixtureAccount(1800, "볶음밥", false);
        var before = snapshot();
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(request(2)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.menuPersonalization.status").value("COMPARED"))
                .andExpect(jsonPath("$.menuPersonalization.rankings[0].comparisonBasis").value("MENU_NAME"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].name").value(SALAD_NAME))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].nutritionStatus").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].portionStatus").value("UNKNOWN"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].portion").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].calories").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].carbohydrate").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].protein").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].fat").doesNotExist());
        var captured = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(menuGenerator).generate(captured.capture());
        assertThat(captured.getValue().menus()).hasSize(2).allSatisfy(menu -> {
            assertThat(menu.comparisonMode()).isEqualTo("NAME_ONLY");
            assertThat(menu.portion()).isNull(); assertThat(menu.calories()).isNull();
            assertThat(menu.carbohydrate()).isNull(); assertThat(menu.protein()).isNull(); assertThat(menu.fat()).isNull();
        });
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void previousDayOwnedRecordsReachBothPromptsAndChangeValidatedMenuChoiceWithoutChangingTodaysGoalOrRecords() throws Exception {
        Member saladYesterday = fixtureAccount(2000, "계란", false);
        Member bowlYesterday = fixtureAccount(2000, "계란", false);
        foods.save(new FoodRecord(saladYesterday, TODAY.minusDays(1), MealType.DINNER, SALAD_NAME,
                new BigDecimal("150"), 500, new BigDecimal("60"), new BigDecimal("25"), new BigDecimal("15")));
        foods.save(new FoodRecord(bowlYesterday, TODAY.minusDays(1), MealType.DINNER, BOWL_NAME,
                new BigDecimal("150"), 500, new BigDecimal("60"), new BigDecimal("25"), new BigDecimal("15")));
        for (Member owner : List.of(saladYesterday, bowlYesterday))
            exercises.save(new ExerciseRecord(owner, TODAY.minusDays(1), "어제 실내 자전거", 25, 180));
        doAnswer(call -> {
            MenuComparisonInput input = call.getArgument(0);
            // This mocked selector tests the real validation/ranking contract, not external AI quality.
            var choices = input.rationaleChoices().stream()
                    .filter(choice -> "PREVIOUS_DAY_VARIETY".equals(choice.type())).toList();
            assertThat(choices).hasSize(1);
            var choice = choices.get(0);
            var selection = json.createObjectNode().put("optionId", choice.optionId())
                    .put("rationaleId", choice.rationaleId()).put("focus", "MENU_NAME");
            selection.set("evidenceIds", json.valueToTree(choice.requiredEvidenceIds()));
            return json.createObjectNode().set("selections", json.createArrayNode().add(selection)).toString();
        }).when(menuGenerator).generate(any());
        var before = snapshot();

        JsonNode afterSalad = search(saladYesterday, 2);
        JsonNode afterBowl = search(bowlYesterday, 2);
        for (JsonNode result : List.of(afterSalad, afterBowl)) {
            assertThat(result.path("ranking").asText()).isEqualTo("PERSONALIZED_MENU_CHOICES");
            assertThat(result.path("menuPersonalization").path("status").asText()).isEqualTo("COMPARED");
            var ranking = result.path("menuPersonalization").path("rankings").get(0);
            assertThat(ranking.path("explanation").path("type").asText()).isEqualTo("PREVIOUS_DAY_VARIETY");
            assertThat(ranking.path("explanation").path("summary").asText()).contains("어제");
            assertThat(result.path("restaurants").get(0).path("recommendationReasons").get(0).asText())
                    .isEqualTo(ranking.path("explanation").path("summary").asText());
        }
        assertThat(afterSalad.path("restaurants").get(0).path("placeId").asText()).isEqualTo(BOWL_PLACE);
        assertThat(afterBowl.path("restaurants").get(0).path("placeId").asText()).isEqualTo(SALAD_PLACE);
        assertThat(afterSalad.path("restaurants").get(0).path("recommendedMenus").get(0).path("name").asText()).isEqualTo(BOWL_NAME);
        assertThat(afterBowl.path("restaurants").get(0).path("recommendedMenus").get(0).path("name").asText()).isEqualTo(SALAD_NAME);

        var menuInputs = ArgumentCaptor.forClass(MenuComparisonInput.class);
        var guidanceInputs = ArgumentCaptor.forClass(MealGuidanceInput.class);
        verify(menuGenerator, times(2)).generate(menuInputs.capture());
        verify(guidanceGenerator, times(2)).generate(guidanceInputs.capture());
        assertThat(menuInputs.getAllValues().get(0).today()).isEqualTo(menuInputs.getAllValues().get(1).today());
        assertThat(menuInputs.getAllValues().get(0).recent()).isEqualTo(menuInputs.getAllValues().get(1).recent());
        assertThat(menuInputs.getAllValues()).allSatisfy(input -> {
            assertThat(input.savedDailyCalorieGoal()).isEqualTo(2000);
            assertThat(input.today().calories()).isEqualTo(600); // Yesterday's 500 kcal is not added to today.
            assertThat(input.recordContext().previousDay().calories()).isEqualTo(500);
            assertThat(input.evidence()).anyMatch(evidence -> "C_PREVIOUS_DAY".equals(evidence.id())
                    && evidence.text().contains("어제 실내 자전거") && evidence.text().contains("25") && evidence.text().contains("180"));
            assertPrivateOwnedPayload(json.valueToTree(input), saladYesterday, bowlYesterday);
        });
        assertThat(guidanceInputs.getAllValues()).allSatisfy(input -> {
            assertThat(input.savedDailyCalorieGoal()).isEqualTo(2000);
            var previous = input.recordContext().previousDay();
            assertThat(previous.foodRecorded()).isTrue();
            assertThat(previous.foodRecords()).singleElement().satisfies(food -> assertThat(food.daysAgo()).isEqualTo(1));
            assertThat(previous.exerciseMinutes()).isEqualTo(25);
            assertThat(previous.caloriesBurned()).isEqualTo(180);
            assertThat(previous.exerciseRecords()).singleElement().satisfies(exercise -> {
                assertThat(exercise.daysAgo()).isEqualTo(1);
                assertThat(exercise.exerciseName()).isEqualTo("어제 실내 자전거");
                assertThat(exercise.durationMinutes()).isEqualTo(25);
                assertThat(exercise.caloriesBurned()).isEqualTo(180);
            });
            assertThat(input.evidence()).anyMatch(evidence -> "PREVIOUS_DAY".equals(evidence.id())
                    && evidence.description().contains("어제 실내 자전거"));
            assertPrivateOwnedPayload(json.valueToTree(input), saladYesterday, bowlYesterday);
        });
        assertThat(menuInputs.getAllValues().get(0).recordContext().previousDay().foodRecords().get(0).foodName()).isEqualTo(SALAD_NAME);
        assertThat(menuInputs.getAllValues().get(1).recordContext().previousDay().foodRecords().get(0).foodName()).isEqualTo(BOWL_NAME);
        assertThat(guidanceInputs.getAllValues().get(0).recordContext().previousDay().foodRecords().get(0).foodName()).isEqualTo(SALAD_NAME);
        assertThat(guidanceInputs.getAllValues().get(1).recordContext().previousDay().foodRecords().get(0).foodName()).isEqualTo(BOWL_NAME);
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void oneExistingMenuScopeReusesSecondSearchForCulinaryCoverageThenSelectsWithActualOwnedRecords() throws Exception {
        when(google.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse(
                "GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                place(SALAD_PLACE, "Google provider-only salad name", 20),
                place(ORDINARY_PLACE, "Google provider-only ordinary name", 100),
                place("google-provider-only-extra", "Google provider-only extra", 200))));
        var coverage = new NearbyRestaurantsResponse.Restaurant(BOWL_PLACE, "Google provider-only bowl name",
                "Google provider-only address", 37.512345, 127.123456, 900,
                "https://maps.google.com/", List.of(), List.of("fast_food_restaurant"), 4.5, 300, List.of());
        when(google.searchMenuCoverageCandidates(any())).thenReturn(new NearbyRestaurantsResponse(
                "GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(coverage)));
        Member owner = fixtureAccount(2400, "계란", true);
        var before = snapshot();
        JsonNode response = search(owner, 2);
        assertThat(response.path("ranking").asText()).isEqualTo("PERSONALIZED_MENU_CHOICES");
        assertThat(response.path("restaurants")).hasSize(4);
        var selected = response.path("restaurants").get(0);
        assertThat(selected.path("placeId").asText()).isEqualTo(BOWL_PLACE);
        assertThat(selected.path("types").toString()).contains("fast_food_restaurant");
        assertThat(selected.path("recommendationBasis").asText()).isEqualTo("RECORD_MENU_GUIDANCE");
        assertThat(selected.path("recommendedMenus").get(0).path("name").asText()).isEqualTo(BOWL_NAME);
        assertThat(selected.path("recommendationReasons").toString()).contains("러닝 45분", "2400");
        var inputs = ArgumentCaptor.forClass(MenuComparisonInput.class);
        verify(menuGenerator).generate(inputs.capture());
        assertPrivateOwnedPayload(json.valueToTree(inputs.getValue()), owner);
        var locations = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(google).searchRecommendationCandidates(locations.capture());
        verify(google).searchMenuCoverageCandidates(locations.capture());
        assertThat(locations.getAllValues()).allSatisfy(location -> {
            assertThat(location.latitude()).isEqualByComparingTo("37.512345");
            assertThat(location.longitude()).isEqualByComparingTo("127.123456");
            assertThat(location.effectiveRadius()).isEqualTo(1500);
            assertThat(location.mealGuidanceConsentVersion()).isNull();
        });
        verifyNoMoreInteractions(google);
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void legacyV1ConsentNeverSendsDetailedNamesOrStartsAutomaticMenuSelection() throws Exception {
        Member owner = fixtureAccount(2400, "민감 식사명", true);
        var before = snapshot();
        JsonNode result = search(owner, 1);
        assertThat(result.path("mealGuidance").path("status").asText()).isEqualTo("READY");
        assertThat(result.path("ranking").asText()).isEqualTo("MEAL_GUIDANCE_TYPES");
        assertThat(result.has("menuPersonalization")).isFalse();
        var captured = ArgumentCaptor.forClass(MealGuidanceInput.class);
        verify(guidanceGenerator).generate(captured.capture());
        assertThat(captured.getValue().recordContext()).isNull();
        assertThat(json.writeValueAsString(captured.getValue())).doesNotContain("민감 식사명", "러닝", "foodRecords", "exerciseRecords");
        verifyNoInteractions(menuGenerator);
        assertThat(snapshot()).isEqualTo(before);
    }

    @Test void missingAndUnsupportedConsentKeepNormalSearchAndNeverContactEitherAiGenerator() throws Exception {
        Member owner = fixtureAccount(1800, "민감 식사명", false);
        var before = snapshot();
        for (Integer consent : new Integer[]{null, 0, 3}) {
            JsonNode result = search(owner, consent);
            assertThat(result.path("mealGuidance").path("status").asText()).isEqualTo("NOT_CONSENTED");
            assertThat(result.path("ranking").asText()).isEqualTo("POPULARITY");
            assertThat(result.has("menuPersonalization")).isFalse();
            assertThat(result.path("restaurants").get(0).path("placeId").asText()).isEqualTo(SALAD_PLACE);
        }
        verifyNoInteractions(guidanceGenerator, menuGenerator);
        assertThat(snapshot()).isEqualTo(before);
    }

    private Member fixtureAccount(int calories, String foodName, boolean workout) {
        Member owner = members.save(new Member("record-menu-" + UUID.randomUUID() + "@example.invalid", "fixture-password", "Private synthetic member",
                Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), calories, ActivityLevel.MODERATE));
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, foodName, new BigDecimal("150"), 600,
                new BigDecimal("70"), new BigDecimal("20"), new BigDecimal("15")));
        if (workout) exercises.save(new ExerciseRecord(owner, TODAY, "러닝", 45, 455));
        weights.save(new WeightRecord(owner, TODAY, new BigDecimal("70")));
        var conversation = conversations.save(ChatConversation.room(owner, "기존 합성 대화", TODAY.atTime(10, 0)));
        messages.save(ChatMessage.user(conversation, "기존 합성 메시지", TODAY.atTime(10, 0)));
        rewards.save(new RewardEvent(owner, RewardType.FOOD_RECORDED, TODAY, 10, clock.instant()));
        return owner;
    }

    private JsonNode search(Member owner, Integer consent) throws Exception {
        var result = mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(request(consent)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store")).andReturn();
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
    private static String path(Member owner) { return "/api/members/" + owner.getId() + "/nearby-restaurants/recommendations"; }
    private static String request(Integer consent) {
        return "{\"latitude\":37.512345,\"longitude\":127.123456,\"radiusMeters\":1500,\"maxResults\":8"
                + (consent == null ? "" : ",\"mealGuidanceConsentVersion\":" + consent) + "}";
    }
    private static Entry menu(String place, String id, String name) {
        return new Entry(place, id, name, null, "https://menus.example.invalid/menu", TODAY.minusDays(1), TODAY.plusDays(20),
                null, null, null, null, "UNKNOWN", null);
    }
    private static NearbyRestaurantsResponse.Restaurant place(String id, String name, int distance) {
        return new NearbyRestaurantsResponse.Restaurant(id, name, "Google provider-only address", 37.512345, 127.123456, distance,
                "https://maps.google.com/", List.of(), List.of("korean_restaurant"), 4.5, 300, List.of());
    }

    private void assertPrivateOwnedPayload(JsonNode payload, Member... owners) {
        Set<String> fields = new HashSet<>(); collectFieldNames(payload, fields);
        assertThat(fields).doesNotContain("memberId", "email", "password", "name", "latitude", "longitude", "radiusMeters", "placeId",
                "googleMapsUri", "attributions", "rating", "userRatingCount", "photos", "reviews", "asOfDate", "startDate", "endDate", "latestWeight", "goalWeight");
        String encoded = payload.toString();
        for (var owner : owners) assertThat(encoded).doesNotContain(owner.getEmail(), owner.getName(), "fixture-password");
        assertThat(encoded).doesNotContain(SALAD_PLACE, BOWL_PLACE, ORDINARY_PLACE, "Google provider-only", "37.512345", "127.123456", "maps.google.com");
        assertThat(payload.path("recordContext").path("targets").path("basis").asText()).isEqualTo("SAVED_CALORIE_GOAL_PLAN");
    }
    private static void collectFieldNames(JsonNode value, Set<String> fields) {
        if (value.isObject()) value.fields().forEachRemaining(field -> { fields.add(field.getKey()); collectFieldNames(field.getValue(), fields); });
        else if (value.isArray()) value.forEach(child -> collectFieldNames(child, fields));
    }

    private StoredSnapshot snapshot() {
        entities.flush(); entities.clear();
        List<String> memberRows = members.findAll().stream().sorted(Comparator.comparing(Member::getId))
                .map(member -> member.getId() + "|" + member.getEmail() + "|" + member.getName() + "|" + member.getDailyCalorieGoal()
                        + "|" + member.getGoalWeight() + "|" + member.isProfileCompleted()).toList();
        List<String> foodRows = foods.findAll().stream().sorted(Comparator.comparing(FoodRecord::getId))
                .map(food -> food.getId() + "|" + food.getMember().getId() + "|" + food.getDate() + "|" + food.getMealType() + "|" + food.getFoodName()
                        + "|" + food.getAmount() + "|" + food.getCalories() + "|" + food.getCarbohydrate() + "|" + food.getProtein() + "|" + food.getFat()).toList();
        List<String> exerciseRows = exercises.findAll().stream().sorted(Comparator.comparing(ExerciseRecord::getId))
                .map(exercise -> exercise.getId() + "|" + exercise.getMember().getId() + "|" + exercise.getDate() + "|" + exercise.getExerciseName()
                        + "|" + exercise.getDuration() + "|" + exercise.getCaloriesBurned() + "|" + exercise.getMetSnapshot() + "|" + exercise.getBodyWeightUsed()).toList();
        List<String> weightRows = weights.findAll().stream().sorted(Comparator.comparing(WeightRecord::getId))
                .map(weight -> weight.getId() + "|" + weight.getMember().getId() + "|" + weight.getDate() + "|" + weight.getWeight()).toList();
        List<String> messageRows = messages.findAll().stream().sorted(Comparator.comparing(ChatMessage::getId))
                .map(message -> message.getId() + "|" + message.getConversation().getId() + "|" + message.getRole() + "|" + message.getContent()
                        + "|" + message.getCreatedAt() + "|" + message.getPresentationJson() + "|" + message.getResponseStatus()).toList();
        List<String> rewardRows = rewards.findAll().stream().sorted(Comparator.comparing(RewardEvent::getId))
                .map(reward -> reward.getId() + "|" + reward.getRewardType() + "|" + reward.getRewardDate() + "|" + reward.getXp()).toList();
        return new StoredSnapshot(List.of(members.count(), foods.count(), exercises.count(), weights.count(), messages.count(), rewards.count()),
                memberRows, foodRows, exerciseRows, weightRows, messageRows, rewardRows);
    }
    private record StoredSnapshot(List<Long> counts, List<String> members, List<String> foods, List<String> exercises,
                                  List<String> weights, List<String> messages, List<String> rewards) {}
}
