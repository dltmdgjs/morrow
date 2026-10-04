package com.example.myserver;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.OfficialMenuCatalog;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Synthetic pending facts through the existing endpoint. No real Google, AI or MySQL calls. */
@SpringBootTest(properties = {"server.address=127.0.0.1",
        "app.dining.official-menu-catalog.development-preview-enabled=true",
        "spring.datasource.url=jdbc:h2:mem:reviewed-preview-http;MODE=MySQL;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("local-dining")
@AutoConfigureMockMvc
@Import(ReviewedMenuPreviewHttpIntegrationTest.FixedClock.class)
@Transactional
class ReviewedMenuPreviewHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired OfficialMenuCatalog catalog;
    @MockitoBean GooglePlacesClient places;

    @DynamicPropertySource static void pendingFixture(DynamicPropertyRegistry registry) throws Exception {
        Path path = Files.createTempFile("pending-menu-http-", ".json");
        path.toFile().deleteOnExit();
        Files.writeString(path, Files.readString(Path.of("dining/example-catalog.json")).replace("\"APPROVED\"", "\"PENDING\""));
        registry.add("app.dining.official-menu-catalog.catalog-path", path::toString);
    }

    @TestConfiguration static class FixedClock {
        @Bean @Primary Clock previewClock() {
            ZoneId zone = ZoneId.of("Asia/Seoul");
            return Clock.fixed(LocalDate.of(2026, 10, 4).atTime(12, 0).atZone(zone).toInstant(), zone);
        }
    }

    @BeforeEach void googleFixture() {
        when(places.searchRecommendationCandidates(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", List.of(
                new NearbyRestaurantsResponse.Restaurant("synthetic-fixture-place", "Synthetic bound restaurant", "fixture", 37.5, 127, 500, "https://maps.google.com/", List.of(), List.of("restaurant")),
                new NearbyRestaurantsResponse.Restaurant("not-bound", "Synthetic discovery", "fixture", 37.5, 127, 100, "https://maps.google.com/", List.of(), List.of("restaurant")))));
    }

    @Test void previewIsExplicitInEveryMenuAndPolicyAndDoesNotInventUnknownNutrition() throws Exception {
        assertThat(catalog.find("synthetic-fixture-place")).hasSize(3).allMatch(entry -> entry.developmentPreview());
        Member member = members.save(new Member("preview-" + UUID.randomUUID() + "@example.invalid", "fixture", "Synthetic member",
                Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), 1800, ActivityLevel.MODERATE));
        mvc.perform(post("/api/members/" + member.getId() + "/nearby-restaurants/recommendations").with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":500,\"maxResults\":8}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.ranking").value("POPULARITY"))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus.length()").value(3))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].developmentPreview").value(true))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[0].comparisonRef").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[1].developmentPreview").value(true))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[2].developmentPreview").value(true))
                .andExpect(jsonPath("$.restaurants[0].menuGuide").value(org.hamcrest.Matchers.containsString("개발용")))
                .andExpect(jsonPath("$.policy.criteria[4]").value(org.hamcrest.Matchers.containsString("사용 검토")))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[1].protein").value(35))
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[1].calories").doesNotExist())
                .andExpect(jsonPath("$.restaurants[0].recommendedMenus[1].portionStatus").value("UNKNOWN"))
                .andExpect(jsonPath("$.restaurants[1].recommendationTier").value("DISCOVERY_ONLY"))
                .andExpect(jsonPath("$.restaurants[1].recommendedMenus").isEmpty());
    }
}
