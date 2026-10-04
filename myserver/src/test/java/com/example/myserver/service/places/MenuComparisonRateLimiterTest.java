package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MenuComparisonRateLimiterTest {
    @Test void fourthMemberRequestIsRejectedAndOtherMembersKeepTheirOwnBudget() {
        var limiter = new MenuComparisonRateLimiter(() -> 0L);
        for (int i = 0; i < 3; i++) limiter.acquire(1L);
        assertThatThrownBy(() -> limiter.acquire(1L)).isInstanceOf(ApiException.class);
        assertThatCode(() -> limiter.acquire(2L)).doesNotThrowAnyException();
    }

    @Test void globalBudgetRejectsEvenANewMember() {
        var limiter = new MenuComparisonRateLimiter(() -> 0L);
        for (long id = 1; id <= 30; id++) limiter.acquire(id);
        assertThatThrownBy(() -> limiter.acquire(31L)).isInstanceOf(ApiException.class);
    }

    @Test void monotonicMinuteBoundaryReopensBothBudgetsWithoutSleeping() {
        AtomicLong now = new AtomicLong();
        var limiter = new MenuComparisonRateLimiter(now::get);
        for (int i = 0; i < 3; i++) limiter.acquire(1L);
        now.set(TimeUnit.MINUTES.toNanos(1) - 1);
        assertThatThrownBy(() -> limiter.acquire(1L)).isInstanceOf(ApiException.class);
        now.incrementAndGet();
        for (int i = 0; i < 3; i++) assertThatCode(() -> limiter.acquire(1L)).doesNotThrowAnyException();
    }
}
