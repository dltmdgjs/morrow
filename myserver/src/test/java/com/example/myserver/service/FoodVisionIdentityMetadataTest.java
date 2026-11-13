package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionChoiceResponse;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.dto.foodvision.FoodVisionDetectionResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class FoodVisionIdentityMetadataTest {
    @Test
    void matchingAddsReadOnlySelectionMetadataWithoutChangingDetectedNameOrConfidence() {
        var masters = mock(FoodMasterService.class);
        var resolution = new FoodMasterService.PhotoResolution(List.of(), "TYPE_REQUIRED", "bulgogi", null,
                "음식 종류나 조리법을 직접 선택해 주세요.", "reviewed-food-identities-2026-11-07-v1", true,
                List.of(new FoodVisionChoiceResponse("beef-bulgogi", "소불고기", List.of(), null)));
        when(masters.resolveForPhoto("불고기", 5)).thenReturn(resolution);

        var detection = new FoodVisionMatchService(masters).match(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("불고기", FoodVisionConfidence.LOW)))).detections().get(0);

        assertThat(detection.detectedName()).isEqualTo("불고기");
        assertThat(detection.confidence()).isEqualTo(FoodVisionConfidence.LOW);
        assertThat(detection.selectionStatus()).isEqualTo("TYPE_REQUIRED");
        assertThat(detection.selectionRequired()).isTrue();
        assertThat(detection.suggestedFoodMasterId()).isNull();
        assertThat(detection.choices()).isEqualTo(resolution.choices());
    }

    @Test
    void legacyFourArgumentResponseConstructorStillSerializesOriginalFieldsAndConservativeMetadata() throws Exception {
        var legacy = new FoodVisionDetectionResponse("계란", FoodVisionConfidence.HIGH, List.of(), true);
        var json = new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(legacy));
        assertThat(json.path("preparationRequired").asBoolean()).isTrue();
        assertThat(json.path("selectionStatus").asText()).isEqualTo("LEGACY");
        assertThat(json.path("selectionRequired").asBoolean()).isTrue();
        assertThat(json.path("suggestedFoodMasterId").isNull()).isTrue();
        assertThat(json.path("choices").isArray()).isTrue();
    }
}
