package com.example.myserver.service.mission;

import java.util.concurrent.atomic.AtomicInteger;

/** Counts actual provider dispatch observations, not merely intended attempts. */
public final class MissionGenerationMetrics {
    private final AtomicInteger providerCalls = new AtomicInteger();
    private int regenerationCalls;
    private int validationRejects;
    public void providerCall() { providerCalls.incrementAndGet(); }
    public void regenerationCall() { regenerationCalls++; }
    public void validationReject() { validationRejects++; }
    public int providerCalls() { return providerCalls.get(); }
    public int regenerationCalls() { return regenerationCalls; }
    public int validationRejects() { return validationRejects; }
}
