package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionAnalyzeResponse;
import com.example.myserver.dto.foodvision.FoodVisionDetectionResponse;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FoodVisionMatchService {
    public static final int MAX_CANDIDATES = 5;

    private final FoodMasterService foodMasters;

    public FoodVisionMatchService(FoodMasterService foodMasters) {
        this.foodMasters = foodMasters;
    }

    @Transactional(readOnly = true)
    public FoodVisionAnalyzeResponse match(FoodVisionAnalysis analysis) {
        List<FoodVisionDetectionResponse> detections = analysis.foods().stream()
                .map(detection -> {
                    var resolution = foodMasters.resolveForPhoto(detection.detectedName(), MAX_CANDIDATES);
                    boolean preparationRequired = FoodVisionCatalogMatchPolicy.resolve(detection.detectedName()).preparationRequired();
                    // Retains compatibility with isolated clients/mocks of the pre-identity service.
                    if (resolution == null) return new FoodVisionDetectionResponse(detection.detectedName(),
                            detection.confidence(), foodMasters.searchForPhoto(detection.detectedName(), MAX_CANDIDATES),
                            preparationRequired);
                    return new FoodVisionDetectionResponse(detection.detectedName(), detection.confidence(),
                            resolution.candidates(), preparationRequired, resolution.selectionStatus(),
                            resolution.canonicalFoodId(), resolution.suggestedFoodMasterId(), resolution.referenceBasis(),
                            resolution.catalogPolicyVersion(), resolution.selectionRequired(), resolution.choices());
                })
                .toList();
        return new FoodVisionAnalyzeResponse(detections);
    }
}
