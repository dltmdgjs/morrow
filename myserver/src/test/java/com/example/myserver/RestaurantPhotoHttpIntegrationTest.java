package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.GooglePlacesPhotoService;
import com.example.myserver.service.places.RestaurantPhotoUnavailableException;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class RestaurantPhotoHttpIntegrationTest {
    private static final String VALID = "{\"photoName\":\"places/fixture-place/photos/fixture_photo_1\"}";
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @MockitoBean GooglePlacesPhotoService photos;

    @Test void authenticationAndSelfOwnershipAreRequiredBeforeAnyPhotoRequest() throws Exception {
        Member owner = member(), other = member();
        mvc.perform(post(path(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isUnauthorized());
        mvc.perform(post(path(owner.getId())).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isForbidden());
        verifyNoInteractions(photos);
    }

    @Test void nonexistentMemberIsNotFoundBeforeProvider() throws Exception {
        mvc.perform(post(path(Long.MAX_VALUE)).with(asMember(Long.MAX_VALUE)).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isNotFound());
        verifyNoInteractions(photos);
    }

    @Test void invalidOrArbitraryPhotoUrlsAreRejectedBeforeProvider() throws Exception {
        Member owner = member();
        for (String body : List.of("{}", "{\"photoName\":\"https://evil.invalid/photo\"}", "{\"photoName\":\"places/x/photos/../secret\"}",
                "{\"photoName\":\"places/x/photos/reference?key=bad\"}", "{\"photoName\":\"places/x/photos/reference%2Fother\"}",
                "{\"photoName\":\"places/x/photos/" + "x".repeat(4100) + "\"}")) {
            mvc.perform(post(path(owner.getId())).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(photos);
    }

    @Test void photoIsReturnedAsBytesWithNoStoreAndNosniff() throws Exception {
        Member owner = member(); byte[] bytes = {1, 2, 3};
        when(photos.fetch(anyString())).thenReturn(new GooglePlacesPhotoService.PhotoBytes(bytes, MediaType.IMAGE_PNG));
        mvc.perform(post(path(owner.getId())).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().contentType(MediaType.IMAGE_PNG)).andExpect(content().bytes(bytes));
    }

    @Test void expiredOrUnavailablePhotoIsLocalizedNoStore503AndDoesNotAffectSearch() throws Exception {
        Member owner = member(); when(photos.fetch(anyString())).thenThrow(new RestaurantPhotoUnavailableException());
        mvc.perform(post(path(owner.getId())).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isServiceUnavailable()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(503)).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("식당 정보는 계속")));
    }

    @Test void twentyFirstPhotoIsLimitedWithoutAnotherProviderCall() throws Exception {
        Member owner = member(); when(photos.fetch(anyString())).thenReturn(new GooglePlacesPhotoService.PhotoBytes(new byte[]{1}, MediaType.IMAGE_PNG));
        for (int i = 0; i < 20; i++) mvc.perform(post(path(owner.getId())).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isOk());
        mvc.perform(post(path(owner.getId())).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(VALID)).andExpect(status().isTooManyRequests());
        verify(photos, times(20)).fetch(anyString());
    }

    private Member member() { return members.save(new Member("photo-" + UUID.randomUUID() + "@example.invalid", "encoded", "가상 회원")); }
    private String path(long memberId) { return "/api/members/" + memberId + "/nearby-restaurants/photo"; }
}
