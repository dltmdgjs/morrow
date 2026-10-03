package com.example.myserver.service;

import java.math.BigInteger;

public final class LevelPolicy {
    public static final long FIRST_LEVEL_XP = 100;
    public static final long PER_LEVEL_INCREASE = 20;
    private LevelPolicy() {}

    /** Binary search avoids an unbounded loop and remains exact for very large long XP values. */
    public static Level calculate(long totalXp) {
        if (totalXp < 0) throw new IllegalArgumentException("XP must not be negative");
        int low = 1;
        int high = Integer.MAX_VALUE;
        while (low < high) {
            int middle = low + (int) (((long) high - low + 1) / 2);
            if (thresholdAtMost(middle, totalXp)) low = middle;
            else high = middle - 1;
        }
        long threshold = threshold(low).longValueExact();
        return new Level(low, totalXp - threshold, FIRST_LEVEL_XP + PER_LEVEL_INCREASE * (low - 1L));
    }

    private static boolean thresholdAtMost(int level, long totalXp) {
        return threshold(level).compareTo(BigInteger.valueOf(totalXp)) <= 0;
    }
    private static BigInteger threshold(int level) {
        BigInteger completed = BigInteger.valueOf(level - 1L);
        return completed.multiply(BigInteger.valueOf(FIRST_LEVEL_XP)).add(
                completed.multiply(completed.subtract(BigInteger.ONE))
                        .multiply(BigInteger.valueOf(PER_LEVEL_INCREASE)).divide(BigInteger.TWO));
    }
    public record Level(int level, long currentXp, long xpForNextLevel) {}
}
