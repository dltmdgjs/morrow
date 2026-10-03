package com.example.myserver.knowledge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Fixed public-knowledge schema: arbitrary user metadata is never accepted by the store. */
final class KnowledgeValidation {
    private KnowledgeValidation() { }

    static String text(String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid knowledge " + field);
        }
        return value;
    }

    static void source(KnowledgeSource source) {
        Objects.requireNonNull(source, "Knowledge source is required");
        sourceId(source.sourceId());
        text(source.title(), "title", 500);
        text(source.organization(), "organization", 300);
        URI url = URI.create(text(source.sourceUrl(), "source URL", 2048));
        if (!"https".equalsIgnoreCase(url.getScheme()) || url.getHost() == null
                || url.getUserInfo() != null || url.getFragment() != null) {
            throw new IllegalArgumentException("Knowledge source URL must be public HTTPS metadata");
        }
        Objects.requireNonNull(source.publishedAt(), "Publication date is required");
        text(source.version(), "version", 100);
        text(source.language(), "language", 20);
        Objects.requireNonNull(source.category(), "Category is required");
        Objects.requireNonNull(source.population(), "Population is required");
        text(source.license(), "license", 2000);
    }

    static void sourceId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{1,100}")) {
            throw new IllegalArgumentException("Invalid knowledge source ID");
        }
    }

    static void hash(String value) {
        if (value == null || !value.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Knowledge fingerprints must be SHA-256 hex");
        }
    }

    static void model(String value) {
        if (value == null || !value.matches("[A-Za-z0-9._:/-]{1,128}")) {
            throw new IllegalArgumentException("Invalid knowledge embedding model");
        }
    }

    static void dimensions(int dimensions) {
        if (dimensions < 1 || dimensions > 16000) {
            throw new IllegalArgumentException("Invalid knowledge embedding dimensions");
        }
    }

    static void vector(float[] vector, int dimensions) {
        dimensions(dimensions);
        if (vector == null || vector.length != dimensions) {
            throw new IllegalArgumentException("Knowledge embedding dimension mismatch");
        }
        double norm = 0;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Knowledge embedding must be finite");
            }
            norm += (double) value * value;
        }
        if (norm == 0) {
            throw new IllegalArgumentException("Knowledge embedding must be nonzero");
        }
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
