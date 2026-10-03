package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.springframework.http.HttpStatus;

/** Never include external URLs, photo resource names, credentials or provider bodies. */
public final class RestaurantPhotoUnavailableException extends ApiException {
    public RestaurantPhotoUnavailableException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, "식당 사진을 지금 불러올 수 없어요. 식당 정보는 계속 확인할 수 있습니다.");
    }
}
