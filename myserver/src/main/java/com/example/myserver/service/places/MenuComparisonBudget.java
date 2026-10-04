package com.example.myserver.service.places;

import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

/** Shared in-flight provider budget for reviewed-catalog and user-confirmed menu comparisons. */
@Component
public class MenuComparisonBudget {
    private final Semaphore inFlight = new Semaphore(2);
    public boolean tryAcquire() { return inFlight.tryAcquire(); }
    public void release() { inFlight.release(); }
}
