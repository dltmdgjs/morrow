package com.example.myserver.controller;

import com.example.myserver.dto.places.RestaurantPhotoRequest;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.GooglePlacesPhotoService;
import com.example.myserver.service.places.RestaurantPhotoRateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/nearby-restaurants/photo")
public class RestaurantPhotoController {
    private final GooglePlacesPhotoService photos;
    private final RestaurantPhotoRateLimiter limiter;
    private final MemberRepository members;

    public RestaurantPhotoController(GooglePlacesPhotoService photos, RestaurantPhotoRateLimiter limiter,
                                     MemberRepository members) {
        this.photos = photos; this.limiter = limiter; this.members = members;
    }

    @PostMapping
    public ResponseEntity<byte[]> photo(@PathVariable Long memberId, @Valid @RequestBody RestaurantPhotoRequest request,
                                        HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (!members.existsById(memberId)) throw new MemberNotFoundException();
        limiter.acquire(memberId);
        GooglePlacesPhotoService.PhotoBytes photo = photos.fetch(request.photoName());
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .header("X-Content-Type-Options", "nosniff").contentType(photo.contentType())
                .contentLength(photo.bytes().length).body(photo.bytes());
    }
}
