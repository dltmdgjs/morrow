package com.daniel.health.morrow.data;

import java.net.URI;
import java.net.URLEncoder;
import java.io.UnsupportedEncodingException;
import java.util.Locale;

/** Strict external-link boundary. No coordinates, intents, credentials or arbitrary web origins. */
public final class MapLinks {
    private MapLinks() { }

    public static boolean isGoogleMapsHttps(String value) {
        if (value == null || value.isEmpty() || value.length() > 8192 || value.indexOf('\\') >= 0) return false;
        for (int i = 0; i < value.length(); i++) if (Character.isISOControl(value.charAt(i))) return false;
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || uri.getHost() == null || uri.getPort() != -1 && uri.getPort() != 443) return false;
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath();
            if (path == null) path = "";
            // Reject path normalization tricks and encoded slash/backslash redirect boundaries.
            for (String part : path.split("/", -1)) if (".".equals(part) || "..".equals(part)) return false;
            String rawPath = uri.getRawPath() == null ? "" : uri.getRawPath().toLowerCase(Locale.ROOT);
            if (rawPath.contains("%2f") || rawPath.contains("%5c") || rawPath.contains("%25")) return false;
            if ("maps.google.com".equals(host)) return path.isEmpty() || "/".equals(path)
                    || "/maps".equals(path) || path.startsWith("/maps/");
            return ("www.google.com".equals(host) || "google.com".equals(host))
                    && ("/maps".equals(path) || path.startsWith("/maps/"));
        } catch (Exception invalid) { return false; }
    }

    public static String nearbySearch() {
        return "https://www.google.com/maps/search/?api=1&query=restaurants+near+me";
    }

    public static String placeSearch(String name, String address, String placeId) {
        String query = ((name == null ? "" : name.trim()) + " " + (address == null ? "" : address.trim())).trim();
        if (query.isEmpty()) query = "restaurant";
        String link = "https://www.google.com/maps/search/?api=1&query=" + encode(query);
        if (placeId != null && !placeId.trim().isEmpty()) link += "&query_place_id=" + encode(placeId.trim());
        return link;
    }

    public static String forPlace(String supplied, String name, String address, String placeId) {
        return isGoogleMapsHttps(supplied) ? supplied : placeSearch(name, address, placeId);
    }

    private static String encode(String value) {
        // The Charset overload is newer than minSdk; UTF-8 by name is available on every supported API.
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }
}
