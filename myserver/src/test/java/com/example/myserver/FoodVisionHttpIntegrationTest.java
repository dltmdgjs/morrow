package com.example.myserver;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.exception.FoodVisionProviderUnavailableException;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.MemberService;
import com.example.myserver.support.TestImageFixtures;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodVisionHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired FoodMasterRepository masters;
    @MockitoBean FoodVisionAnalyzer analyzer;

    Long memberId;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest(
                "vision-http@example.com", "password", "사진회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
    }

    @Test
    void ownMemberGetsDetectionsWithAtMostFiveRealFoodMasterCandidates() throws Exception {
        List<FoodMaster> saved = new ArrayList<>();
        saved.add(masters.save(master(100, "김밥", "김밥")));
        for (int index = 1; index <= 6; index++) {
            saved.add(masters.save(master(100 + index, "김밥종류" + index, "김밥종류" + index)));
        }
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(" 김 밥 ", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("존재하지않는특이음식", FoodVisionConfidence.MEDIUM))));

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(png())
                        .with(asMember(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections.length()").value(2))
                .andExpect(jsonPath("$.detections[0].detectedName").value("김 밥"))
                .andExpect(jsonPath("$.detections[0].confidence").value("HIGH"))
                .andExpect(jsonPath("$.detections[0].candidates.length()").value(5))
                .andExpect(jsonPath("$.detections[0].candidates[0].id").value(saved.get(0).getId()))
                .andExpect(jsonPath("$.detections[0].candidates[0].name").value("김밥"))
                .andExpect(jsonPath("$.detections[0].candidates[0].baseAmount").value(100))
                .andExpect(jsonPath("$.detections[0].candidates[0].baseUnit").value("g"))
                .andExpect(jsonPath("$.detections[0].candidates[0].servingWeight").value(100))
                .andExpect(jsonPath("$.detections[0].candidates[0].calories").value(165))
                .andExpect(jsonPath("$.detections[0].candidates[0].nutritionComplete").value(true))
                .andExpect(jsonPath("$.detections[1].candidates").isEmpty());
    }

    @Test
    void noFoodIsSuccessfulEmptyDetectionResponse() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of()));

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(png())
                        .with(asMember(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections").isEmpty());
    }

    @Test
    void invalidProviderOutputIs502AndProviderOutageIs503() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(null));
        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(png())
                        .with(asMember(memberId)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502));

        when(analyzer.analyze(any())).thenThrow(new FoodVisionProviderUnavailableException(
                new RuntimeException("timeout")));
        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(png())
                        .with(asMember(memberId)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void missingEmptyUnsupportedOversizedSpoofedAndCorruptImagesHaveStableStatuses() throws Exception {
        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .with(asMember(memberId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "empty.jpg", "image/jpeg", new byte[0]))
                        .with(asMember(memberId)))
                .andExpect(status().isBadRequest());

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "food.gif", "image/gif", TestImageFixtures.png()))
                        .with(asMember(memberId)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.status").value(415));

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "huge.jpg", "image/jpeg",
                                new byte[10 * 1024 * 1024 + 1]))
                        .with(asMember(memberId)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.status").value(413));

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "spoof.jpg", "image/jpeg", TestImageFixtures.png()))
                        .with(asMember(memberId)))
                .andExpect(status().isBadRequest());

        mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "broken.jpg", "image/jpeg",
                                new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2}))
                        .with(asMember(memberId)))
                .andExpect(status().isBadRequest());
    }

    private static MockMultipartFile png() {
        return new MockMultipartFile("image", "client-private-name.png", "image/png",
                TestImageFixtures.png());
    }

    private static FoodMaster master(long row, String name, String searchName) {
        return new FoodMaster(
                "vision-http", row, name, searchName, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), new BigDecimal("165"), BigDecimal.ZERO,
                new BigDecimal("31"), new BigDecimal("3.6"), null, null, null);
    }
}
