package com.example.myserver;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.OfficialMenuCatalog;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real JSON -> real catalog -> real ranker -> HTTP contract. Isolated H2 and mocked Google; never user MySQL. */
@SpringBootTest(properties = {"app.dining.official-menu-catalog.catalog-path=dining/example-catalog.json",
        "spring.datasource.url=jdbc:h2:mem:reviewed-menu-http;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
@Import(ReviewedMenuCatalogHttpIntegrationTest.FixedClock.class)
@Transactional
class ReviewedMenuCatalogHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired OfficialMenuCatalog catalog;
    @MockitoBean GooglePlacesClient places;

    @TestConfiguration static class FixedClock {
        @Bean @Primary Clock reviewedMenuClock() {
            ZoneId zone = ZoneId.of("Asia/Seoul");
            return Clock.fixed(LocalDate.of(2026, 10, 4).atTime(12, 0).atZone(zone).toInstant(), zone);
        }
    }

    @BeforeEach void providerFixtures() {
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                new NearbyRestaurantsResponse.Restaurant("unverified-near", "Synthetic discovery", "fixture", 37.5, 127, 100, "https://maps.google.com/", List.of(), List.of("restaurant")),
                new NearbyRestaurantsResponse.Restaurant("synthetic-fixture-place", "Synthetic bound restaurant", "fixture", 37.5, 127, 500, "https://maps.google.com/", List.of(), List.of("restaurant")))));
    }

    @Test void reviewedFileFeedsActualExistingEndpointAndNullablePartialFieldsStayDistinctFromZero() throws Exception {
        assertThat(catalog.find("synthetic-fixture-place")).hasSize(3);
        Member member = members.save(new Member("catalog-" + UUID.randomUUID() + "@example.invalid", "fixture", "Synthetic member",
                Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), 1800, ActivityLevel.MODERATE));
        mvc.perform(post("/api/members/" + member.getId() + "/nearby-restaurants/recommendations").with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":8}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[1].placeId").value("synthetic-fixture-place"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].menuId").value("fixture-full"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].calories").value(600.5))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].comparisonRef").isString())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].portionStatus").value("KNOWN"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[0].nutritionSourceUrl").value("https://menus.example.com/fixtures/nutrition"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].menuId").value("fixture-partial"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].portionStatus").value("UNKNOWN"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].portion").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].protein").value(35))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].calories").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].carbohydrate").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[1].fat").doesNotExist())
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus[2].nutritionSourceUrl").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendationTier").value("DISCOVERY_ONLY"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus").isEmpty());
    }
}
