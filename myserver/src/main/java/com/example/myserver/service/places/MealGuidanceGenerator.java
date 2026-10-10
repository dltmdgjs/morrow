package com.example.myserver.service.places;

/** Exactly one bounded provider attempt; implementations must not retry or log health payloads. */
public interface MealGuidanceGenerator {
    String generate(MealGuidanceInput input);
}
