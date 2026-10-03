package com.example.myserver.dto.places;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Resource identifier only; URLs, query strings, encoded paths and traversal are never accepted. */
public record RestaurantPhotoRequest(
        @NotBlank @Size(max = 4096)
        @Pattern(regexp = RestaurantPhotoRequest.PHOTO_NAME_PATTERN, message = "올바른 식당 사진 정보가 필요합니다.")
        String photoName) {
    public static final String PHOTO_NAME_PATTERN = "places/[A-Za-z0-9_-]{1,512}/photos/[A-Za-z0-9_-]{1,3570}";

    public static boolean validName(String name) {
        return name != null && name.length() <= 4096 && name.matches(PHOTO_NAME_PATTERN);
    }
}
