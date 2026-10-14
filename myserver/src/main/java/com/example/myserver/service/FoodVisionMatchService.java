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
                .map(detection -> new FoodVisionDetectionResponse(
                        detection.detectedName(),
                        detection.confidence(),
                        foodMasters.searchForPhoto(detection.detectedName(), MAX_CANDIDATES),
                        FoodVisionCatalogMatchPolicy.resolve(detection.detectedName()).preparationRequired()))
                .toList();
        return new FoodVisionAnalyzeResponse(detections);
    }
}
