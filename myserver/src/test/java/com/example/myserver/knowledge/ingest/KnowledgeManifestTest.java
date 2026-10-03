package com.example.myserver.knowledge.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.example.myserver.knowledge.ingest.KnowledgeIngestionFixtures.*;
import static org.assertj.core.api.Assertions.*;

class KnowledgeManifestTest {
    @TempDir Path temporary;
    private final KnowledgeManifest.Chunking chunking = new KnowledgeManifest.Chunking(600, 100, 300, 16);

    @Test void readsReviewedManifestAndAllowsReviewOnlyMetadataWithoutCachedPdf() throws Exception {
        Path file = pdf(temporary, "approved.pdf", "Invented reviewed document content for an adult guide.");
        var approved = source(file, section("adults", 1, 1));
        var manifest = KnowledgeManifest.read(write(new KnowledgeManifest(1, chunking, List.of(approved))));
        assertThat(manifest.source("TEST_ADULT_GUIDE")).isEqualTo(approved);
        var blocked = revision(approved, "LICENSE_REVIEW", false, null, null, List.of());
        assertThat(KnowledgeManifest.read(write(new KnowledgeManifest(1, chunking, List.of(blocked))))
                .sources()).containsExactly(blocked);
        assertThatThrownBy(() -> manifest.source("UNKNOWN")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsDuplicateIdsNullEntriesUnknownFieldsAndInvalidSchema() throws Exception {
        Path file = pdf(temporary, "duplicate.pdf", "Invented reviewed document content for manifest validation.");
        var approved = source(file, section("adults", 1, 1));
        for (var manifest : List.of(new KnowledgeManifest(1, chunking, List.of(approved, approved)),
                new KnowledgeManifest(1, chunking, Arrays.asList((KnowledgeManifest.Source) null)),
                new KnowledgeManifest(2, chunking, List.of(approved)))) {
            Path path = write(manifest);
            assertThatThrownBy(() -> KnowledgeManifest.read(path)).isInstanceOf(IllegalArgumentException.class);
        }
        Path path = write(new KnowledgeManifest(1, chunking, List.of(approved)));
        Files.writeString(path, Files.readString(path) + "unreviewedField: true\n");
        assertThatThrownBy(() -> KnowledgeManifest.read(path)).isInstanceOf(java.io.IOException.class);
    }

    @Test void rejectsInvalidChunkingAndMalformedReviewedSections() {
        for (var config : List.of(new KnowledgeManifest.Chunking(31, 0, 1, 1),
                new KnowledgeManifest.Chunking(1001, 100, 1, 1), new KnowledgeManifest.Chunking(100, 50, 1, 1),
                new KnowledgeManifest.Chunking(100, -1, 1, 1), new KnowledgeManifest.Chunking(100, 10, 0, 1),
                new KnowledgeManifest.Chunking(100, 10, 1001, 1), new KnowledgeManifest.Chunking(100, 10, 1, 33)))
            assertThatThrownBy(config::validate).isInstanceOf(IllegalArgumentException.class);
        for (var selected : List.of(section("", 1, 1), section("adult", 0, 1), section("adult", 2, 1),
                section("adult", 1, 103), new KnowledgeManifest.Section("adult", 1, 1,
                        new KnowledgeManifest.Crop(Double.NaN, 0, 10, 10), null, null)))
            assertThatThrownBy(selected::validate).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void confinesCachedPdfToItsRealDirectoryIncludingSymlinkTargets() throws Exception {
        Path cache = Files.createDirectory(temporary.resolve("cache"));
        Path file = pdf(cache, "approved.pdf", "Invented cache path testing text for an adult guide.");
        var approved = source(file, section("adults", 1, 1));
        assertThat(KnowledgeManifest.cachedPath(cache, approved)).isEqualTo(file.toRealPath());
        Path outside = pdf(temporary, "outside.pdf", "Invented outside directory content that should be inaccessible.");
        Files.createSymbolicLink(cache.resolve("escaped.pdf"), outside);
        for (String name : List.of("../outside.pdf", outside.toString(), "escaped.pdf")) {
            var invalid = revision(approved, "ACTIVE", true, approved.sha256(), name, approved.sections());
            assertThatThrownBy(() -> KnowledgeManifest.cachedPath(cache, invalid)).isInstanceOf(java.io.IOException.class);
        }
    }

    private Path write(KnowledgeManifest manifest) throws Exception {
        Path path = temporary.resolve("manifest.yml");
        new ObjectMapper(new YAMLFactory()).registerModule(new JavaTimeModule()).writeValue(path.toFile(), manifest);
        return path;
    }
}
