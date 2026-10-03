package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.exception.FoodVisionGenerationException;
import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class FoodVisionAnalysisValidator {
    public static final int MAX_DETECTIONS = 10;
    public static final int MAX_NAME_CODE_POINTS = 60;

    public FoodVisionAnalysis validate(FoodVisionAnalysis analysis) {
        if (analysis == null || analysis.foods() == null) {
            throw new FoodVisionGenerationException();
        }
        if (analysis.foods().size() > MAX_DETECTIONS) {
            throw new FoodVisionGenerationException();
        }

        Map<String, FoodVisionDetection> unique = new LinkedHashMap<>();
        for (FoodVisionDetection detection : analysis.foods()) {
            FoodVisionDetection normalized = normalize(detection);
            String key;
            try {
                key = FoodMasterService.normalizeKeyword(normalized.detectedName());
            } catch (IllegalArgumentException exception) {
                throw new FoodVisionGenerationException(exception);
            }
            FoodVisionDetection existing = unique.get(key);
            if (existing == null
                    || normalized.confidence().ordinal() < existing.confidence().ordinal()) {
                unique.put(key, normalized);
            }
        }
        return new FoodVisionAnalysis(List.copyOf(unique.values()));
    }

    private static FoodVisionDetection normalize(FoodVisionDetection detection) {
        if (detection == null
                || detection.detectedName() == null
                || detection.confidence() == null) {
            throw new FoodVisionGenerationException();
        }
        String name = Normalizer.normalize(detection.detectedName().strip(), Normalizer.Form.NFC)
                .replaceAll("\\s+", " ");
        if (name.isBlank()
                || name.codePointCount(0, name.length()) > MAX_NAME_CODE_POINTS) {
            throw new FoodVisionGenerationException();
        }
        return new FoodVisionDetection(name, detection.confidence());
    }
}
