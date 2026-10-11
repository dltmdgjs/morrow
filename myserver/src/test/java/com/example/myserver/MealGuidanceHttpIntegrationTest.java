package com.example.myserver;

import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.*;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.*;
import com.example.myserver.service.places.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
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
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** H2 and synthetic provider fixtures only: no live health data, Google, OpenAI or production schema. */
@SpringBootTest(properties = "app.ai.dining-guidance.enabled=true")
@AutoConfigureMockMvc
@Transactional
class MealGuidanceHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 11);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String LEGACY_INPUT = "{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":8}";
    private static final String INPUT = "{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":8,\"mealGuidanceConsentVersion\":1}";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired ChatMessageRepository messages;
    @Autowired RewardEventRepository rewards;
    @MockitoBean Clock clock;
    @MockitoBean GooglePlacesClient google;
    @MockitoBean OfficialMenuCatalog catalog;
    @MockitoBean MealGuidanceGenerator generator;

    @BeforeEach void fixtures() {
        when(clock.getZone()).thenReturn(SEOUL); when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(restaurant("ordinary", "restaurant", 100), restaurant("related", "korean_restaurant", 200))));
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenReturn(places(List.of(restaurant("added", "japanese_restaurant", 400))));
        when(generator.generate(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return "{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\",\"TODAY_FOOD\"]}]}";
        });
    }

    @Test void consentedEndpointShowsGuidanceAndConditionalTipsWithoutAnyMenuAndLeavesEveryRecordIntact() throws Exception {
        Member owner = member();
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Sensitive food name never sent", new BigDecimal("1"), 600,
                new BigDecimal("60"), new BigDecimal("23"), new BigDecimal("20")));
        long memberCount = members.count(), foodCount = foods.count(), exerciseCount = exercises.count(), weightCount = weights.count();
        long chatCount = messages.count(), rewardCount = rewards.count();
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.mealGuidance.status").value("READY"))
                .andExpect(jsonPath("$.mealGuidance.title").value("이번 식사 선택"))
                .andExpect(jsonPath("$.mealGuidance.directions[0].id").value("BALANCED_MEAL"))
                .andExpect(jsonPath("$.ranking").value("MEAL_GUIDANCE_TYPES"))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("related"))
                .andExpect(jsonPath("$.restaurants[0].recommendationBasis").value("TYPE_GUIDANCE"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus").isEmpty())
                .andExpect(jsonPath("$.restaurants[0].orderingTips[0]").value(org.hamcrest.Matchers.containsString("있다면")))
                .andExpect(jsonPath("$.restaurants[2].recommendationBasis").value("GENERAL_DISCOVERY"))
                .andExpect(jsonPath("$.policy.comparedMenuRestaurantCount").value(0));
        var captured = ArgumentCaptor.forClass(MealGuidanceInput.class); verify(generator).generate(captured.capture());
        String input = json.writeValueAsString(captured.getValue());
        assertThat(input).doesNotContain(owner.getEmail(), owner.getName(), "Sensitive food name", "latitude", "longitude", "placeId", "Synthetic restaurant", "Google");
        var location = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class); verify(google).searchRecommendationCandidates(location.capture());
        assertThat(location.getValue().mealGuidanceConsentVersion()).isNull();
        assertThat(members.count()).isEqualTo(memberCount); assertThat(foods.count()).isEqualTo(foodCount);
        assertThat(exercises.count()).isEqualTo(exerciseCount); assertThat(weights.count()).isEqualTo(weightCount);
        assertThat(messages.count()).isEqualTo(chatCount); assertThat(rewards.count()).isEqualTo(rewardCount);
    }

    @Test void omittedAndUnsupportedConsentRemainSuccessfulLegacyPopularityAndDoNotContactAi() throws Exception {
        Member owner = member();
        for (String input : List.of(LEGACY_INPUT, INPUT.replace(":1}", ":0}"), INPUT.replace(":1}", ":2}")))
            mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(input))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.mealGuidance.status").value("NOT_CONSENTED"))
                    .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                    .andExpect(jsonPath("$.restaurants[0].placeId").value("ordinary"));
        verifyNoInteractions(generator); verify(google, times(3)).searchRecommendationCandidates(any());
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
    }

    @Test void authOwnershipAndInvalidGpsRejectBeforeAnyProvider() throws Exception {
        Member owner = member(), other = member();
        mvc.perform(post(path(owner)).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT.replace("37.5", "91"))).andExpect(status().isBadRequest());
        verifyNoInteractions(generator, google);
    }

    @Test void aiFailuresDoNotBecomeWholeNearbySearchErrors() throws Exception {
        Member owner = member();
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Fixture", BigDecimal.ONE, 600, new BigDecimal("60"), new BigDecimal("23"), new BigDecimal("20")));
        // doThrow must not execute the normal provider Answer while configuring this transactional test.
        doThrow(new IllegalStateException("fixture-private-provider-body")).when(generator).generate(any());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mealGuidance.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("ordinary"));
        verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
    }

    @Test void supplementalGoogleFailureRetainsSuccessfulBaseRestaurantsAndGuidance() throws Exception {
        Member owner = member();
        foods.save(new FoodRecord(owner, TODAY, MealType.LUNCH, "Fixture", BigDecimal.ONE, 600, new BigDecimal("60"), new BigDecimal("23"), new BigDecimal("20")));
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenThrow(new PlacesUnavailableException());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(INPUT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mealGuidance.status").value("READY"))
                .andExpect(jsonPath("$.restaurants.length()").value(2))
                .andExpect(jsonPath("$.restaurants[0].placeId").value("related"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("ordinary"));
        verify(google).searchRecommendationCandidates(any()); verify(google).searchRelatedRecommendationCandidates(any(), anyList());
        verifyNoMoreInteractions(google);
    }

    private Member member() { return members.save(new Member("meal-guide-" + UUID.randomUUID() + "@example.invalid", "Fixture password", "Private fixture user",
            Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), 1800, ActivityLevel.MODERATE)); }
    private static String path(Member owner) { return "/api/members/" + owner.getId() + "/nearby-restaurants/recommendations"; }
    private static NearbyRestaurantsResponse places(List<NearbyRestaurantsResponse.Restaurant> values) { return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", values); }
    private static NearbyRestaurantsResponse.Restaurant restaurant(String id, String type, int distance) {
        return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic restaurant", "Synthetic address", 37.5, 127, distance, "https://maps.google.com/", List.of(), List.of(type));
    }
}
