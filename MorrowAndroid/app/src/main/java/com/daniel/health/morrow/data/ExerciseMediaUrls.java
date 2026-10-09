package com.daniel.health.morrow.data;

import java.net.URI;
import java.util.Locale;

/** URLs for in-app media. Does not weaken the application's cleartext network policy. */
public final class ExerciseMediaUrls {
    private ExerciseMediaUrls() { }

    public static String httpsUrl(String value) {
        String safe = ExerciseGuides.safePublicUrl(value);
        if (safe == null) return null;
        try {
            URI uri = URI.create(safe);
            if (uri.getRawFragment() != null || controls(uri.getPath()) || controls(uri.getQuery())) return null;
            if ("https".equalsIgnoreCase(uri.getScheme())) {
                return uri.getPort() == -1 || uri.getPort() == 443 ? safe : null;
            }
            // Verified official media redirects to this exact HTTPS origin. Never rewrite arbitrary hosts.
            if (!"openapi.kspo.or.kr".equalsIgnoreCase(uri.getHost())
                    || uri.getPort() != -1 && uri.getPort() != 80) return null;
            return "https://" + uri.getHost() + (uri.getRawPath() == null ? "" : uri.getRawPath())
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        } catch (IllegalArgumentException invalid) { return null; }
    }

    public static String videoUrl(String value) {
        String safe = httpsUrl(value);
        return mimeType(safe) == null ? null : safe;
    }

    public static String imageUrl(String value) {
        String safe = httpsUrl(value);
        if (safe == null) return null;
        switch (extension(safe)) {
            case "jpg": case "jpeg": case "png": case "webp": case "gif": return safe;
            default: return null;
        }
    }

    public static String mimeType(String value) {
        String safe = httpsUrl(value);
        if (safe == null) return null;
        switch (extension(safe)) {
            case "mp4": case "m4v": return "video/mp4";
            case "webm": return "video/webm";
            case "mov": return "video/quicktime";
            case "avi": return "video/x-msvideo";
            case "mpeg": case "mpg": return "video/mpeg";
            default: return null;
        }
    }

    private static String extension(String value) {
        String path = URI.create(value).getPath();
        if (path == null || path.endsWith("/")) return "";
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') ? path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    private static boolean controls(String value) {
        return value != null && value.codePoints().anyMatch(Character::isISOControl);
    }
}
