package com.daniel.health.morrow.data;

import java.net.URI;
import java.net.URISyntaxException;

/** Allow a normal HTTPS browser destination, never credentials, executable schemes or intent URIs. */
public final class MenuSourceLinks {
    private MenuSourceLinks() { }
    public static String safeUrl(String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) return null;
        try {
            URI uri = new URI(candidate.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.isOpaque()
                    || uri.getHost() == null || uri.getHost().isEmpty() || uri.getRawUserInfo() != null
                    || uri.getPort() != -1 && uri.getPort() != 443) return null;
            return uri.toASCIIString();
        } catch (URISyntaxException | IllegalArgumentException invalid) { return null; }
    }
    public static String host(String candidate) {
        String safe = safeUrl(candidate);
        return safe == null ? "" : URI.create(safe).getHost();
    }
}
