package com.example.myserver.controller;

import com.example.myserver.dto.foodvision.FoodVisionAnalyzeResponse;
import com.example.myserver.service.FoodVisionService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/members/{memberId}/food-vision")
public class FoodVisionController {
    private final FoodVisionService service;

    public FoodVisionController(FoodVisionService service) {
        this.service = service;
    }

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public FoodVisionAnalyzeResponse analyze(
            @PathVariable Long memberId,
            @RequestPart("image") MultipartFile image) {
        return service.analyze(memberId, image);
    }
}
