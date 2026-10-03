package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.junit.jupiter.api.Test;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.*;

class RestaurantPhotoRateLimiterTest {
    @Test void independentMemberPhotoQuotaResetsAfterOneMinute() {
        AtomicLong now = new AtomicLong(); RestaurantPhotoRateLimiter limiter = new RestaurantPhotoRateLimiter(now::get);
        for (int i = 0; i < 20; i++) limiter.acquire(1);
        assertThatThrownBy(() -> limiter.acquire(1)).isInstanceOf(ApiException.class);
        limiter.acquire(2); now.set(TimeUnit.MINUTES.toNanos(1)); limiter.acquire(1);
    }
    @Test void globalPhotoQuotaPreventsManyMembersExceedingBudget() {
        RestaurantPhotoRateLimiter limiter = new RestaurantPhotoRateLimiter(() -> 0);
        for (int i = 0; i < 200; i++) limiter.acquire(i);
        assertThatThrownBy(() -> limiter.acquire(201)).isInstanceOf(ApiException.class);
    }
}
