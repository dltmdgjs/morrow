package com.daniel.health.morrow.data;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static com.daniel.health.morrow.data.CurrentLocationAttempt.Outcome.*;
import static org.junit.Assert.*;

/** Synthetic coordinates and monotonic times only; no Android SDK, GPS, API keys or HTTP calls. */
public final class CurrentLocationAttemptTest {
    private static final long NOW = 100_000_000_000L;
    private static CurrentLocationAttempt.Fix current() {
        return new CurrentLocationAttempt.Fix(37.5, 127.0, NOW);
    }

    @Test public void fusedNullDoesNotPreventGpsSuccess() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "gps"));
        assertEquals(WAITING, attempt.complete("fused", null, NOW));
        assertEquals(ACCEPTED, attempt.complete("gps", current(), NOW));
    }

    @Test public void staleAndInvalidProviderResultsLeaveAnotherProviderAvailable() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "network", "gps"));
        assertEquals(WAITING, attempt.complete("fused", new CurrentLocationAttempt.Fix(37.5, 127, NOW - 60_000_000_001L), NOW));
        assertEquals(WAITING, attempt.complete("network", new CurrentLocationAttempt.Fix(Double.NaN, 127, NOW), NOW));
        assertEquals(ACCEPTED, attempt.complete("gps", current(), NOW));
    }

    @Test public void futureTimestampCannotBecomeCurrentLocation() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "gps"));
        assertEquals(WAITING, attempt.complete("fused", new CurrentLocationAttempt.Fix(37.5, 127, NOW + 1), NOW));
        assertEquals(ACCEPTED, attempt.complete("gps", current(), NOW));
    }

    @Test public void allProvidersFailOnlyAfterLastCompletion() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "network", "gps"));
        assertEquals(WAITING, attempt.complete("fused", null, NOW));
        assertEquals(WAITING, attempt.complete("network", null, NOW));
        assertEquals(EXHAUSTED, attempt.complete("gps", null, NOW));
        assertEquals(IGNORED, attempt.complete("gps", current(), NOW));
    }

    @Test public void foregroundStopOrDeadlineIgnoresLateValidLocations() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "gps"));
        attempt.cancel();
        assertEquals(IGNORED, attempt.complete("gps", current(), NOW));
        assertEquals(IGNORED, attempt.complete("fused", current(), NOW));
    }

    @Test public void twoSuccessfulProvidersProduceOnlyOneAcceptedFix() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "gps"));
        assertEquals(ACCEPTED, attempt.complete("gps", current(), NOW));
        assertEquals(IGNORED, attempt.complete("fused", current(), NOW));
        assertEquals(IGNORED, attempt.complete("gps", current(), NOW));
    }

    @Test public void duplicateAndUnknownCallbacksDoNotConsumeOtherProviders() {
        CurrentLocationAttempt attempt = new CurrentLocationAttempt(Arrays.asList("fused", "gps"));
        assertEquals(IGNORED, attempt.complete("unknown", current(), NOW));
        assertEquals(WAITING, attempt.complete("fused", null, NOW));
        assertEquals(IGNORED, attempt.complete("fused", current(), NOW));
        assertEquals(ACCEPTED, attempt.complete("gps", current(), NOW));
    }

    @Test public void recognizedProvidersAreNotFilteredByLocationPrecisionAndUnsupportedProvidersAreIgnored() {
        assertEquals(Arrays.asList("fused", "network", "gps"),
                CurrentLocationAttempt.providers(Arrays.asList("gps", "passive", "network", "fused", "fused")));
        assertEquals(Collections.singletonList("gps"), CurrentLocationAttempt.providers(Collections.singletonList("gps")));
        assertTrue(CurrentLocationAttempt.providers(Collections.singletonList("passive")).isEmpty());
        assertTrue(CurrentLocationAttempt.providers(null).isEmpty());
    }

    @Test public void acceptsAgeBoundaryAndRejectsMissingTimestampOrInvalidCoordinates() {
        assertTrue(CurrentLocationAttempt.isUsable(new CurrentLocationAttempt.Fix(-90, 180, NOW - 60_000_000_000L), NOW));
        assertFalse(CurrentLocationAttempt.isUsable(new CurrentLocationAttempt.Fix(37.5, 127, 0), NOW));
        assertFalse(CurrentLocationAttempt.isUsable(new CurrentLocationAttempt.Fix(90.01, 127, NOW), NOW));
        assertFalse(CurrentLocationAttempt.isUsable(new CurrentLocationAttempt.Fix(37.5, -180.01, NOW), NOW));
        assertFalse(CurrentLocationAttempt.isUsable(new CurrentLocationAttempt.Fix(37.5, Double.POSITIVE_INFINITY, NOW), NOW));
        assertFalse(CurrentLocationAttempt.isUsable(null, NOW));
    }
}
