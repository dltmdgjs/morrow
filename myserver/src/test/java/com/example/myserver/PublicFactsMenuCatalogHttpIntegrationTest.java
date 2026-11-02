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
import com.example.myserver.dto.places.MenuComparisonRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.*;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.MealGuidanceGenerator;
import com.example.myserver.service.places.MenuComparisonGenerator;
import com.example.myserver.service.places.MenuComparisonInput;
import com.example.myserver.service.places.OfficialMenuCatalog;
import com.example.myserver.service.places.ReviewedMenuCatalogReader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real synthetic file -> catalog -> controllers/context/ranker, isolated H2, Google and both models mocked. */
@SpringBootTest(properties = {
        "app.dining.official-menu-catalog.catalog-path=dining/example-public-facts-catalog.json",
        "app.ai.dining-guidance.enabled=true", "app.ai.dining-record-menu.enabled=true", "app.ai.dining.enabled=true"})
@AutoConfigureMockMvc
@Import(PublicFactsMenuCatalogHttpIntegrationTest.FixedClock.class)
@Transactional
class PublicFactsMenuCatalogHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String PLACE = "synthetic-fixture-place";
    private static final Path FIXTURE = Path.of("dining/example-public-facts-catalog.json");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Clock clock;
    @Autowired OfficialMenuCatalog catalog;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired RewardEventRepository rewards;
    @Autowired EntityManager entities;
    @MockitoBean GooglePlacesClient google;
    @MockitoBean MealGuidanceGenerator guidanceGenerator;
    @MockitoBean MenuComparisonGenerator menuGenerator;

    @TestConfiguration static class FixedClock {
        @Bean @Primary Clock publicFactsTestClock() {
            return Clock.fixed(TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL);
        }
    }

    @BeforeEach void providerFixtures() {
        when(google.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                place("unverified-near", "SECRET_GOOGLE_NEAR", 10, "restaurant"),
                place(PLACE, "SECRET_GOOGLE_BOUND", 500, "korean_restaurant"),
                place("related-one", "SECRET_GOOGLE_RELATED_ONE", 600, "korean_restaurant"),
                place("related-two", "SECRET_GOOGLE_RELATED_TWO", 800, "korean_restaurant"))));
        when(google.searchMenuCoverageCandidates(any())).thenReturn(new NearbyRestaurantsResponse(
                "GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of()));
        when(guidanceGenerator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\"]}]}");
        doAnswer(call -> {
            MenuComparisonInput input = call.getArgument(0);
            var selected = input.menus().stream().filter(menu -> menu.officialName().equals("Synthetic fixture meal C")).findFirst().orElseThrow();
            return "{\"selections\":[{\"optionId\":\"" + selected.optionId() + "\",\"evidenceIds\":[\"C_GOAL\",\""
                    + selected.optionId() + "_NAME\"],\"focus\":\"MENU_NAME\"}]}";
        }).when(menuGenerator).generate(any());
    }

    @Test void actualFactsOnlyFileFeedsExistingNearbyEndpointWithoutCompanyApprovalOrOriginalMenuContent() throws Exception {
        Member owner = fixtureAccount();
        byte[] beforeFile = Files.readAllBytes(FIXTURE); var beforeRows = snapshot();
        var reviewed = ReviewedMenuCatalogReader.read(FIXTURE, clock);
        assertThat(reviewed.document().sources()).hasSize(3).allMatch(source -> "PENDING".equals(source.useApproval()));
        assertThat(reviewed.report().approvedSourceCount()).isZero();
        assertThat(reviewed.report().factsOnlyReviewedSourceCount()).isEqualTo(3);
        assertThat(reviewed.report().factsOnlyActivePlaceMenuEntryCount()).isEqualTo(3);
        assertThat(catalog.find(PLACE)).hasSize(3).allMatch(entry -> !entry.developmentPreview() && "PUBLIC_FACTS_ONLY".equals(entry.useBasis()));

        var result = mvc.perform(post(nearbyPath(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(nearbyRequest(null)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value(PLACE))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].name").value("Synthetic fixture meal A"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].calories").value(600.5))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].useBasis").value("PUBLIC_FACTS_ONLY"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].developmentPreview").value(false))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].reasons").isEmpty())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].protein").value(35))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].portionStatus").value("UNKNOWN"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].calories").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].carbohydrate").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].fat").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[2].protein").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus").isEmpty()).andReturn();
        JsonNode body = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        for (var menu : body.path("restaurants").get(1).path("recommendedMenus")) {
            assertThat(menu.has("photoUrl")).isFalse(); assertThat(menu.has("photos")).isFalse();
            assertThat(menu.has("introduction")).isFalse(); assertThat(menu.has("description")).isFalse();
            assertThat(menu.has("originalTableHtml")).isFalse(); assertThat(menu.has("originalPdf")).isFalse();
            assertThat(menu.has("factsOnlyReview")).isFalse();
        }
        verifyNoInteractions(guidanceGenerator, menuGenerator);
        assertThat(Files.readAllBytes(FIXTURE)).isEqualTo(beforeFile);
        assertThat(snapshot()).isEqualTo(beforeRows);
    }

    @Test void v2AutomaticSelectionUsesFactNamesAndKnownValuesWhileUnknownMenuNutritionStaysNull() throws Exception {
        Member owner = fixtureAccount();
        byte[] beforeFile = Files.readAllBytes(FIXTURE); var beforeRows = snapshot();
        var result = mvc.perform(post(nearbyPath(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(nearbyRequest(2)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("PERSONALIZED_MENU_CHOICES"))
                .andExpect(jsonPath("$.menuPersonalization.status").value("COMPARED"))
                .andExpect(jsonPath("$.menuPersonalization.rankings[0].comparisonBasis").value("MENU_NAME"))
                .andExpect(jsonPath("$.restaurants[0].placeId").value(PLACE))
                .andExpect(jsonPath("$.restaurants[0].recommendationBasis").value("RECORD_MENU_GUIDANCE"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].menuId").value("fixture-unknown"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].useBasis").value("PUBLIC_FACTS_ONLY"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].reasons").isEmpty())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].calories").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].protein").doesNotExist()).andReturn();
        var captured = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(menuGenerator).generate(captured.capture());
        MenuComparisonInput input = captured.getValue();
        assertThat(input.savedDailyCalorieGoal()).isEqualTo(2000);
        assertThat(input.recordContext().foodRecords()).singleElement().satisfies(food -> assertThat(food.foodName()).isEqualTo("합성 기존 식사"));
        assertThat(input.recordContext().exerciseRecords()).singleElement().satisfies(exercise -> {
            assertThat(exercise.exerciseName()).isEqualTo("합성 기존 운동"); assertThat(exercise.durationMinutes()).isEqualTo(20);
            assertThat(exercise.caloriesBurned()).isEqualTo(155);
        });
        assertAllowedInputOnly(input, owner);
        JsonNode body = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(body.path("restaurants").get(0).path("recommendationReasons").toString()).contains("2000", "Synthetic fixture meal C");
        assertThat(Files.readAllBytes(FIXTURE)).isEqualTo(beforeFile);
        assertThat(snapshot()).isEqualTo(beforeRows);
    }

    @Test void explicitManualComparisonAlsoAcceptsFactReferencesWithoutTransmittingDetailedRecordsOrSourceMaterial() throws Exception {
        Member owner = fixtureAccount();
        byte[] beforeFile = Files.readAllBytes(FIXTURE); var beforeRows = snapshot();
        List<String> refs = catalog.find(PLACE).stream().map(OfficialMenuCatalog::comparisonRef).toList();
        mvc.perform(post("/api/members/" + owner.getId() + "/dining/menu-comparisons").with(asMember(owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new MenuComparisonRequest(refs, 1))))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("COMPARED"))
                .andExpect(jsonPath("$.inputMenuCount").value(3))
                .andExpect(jsonPath("$.rankings[0].comparisonBasis").value("MENU_NAME"));
        var captured = ArgumentCaptor.forClass(MenuComparisonInput.class); verify(menuGenerator).generate(captured.capture());
        assertThat(captured.getValue().recordContext()).isNull();
        assertAllowedInputOnly(captured.getValue(), owner);
        assertThat(json.writeValueAsString(captured.getValue())).doesNotContain("합성 기존 식사", "합성 기존 운동", "caloriesBurned", "foodRecords");
        verifyNoInteractions(google, guidanceGenerator);
        assertThat(Files.readAllBytes(FIXTURE)).isEqualTo(beforeFile);
        assertThat(snapshot()).isEqualTo(beforeRows);
    }

    private void assertAllowedInputOnly(MenuComparisonInput input, Member owner) throws Exception {
        assertThat(input.menus()).hasSize(3);
        var full = input.menus().stream().filter(menu -> "Synthetic fixture meal A".equals(menu.officialName())).findFirst().orElseThrow();
        assertThat(full.portion()).isEqualTo("250g"); assertThat(full.calories()).isEqualByComparingTo("600.5");
        assertThat(full.carbohydrate()).isEqualByComparingTo("70"); assertThat(full.protein()).isEqualByComparingTo("30"); assertThat(full.fat()).isEqualByComparingTo("20");
        var partial = input.menus().stream().filter(menu -> "Synthetic fixture meal B".equals(menu.officialName())).findFirst().orElseThrow();
        assertThat(partial.comparisonMode()).isEqualTo("NAME_ONLY");
        assertThat(partial.portion()).isNull(); assertThat(partial.calories()).isNull(); assertThat(partial.protein()).isNull();
        var unknown = input.menus().stream().filter(menu -> "Synthetic fixture meal C".equals(menu.officialName())).findFirst().orElseThrow();
        assertThat(unknown.calories()).isNull(); assertThat(unknown.carbohydrate()).isNull(); assertThat(unknown.protein()).isNull(); assertThat(unknown.fat()).isNull();
        Set<String> keys = new HashSet<>(); collectKeys(json.valueToTree(input), keys);
        assertThat(keys).doesNotContain("photos", "photoUrl", "description", "introduction", "originalPdf", "originalTableHtml", "sourceUrl", "nutritionSourceUrl",
                "factsOnlyReview", "rationale", "reviewId", "publisher", "publicationVersion", "latitude", "longitude", "placeId", "memberId", "email", "password");
        assertThat(json.writeValueAsString(input)).doesNotContain(owner.getEmail(), owner.getName(), "SECRET_GOOGLE", PLACE,
                "menus.example.com", "Synthetic names and individual factual fields", "Synthetic portion and published numeric fields", "fixture-v2");
    }
    private static void collectKeys(JsonNode node, Set<String> keys) {
        if (node.isObject()) node.fields().forEachRemaining(field -> { keys.add(field.getKey()); collectKeys(field.getValue(), keys); });
        else if (node.isArray()) node.forEach(child -> collectKeys(child, keys));
    }
    private Member fixtureAccount() {
        Member owner = members.save(new Member("facts-http-" + UUID.randomUUID() + "@example.invalid", "fixture-password", "Private fixture member",
                Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE));
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "합성 기존 식사", new BigDecimal("150"), 600,
                new BigDecimal("70"), new BigDecimal("20"), new BigDecimal("15")));
        exercises.save(new ExerciseRecord(owner, TODAY, "합성 기존 운동", 20, 155));
        weights.save(new WeightRecord(owner, TODAY, new BigDecimal("70")));
        var conversation = conversations.save(ChatConversation.room(owner, "합성 기존 대화", TODAY.atTime(9, 0)));
        messages.save(ChatMessage.user(conversation, "합성 기존 메시지", TODAY.atTime(9, 0)));
        rewards.save(new RewardEvent(owner, RewardType.FOOD_RECORDED, TODAY, 10, clock.instant()));
        return owner;
    }
    private static String nearbyPath(Member owner) { return "/api/members/" + owner.getId() + "/nearby-restaurants/recommendations"; }
    private static String nearbyRequest(Integer consent) {
        return "{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":8"
                + (consent == null ? "" : ",\"mealGuidanceConsentVersion\":" + consent) + "}";
    }
    private static NearbyRestaurantsResponse.Restaurant place(String id, String name, int distance, String type) {
        return new NearbyRestaurantsResponse.Restaurant(id, name, "SECRET_GOOGLE_ADDRESS", 37.5, 127, distance,
                "https://maps.google.com/", List.of(), List.of(type));
    }
    private StoredSnapshot snapshot() {
        entities.flush(); entities.clear();
        var memberRows = members.findAll().stream().sorted(Comparator.comparing(Member::getId))
                .map(member -> member.getId() + "|" + member.getEmail() + "|" + member.getPassword() + "|" + member.getName()
                        + "|" + member.getGender() + "|" + member.getAge() + "|" + member.getHeight() + "|" + member.getDailyCalorieGoal()
                        + "|" + member.getGoalWeight() + "|" + member.getActivityLevel() + "|" + member.isProfileCompleted()).toList();
        var foodRows = foods.findAll().stream().sorted(Comparator.comparing(FoodRecord::getId))
                .map(food -> food.getId() + "|" + food.getMember().getId() + "|" + food.getDate() + "|" + food.getMealType() + "|" + food.getFoodName()
                        + "|" + food.getAmount() + "|" + food.getCalories() + "|" + food.getCarbohydrate() + "|" + food.getProtein() + "|" + food.getFat()).toList();
        var exerciseRows = exercises.findAll().stream().sorted(Comparator.comparing(ExerciseRecord::getId))
                .map(exercise -> exercise.getId() + "|" + exercise.getMember().getId() + "|" + exercise.getDate() + "|" + exercise.getExerciseName()
                        + "|" + exercise.getDuration() + "|" + exercise.getCaloriesBurned() + "|" + exercise.getMetSnapshot() + "|" + exercise.getBodyWeightUsed()).toList();
        var weightRows = weights.findAll().stream().sorted(Comparator.comparing(WeightRecord::getId))
                .map(weight -> weight.getId() + "|" + weight.getMember().getId() + "|" + weight.getDate() + "|" + weight.getWeight()).toList();
        var conversationRows = conversations.findAll().stream().sorted(Comparator.comparing(ChatConversation::getId))
                .map(conversation -> conversation.getId() + "|" + conversation.getMember().getId() + "|" + conversation.isActive()
                        + "|" + conversation.getRoomTitle() + "|" + conversation.getCreatedAt() + "|" + conversation.getUpdatedAt()).toList();
        var messageRows = messages.findAll().stream().sorted(Comparator.comparing(ChatMessage::getId))
                .map(message -> message.getId() + "|" + message.getConversation().getId() + "|" + message.getRole() + "|" + message.getContent()
                        + "|" + message.getCreatedAt() + "|" + message.getPresentationJson() + "|" + message.getResponseStatus()).toList();
        var rewardRows = rewards.findAll().stream().sorted(Comparator.comparing(RewardEvent::getId))
                .map(reward -> reward.getId() + "|" + reward.getRewardType() + "|" + reward.getRewardDate() + "|" + reward.getXp()).toList();
        return new StoredSnapshot(List.of(members.count(), foods.count(), exercises.count(), weights.count(), conversations.count(), messages.count(), rewards.count()),
                memberRows, foodRows, exerciseRows, weightRows, conversationRows, messageRows, rewardRows);
    }
    private record StoredSnapshot(List<Long> counts, List<String> members, List<String> foods, List<String> exercises,
                                  List<String> weights, List<String> conversations, List<String> messages, List<String> rewards) {}
}
