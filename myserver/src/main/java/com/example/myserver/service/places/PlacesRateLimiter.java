package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Single-process protective limits; distributed deployments need a shared gateway quota too. */
@Component
public class PlacesRateLimiter {
    private static final long WINDOW = TimeUnit.MINUTES.toNanos(1);
    private final Map<Long, Window> members = new HashMap<>();
    private final LongSupplier ticker;
    private Window global;

    public PlacesRateLimiter() { this(System::nanoTime); }
    PlacesRateLimiter(LongSupplier ticker) { this.ticker = ticker; }

    public synchronized void acquire(long memberId) {
        long now = ticker.getAsLong();
        members.values().removeIf(value -> now - value.started >= WINDOW);
        if (global == null || now - global.started >= WINDOW) global = new Window(now);
        if (global.count >= 100 || !members.containsKey(memberId) && members.size() >= 1000) reject();
        Window member = members.computeIfAbsent(memberId, ignored -> new Window(now));
        if (member.count >= 10) reject();
        member.count++; global.count++;
    }

    private static void reject() {
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "식당 검색이 잠시 많아요. 1분 뒤 다시 시도해 주세요.");
    }

    private static final class Window {
        final long started;
        int count;
        Window(long started) { this.started = started; }
    }
}
