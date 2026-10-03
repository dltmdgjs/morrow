package com.daniel.health.morrow.data;

/** App choices within the existing server's 100–5,000m contract. No location is retained. */
public final class NearbySearchRadius {
    public static final int DEFAULT_METERS = 1500;
    private static final int[] METERS = {100, 300, 500, 1000, 1500, 3000, 5000};
    private static final String[] LABELS = {"100m", "300m", "500m", "1km", "1.5km", "3km", "5km"};

    private NearbySearchRadius() { }

    public static int[] optionsMeters() { return METERS.clone(); }
    public static String[] labels() { return LABELS.clone(); }
    public static String label(int meters) { return LABELS[indexOf(meters)]; }
    public static int indexOf(int meters) {
        for (int i = 0; i < METERS.length; i++) if (METERS[i] == meters) return i;
        throw new IllegalArgumentException("Unsupported nearby search radius");
    }
}
