package com.example.myserver.dto.places;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;

/** Request-scoped location only: never persisted or passed to the chat/AI pipeline. */
public record NearbyRestaurantsRequest(
        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
        @Min(100) @Max(5000) Integer radiusMeters,
        @Min(1) @Max(10) Integer maxResults,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer mealGuidanceConsentVersion) {
    public NearbyRestaurantsRequest(BigDecimal latitude, BigDecimal longitude, Integer radiusMeters, Integer maxResults) {
        this(latitude, longitude, radiusMeters, maxResults, null);
    }
    public int effectiveRadius() { return radiusMeters == null ? 1500 : radiusMeters; }
    public int effectiveMaxResults() { return maxResults == null ? 10 : maxResults; }
    /** Only these location fields may cross the Google adapter boundary. */
    public NearbyRestaurantsRequest locationOnly() {
        return new NearbyRestaurantsRequest(latitude, longitude, radiusMeters, maxResults);
    }
}
