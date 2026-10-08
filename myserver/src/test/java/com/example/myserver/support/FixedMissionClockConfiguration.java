package com.example.myserver.support;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Imported only by isolated mission HTTP fixtures; no runtime clock replacement. */
@TestConfiguration(proxyBeanMethods = false)
public class FixedMissionClockConfiguration {
    public static final LocalDate TODAY = LocalDate.of(2026, 10, 9);
    public static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Bean @Primary
    Clock missionFixtureClock() { return Clock.fixed(TODAY.atTime(12, 0).atZone(SEOUL).toInstant(), SEOUL); }
}
