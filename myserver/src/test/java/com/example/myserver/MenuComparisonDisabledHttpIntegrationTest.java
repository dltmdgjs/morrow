package com.example.myserver;

import com.example.myserver.repository.MemberRepository;
import com.example.myserver.domain.member.Member;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.MenuComparisonGenerator;
import com.example.myserver.service.places.OfficialMenuCatalog;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:menu-comparison-disabled-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "app.ai.dining.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class MenuComparisonDisabledHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @MockitoBean GooglePlacesClient places;
    @MockitoBean OfficialMenuCatalog catalog;
    @MockitoBean MenuComparisonGenerator generator;

    @Test void disabledComparisonReturnsUnavailableWithoutCallingAnyProviderOrCatalog() throws Exception {
        Member member = members.save(new Member("disabled-" + UUID.randomUUID() + "@example.invalid", "fixture", "Synthetic member"));
        mvc.perform(post("/api/members/" + member.getId() + "/dining/menu-comparisons").with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuRefs\":[\"" + "a".repeat(64) + "\"],\"consentVersion\":1}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.inputMenuCount").value(1))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.rankings").isEmpty());
        verifyNoInteractions(generator, places, catalog);
    }

    @Test void disabledUserConfirmedMenuBoardComparisonAlsoKeepsNamesLocal() throws Exception {
        Member member = members.save(new Member("disabled-board-" + UUID.randomUUID() + "@example.invalid", "fixture", "Synthetic member"));
        mvc.perform(post("/api/members/" + member.getId() + "/dining/menu-board-comparisons").with(asMember(member.getId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"menuNames\":[\"닭구이 정식\"],\"confirmed\":true,\"consentVersion\":1}"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.inputMenuCount").value(1))
                .andExpect(jsonPath("$.comparedMenuCount").value(0))
                .andExpect(jsonPath("$.selections").isEmpty());
        verifyNoInteractions(generator, places, catalog);
    }
}
