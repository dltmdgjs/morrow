package com.example.myserver.service;

import java.math.BigInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class LevelPolicyTest {
    @Test void exactBoundariesAndMultipleLevels() {
        assertThat(LevelPolicy.calculate(0)).isEqualTo(new LevelPolicy.Level(1, 0, 100));
        assertThat(LevelPolicy.calculate(99)).isEqualTo(new LevelPolicy.Level(1, 99, 100));
        assertThat(LevelPolicy.calculate(100)).isEqualTo(new LevelPolicy.Level(2, 0, 120));
        assertThat(LevelPolicy.calculate(219)).isEqualTo(new LevelPolicy.Level(2, 119, 120));
        assertThat(LevelPolicy.calculate(220)).isEqualTo(new LevelPolicy.Level(3, 0, 140));
        assertThat(LevelPolicy.calculate(420)).isEqualTo(new LevelPolicy.Level(4, 60, 160));
        assertThat(LevelPolicy.calculate(670)).isEqualTo(new LevelPolicy.Level(5, 150, 180));
    }
    @Test void maximumLongXpRemainsExactAndBounded() {
        var result = LevelPolicy.calculate(Long.MAX_VALUE);
        BigInteger n = BigInteger.valueOf(result.level() - 1L);
        BigInteger threshold = n.multiply(BigInteger.valueOf(LevelPolicy.FIRST_LEVEL_XP)).add(
                n.multiply(n.subtract(BigInteger.ONE)).multiply(BigInteger.valueOf(LevelPolicy.PER_LEVEL_INCREASE))
                        .divide(BigInteger.TWO));
        assertThat(threshold.add(BigInteger.valueOf(result.currentXp()))).isEqualTo(BigInteger.valueOf(Long.MAX_VALUE));
        assertThat(result.currentXp()).isBetween(0L, result.xpForNextLevel() - 1);
    }
    @Test void negativeXpIsRejected() {
        assertThatThrownBy(() -> LevelPolicy.calculate(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
