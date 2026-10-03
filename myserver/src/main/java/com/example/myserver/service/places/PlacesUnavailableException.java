package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.springframework.http.HttpStatus;

public final class PlacesUnavailableException extends ApiException {
    public PlacesUnavailableException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, "주변 식당 검색을 사용할 수 없습니다. Google Maps에서 직접 검색해 주세요.");
    }
}
