package com.example.myserver.service.places;

/** Shared finite bounds for full franchise menus; these do not relax provenance or approval checks. */
final class OfficialMenuCatalogLimits {
    static final int MAX_MENUS_PER_BRANCH = 200;
    static final int MAX_PROJECTED_ENTRIES = 10_000;
    static final int MAX_LEGACY_ENTRIES = 500;

    private OfficialMenuCatalogLimits() {}
}
