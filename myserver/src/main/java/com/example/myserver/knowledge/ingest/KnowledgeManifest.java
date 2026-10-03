package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.KnowledgeSource;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

/** Operator-reviewed source allowlist, never an upload endpoint or model-controlled input. */
public record KnowledgeManifest(int schemaVersion, Chunking chunking, List<Source> sources) {
    public record Chunking(int targetTokens, int overlapTokens, int maxChunks, int embeddingBatchSize) {
        public void validate() {
            if (targetTokens < 32 || targetTokens > 1000 || overlapTokens < 0
                    || overlapTokens >= targetTokens / 2 || maxChunks < 1 || maxChunks > 1000
                    || embeddingBatchSize < 1 || embeddingBatchSize > 32)
                throw new IllegalArgumentException("Invalid bounded chunking configuration");
        }
    }
    public record Crop(double x, double y, double width, double height) {
        public void validate() {
            if (!Double.isFinite(x + y + width + height) || x < 0 || y < 0 || width <= 0 || height <= 0)
                throw new IllegalArgumentException("Invalid PDF region");
        }
    }
    public record Section(String path, int pageStart, int pageEnd, Crop crop, String startAfter, String endBefore) {
        public void validate() {
            if (path == null || path.isBlank() || path.length() > 500 || pageStart < 1
                    || pageEnd < pageStart || pageEnd - pageStart > 100)
                throw new IllegalArgumentException("Invalid reviewed section");
            if (crop != null) crop.validate();
        }
    }
    public record Source(KnowledgeSource metadata, String status, boolean ingestionAllowed,
                         String licenseUrl, String reviewNote, String downloadUrl,
                         String cacheFile, String sha256, List<Section> sections) {
        public boolean active() { return "ACTIVE".equals(status) && ingestionAllowed; }
        public void requireReviewed() {
            if (!active() || metadata == null || licenseUrl == null || licenseUrl.isBlank()
                    || reviewNote == null || reviewNote.isBlank() || sha256 == null
                    || !sha256.matches("[a-f0-9]{64}") || sections == null || sections.isEmpty())
                throw new IllegalArgumentException("Source is not approved and checksum-pinned for ingestion");
            if (sections.stream().anyMatch(java.util.Objects::isNull))
                throw new IllegalArgumentException("Null reviewed section");
            sections.forEach(Section::validate);
        }
    }
    public static KnowledgeManifest read(Path path) throws IOException {
        if (Files.size(path) > 2_000_000) throw new IOException("Manifest exceeds bounded size");
        var mapper = new ObjectMapper(new YAMLFactory()).registerModule(new JavaTimeModule())
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        KnowledgeManifest manifest = mapper.readValue(path.toFile(), KnowledgeManifest.class);
        if (manifest == null || manifest.schemaVersion != 1 || manifest.chunking == null || manifest.sources == null)
            throw new IllegalArgumentException("Unsupported manifest");
        manifest.chunking.validate();
        var ids = new HashSet<String>();
        for (Source source : manifest.sources) {
            if (source == null || source.metadata == null || source.metadata.sourceId() == null
                    || !source.metadata.sourceId().matches("[A-Z][A-Z0-9_]{2,79}")
                    || !ids.add(source.metadata.sourceId())) throw new IllegalArgumentException("Invalid/duplicate source ID");
            if (source.status == null || !List.of("ACTIVE", "LICENSE_REVIEW", "RETIRED").contains(source.status))
                throw new IllegalArgumentException("Invalid source status");
            if (source.active()) source.requireReviewed();
        }
        return manifest;
    }
    public Source source(String id) {
        return sources.stream().filter(s -> s.metadata.sourceId().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown manifest source"));
    }
    public static Path cachedPath(Path cacheDirectory, Source source) throws IOException {
        if (source.cacheFile == null || source.cacheFile.isBlank() || source.cacheFile.contains("..")
                || Path.of(source.cacheFile).isAbsolute()) throw new IOException("Invalid cache path");
        Path root = cacheDirectory.toRealPath();
        Path file = root.resolve(source.cacheFile).toRealPath();
        if (!file.startsWith(root) || !Files.isRegularFile(file)) throw new IOException("Cache escape rejected");
        return file;
    }
}
