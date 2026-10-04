package com.example.myserver.dto.places;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.util.List;

/** A separate opt-in purpose. Clients cannot supply health data or Google content to this endpoint. */
public record MenuComparisonRequest(
        @NotNull @Size(min = 1, max = 60) List<@NotNull @Pattern(regexp = "[0-9a-f]{64}") String> menuRefs,
        @NotNull @Min(1) @Max(1) Integer consentVersion) {
    @JsonAnySetter public void rejectExtraField(String ignoredName, Object ignoredValue) {
        throw new IllegalArgumentException("Unsupported menu comparison field");
    }
}
