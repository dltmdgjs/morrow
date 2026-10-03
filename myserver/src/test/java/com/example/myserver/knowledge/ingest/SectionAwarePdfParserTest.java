package com.example.myserver.knowledge.ingest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.example.myserver.knowledge.ingest.KnowledgeIngestionFixtures.*;
import static org.assertj.core.api.Assertions.*;

class SectionAwarePdfParserTest {
    @TempDir Path temporary;
    private final SectionAwarePdfParser parser = new SectionAwarePdfParser();

    @Test void selectsOnlyReviewedSectionsAndRetainsPhysicalPageNumbers() throws Exception {
        Path file = pdf(temporary, "selection.pdf", "Adult activity is described in this invented paragraph.",
                "Excluded special-population content must never become a chunk.",
                "General movement has another invented explanatory paragraph.");
        var result = parser.parse(file, source(file, section("adults/start", 1, 1), section("adults/more", 3, 3)));
        assertThat(result.pageCount()).isEqualTo(3);
        assertThat(result.sections()).extracting(SectionAwarePdfParser.ParsedSection::path)
                .containsExactly("adults/start", "adults/more");
        assertThat(result.sections().get(1).pages().get(0).page()).isEqualTo(3);
        assertThat(result.sections().toString()).doesNotContain("Excluded special-population");
    }

    @Test void honorsReviewedCropAndLiteralStartAndEndMarkers() throws Exception {
        Path file = pdf(temporary, "crop.pdf", "Header excluded by crop.\nBEGIN Adult prose within the selected region is included. END\nBottom excluded by crop.");
        var selected = new KnowledgeManifest.Section("adults/region", 1, 1,
                new KnowledgeManifest.Crop(45, 58, 520, 14), "BEGIN", "END");
        var result = parser.parse(file, source(file, selected));
        assertThat(result.sections().get(0).pages().get(0).text())
                .isEqualTo("Adult prose within the selected region is included.");
    }

    @Test void rejectsUnreviewedChecksumBeforeExtracting() throws Exception {
        Path file = pdf(temporary, "checksum.pdf", "Invented adult activity text for checksum validation.");
        var reviewed = source(file, section("adults", 1, 1));
        Files.writeString(file, "changed bytes");
        assertThatThrownBy(() -> parser.parse(file, reviewed)).isInstanceOf(java.io.IOException.class)
                .hasMessageContaining("checksum");
    }

    @Test void rejectsLicenseReviewOrMissingExplicitPermission() throws Exception {
        Path file = pdf(temporary, "license.pdf", "Invented adult activity text for permission validation.");
        var active = source(file, section("adults", 1, 1));
        for (var blocked : List.of(revision(active, "LICENSE_REVIEW", false, active.sha256(), active.cacheFile(), active.sections()),
                revision(active, "ACTIVE", false, active.sha256(), active.cacheFile(), active.sections()))) {
            assertThatThrownBy(() -> parser.parse(file, blocked)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void rejectsTableHeadingAndTooShortUnreliableExtraction() throws Exception {
        Path table = pdf(temporary, "table.pdf", "Table 3: invented numeric requirements\nValue 100 200 300");
        assertThatThrownBy(() -> parser.parse(table, source(table, section("adults", 1, 1))))
                .isInstanceOf(java.io.IOException.class).hasMessageContaining("table");
        Path empty = pdf(temporary, "empty.pdf", "Too short");
        assertThatThrownBy(() -> parser.parse(empty, source(empty, section("adults", 1, 1))))
                .isInstanceOf(java.io.IOException.class).hasMessageContaining("Unreliable");
    }

    @Test void rejectsMissingMarkersAndSelectionsOutsideDocument() throws Exception {
        Path file = pdf(temporary, "bounds.pdf", "Invented adult text with no matching section marker present.");
        var cases = List.of(section("missing-page", 2, 2),
                new KnowledgeManifest.Section("bad-crop", 1, 1, new KnowledgeManifest.Crop(600, 0, 100, 100), null, null),
                new KnowledgeManifest.Section("bad-start", 1, 1, null, "MISSING", null),
                new KnowledgeManifest.Section("bad-end", 1, 1, null, null, "MISSING"));
        for (var selected : cases) assertThatThrownBy(() -> parser.parse(file, source(file, selected)))
                .isInstanceOf(java.io.IOException.class);
    }
}
