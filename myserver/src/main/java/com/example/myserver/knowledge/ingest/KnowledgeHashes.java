package com.example.myserver.knowledge.ingest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class KnowledgeHashes {
    private KnowledgeHashes() { }
    public static String text(String value) { return HexFormat.of().formatHex(digest().digest(value.getBytes(StandardCharsets.UTF_8))); }
    public static String file(Path path) throws IOException {
        if (Files.size(path) > 50_000_000) throw new IOException("PDF exceeds 50 MB ingestion limit");
        var digest = digest();
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = input.read(buffer)) != -1) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
