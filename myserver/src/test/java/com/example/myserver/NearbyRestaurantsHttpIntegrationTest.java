package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.PlacesUnavailableException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.List;
import java.util.UUID;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class NearbyRestaurantsHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired ChatMessageRepository messages;
    @MockitoBean GooglePlacesClient places;
    private static final String VALID = "{\"latitude\":37.5,\"longitude\":127,\"radiusMeters\":1500,\"maxResults\":5}";

    @Test void requiresAuthenticationAndSelfOwnershipBeforeProvider() throws Exception {
        Member owner = member(), other = member();
        mvc.perform(post(path(owner)).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isForbidden());
        verifyNoInteractions(places);
    }

    @Test void validatesCoordinatesRadiusAndResultBudgetBeforeProvider() throws Exception {
        Member owner = member();
        for (String body : List.of("{}", "{\"latitude\":91,\"longitude\":127}", "{\"latitude\":37,\"longitude\":181}",
                "{\"latitude\":37,\"longitude\":127,\"radiusMeters\":5001}", "{\"latitude\":37,\"longitude\":127,\"maxResults\":11}")) {
            mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(places);
    }

    @Test void successfulSearchIsNoStoreAndDoesNotCreateChatMessages() throws Exception {
        Member owner = member(); long count = messages.count();
        when(places.search(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "DISTANCE", List.of()));
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.attribution").value("Google Maps")).andExpect(jsonPath("$.restaurants").isEmpty());
        assertThat(messages.count()).isEqualTo(count);
    }

    @Test void providerUnavailableIsHonest503WithExternalMapsGuidance() throws Exception {
        Member owner = member(); when(places.search(any())).thenThrow(new PlacesUnavailableException());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Google Maps")));
    }

    @Test void eleventhRequestIsLimitedBeforeAnotherProviderCall() throws Exception {
        Member owner = member(); when(places.search(any())).thenReturn(new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "DISTANCE", List.of()));
        for (int i = 0; i < 10; i++) mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isOk());
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isTooManyRequests());
        verify(places, times(10)).search(any());
    }

    private Member member() { return members.save(new Member("places-" + UUID.randomUUID() + "@example.invalid", "encoded", "가상 회원")); }
    private String path(Member owner) { return "/api/members/" + owner.getId() + "/nearby-restaurants"; }
}
