package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.junit.jupiter.api.Test;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.*;

class PlacesRateLimiterTest {
    @Test void memberQuotaResetsAfterOneMinute() {
        AtomicLong now = new AtomicLong(); PlacesRateLimiter limiter = new PlacesRateLimiter(now::get);
        for (int i = 0; i < 10; i++) limiter.acquire(1);
        assertThatThrownBy(() -> limiter.acquire(1)).isInstanceOf(ApiException.class);
        limiter.acquire(2); now.set(TimeUnit.MINUTES.toNanos(1)); limiter.acquire(1);
    }
    @Test void globalQuotaPreventsManyMembersFromExceedingBudget() {
        PlacesRateLimiter limiter = new PlacesRateLimiter(() -> 0);
        for (int i = 0; i < 100; i++) limiter.acquire(i);
        assertThatThrownBy(() -> limiter.acquire(200)).isInstanceOf(ApiException.class);
    }
}
