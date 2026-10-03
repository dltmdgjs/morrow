package com.example.myserver.security;

import com.example.myserver.dto.gamification.GamificationProgressResponse;
import com.example.myserver.service.GamificationService;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class GamificationSecurityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired EntityManagerFactory emf;
    @MockitoBean GamificationService game;

    @Test void unauthorizedAndCrossMemberStopBeforeServiceAndDatabase() throws Exception {
        var statistics = emf.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true); statistics.clear();
        try {
            mvc.perform(get("/api/members/1/gamification/progress")).andExpect(status().isUnauthorized());
            mvc.perform(get("/api/members/2/gamification/progress").with(asMember(1L)))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(game);
            assertThat(statistics.getPrepareStatementCount()).isZero();
        } finally { statistics.setStatisticsEnabled(false); }
    }
    @Test void ownMemberUsesUnchangedJwtOwnershipContract() throws Exception {
        when(game.progress(1L)).thenReturn(new GamificationProgressResponse(2, 70, 120, 170,
                7, 7, null, List.of()));
        mvc.perform(get("/api/members/1/gamification/progress").with(asMember(1L)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.level").value(2))
                .andExpect(jsonPath("$.currentXp").value(70)).andExpect(jsonPath("$.xpForNextLevel").value(120));
    }
}
