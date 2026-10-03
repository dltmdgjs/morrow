package com.example.myserver.dto.places;

import java.util.List;

public record NearbyRestaurantsResponse(String provider, String attribution, String ranking,
                                        List<Restaurant> restaurants) {
    public record Restaurant(String placeId, String name, String address, double latitude, double longitude,
                             long distanceMeters, String googleMapsUri, List<Attribution> attributions, List<String> types,
                             Double rating, Integer userRatingCount, List<Photo> photos) {
        public Restaurant(String placeId, String name, String address, double latitude, double longitude,
                          long distanceMeters, String googleMapsUri, List<Attribution> attributions, List<String> types) {
            this(placeId, name, address, latitude, longitude, distanceMeters, googleMapsUri, attributions,
                    types, null, null, List.of());
        }
        public Restaurant(String placeId, String name, String address, double latitude, double longitude,
                          long distanceMeters, String googleMapsUri, List<Attribution> attributions) {
            this(placeId, name, address, latitude, longitude, distanceMeters, googleMapsUri, attributions, List.of());
        }
    }
    public record Attribution(String provider, String providerUri) { }
    /** Ephemeral Google resource metadata: neither this name nor downloaded photos may be persisted. */
    public record Photo(String photoName, List<PhotoAuthor> authorAttributions, String googleMapsUri) { }
    public record PhotoAuthor(String displayName, String uri) { }
}
