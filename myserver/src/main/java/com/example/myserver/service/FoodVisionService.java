package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalyzeResponse;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FoodVisionService {
    private static final Logger log = LoggerFactory.getLogger(FoodVisionService.class);

    private final FoodVisionImageValidator imageValidator;
    private final FoodVisionAnalyzer analyzer;
    private final FoodVisionAnalysisValidator analysisValidator;
    private final FoodVisionMatchService matchService;

    public FoodVisionService(
            FoodVisionImageValidator imageValidator,
            FoodVisionAnalyzer analyzer,
            FoodVisionAnalysisValidator analysisValidator,
            FoodVisionMatchService matchService) {
        this.imageValidator = imageValidator;
        this.analyzer = analyzer;
        this.analysisValidator = analysisValidator;
        this.matchService = matchService;
    }

    public FoodVisionAnalyzeResponse analyze(Long memberId, MultipartFile imageFile) {
        long startedAt = System.nanoTime();
        ValidatedFoodImage image = imageValidator.validate(imageFile);
        log.info(
                "Food vision request started memberId={} mimeType={} imageByteSize={} width={} height={}",
                memberId,
                image.mimeType(),
                image.byteSize(),
                image.width(),
                image.height());
        try {
            var analysis = analysisValidator.validate(analyzer.analyze(image));
            FoodVisionAnalyzeResponse response = matchService.match(analysis);
            int matched = response.detections().stream()
                    .mapToInt(detection -> detection.candidates().isEmpty() ? 0 : 1)
                    .sum();
            log.info(
                    "Food vision request succeeded memberId={} detectedFoodCount={} matchedFoodCount={} elapsedMs={}",
                    memberId,
                    response.detections().size(),
                    matched,
                    elapsedMillis(startedAt));
            return response;
        } catch (RuntimeException exception) {
            log.warn(
                    "Food vision request failed memberId={} elapsedMs={} errorType={}",
                    memberId,
                    elapsedMillis(startedAt),
                    exception.getClass().getSimpleName());
            throw exception;
        }
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
