package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Photos have a separate bounded budget: opening a photo never consumes a search request. */
@Component
public class RestaurantPhotoRateLimiter {
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    private final Map<Long, Window> members = new HashMap<>();
    private final LongSupplier ticker;
    private Window global;

    public RestaurantPhotoRateLimiter() { this(System::nanoTime); }
    RestaurantPhotoRateLimiter(LongSupplier ticker) { this.ticker = ticker; }

    public synchronized void acquire(long memberId) {
        long now = ticker.getAsLong();
        members.values().removeIf(value -> now - value.started >= WINDOW);
        if (global == null || now - global.started >= WINDOW) global = new Window(now);
        if (global.count >= 200 || !members.containsKey(memberId) && members.size() >= 1000) reject();
        Window member = members.computeIfAbsent(memberId, ignored -> new Window(now));
        if (member.count >= 20) reject();
        member.count++; global.count++;
    }

    private static void reject() {
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "사진 요청이 잠시 많아요. 1분 뒤 다시 시도해 주세요.");
    }

    private static final class Window {
        final long started;
        int count;
        Window(long started) { this.started = started; }
    }
}
