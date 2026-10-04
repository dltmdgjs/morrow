package com.example.myserver.service.places;

/** Receives a purpose-specific projection, not Member/Entry/Places DTOs. No tools or additional lookups. */
public interface MenuComparisonGenerator {
    String generate(MenuComparisonInput input);
}
