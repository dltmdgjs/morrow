package com.example.myserver.service.places;

import com.example.myserver.exception.ApiException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Separate paid-comparison budget. Search never consumes it or depends on it. */
@Component
public class MenuComparisonRateLimiter {
    private final Map<Long, Window> members = new HashMap<>();
    private final LongSupplier ticker;
    private Window global;
    public MenuComparisonRateLimiter() { this(System::nanoTime); }
    MenuComparisonRateLimiter(LongSupplier ticker) { this.ticker = ticker; }
    public synchronized void acquire(long memberId) {
        long now = ticker.getAsLong(), minute = TimeUnit.MINUTES.toNanos(1);
        members.values().removeIf(window -> now - window.start >= minute);
        if (global == null || now - global.start >= minute) global = new Window(now);
        if (global.count >= 30 || !members.containsKey(memberId) && members.size() >= 1000) reject();
        Window member = members.computeIfAbsent(memberId, ignored -> new Window(now));
        if (member.count >= 3) reject();
        member.count++; global.count++;
    }
    private static void reject() {
        throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "메뉴 비교 요청이 잠시 많아요. 식당은 계속 둘러볼 수 있어요.");
    }
    private static final class Window { final long start; int count; Window(long value) { start = value; } }
}
