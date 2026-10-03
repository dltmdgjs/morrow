package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.*;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

/** Generated, invented prose only: no copyrighted source document is a test fixture. */
final class KnowledgeIngestionFixtures {
    private KnowledgeIngestionFixtures() { }
    static Path pdf(Path directory, String name, String... pages) throws IOException {
        Path file = directory.resolve(name);
        try (var document = new PDDocument()) {
            for (String text : pages) {
                var page = new PDPage(); document.addPage(page);
                try (var content = new PDPageContentStream(document, page)) {
                    content.beginText();
                    content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                    content.setLeading(14); content.newLineAtOffset(50, 740);
                    for (String line : text.split("\n")) { content.showText(line); content.newLine(); }
                    content.endText();
                }
            }
            document.save(file.toFile());
        }
        return file;
    }
    static KnowledgeManifest.Source source(Path file, KnowledgeManifest.Section... sections) throws IOException {
        return new KnowledgeManifest.Source(metadata("test-v1"), "ACTIVE", true,
                "https://example.org/license", "Synthetic test document; permission granted by its author.",
                "https://example.org/source.pdf", file.getFileName().toString(), KnowledgeHashes.file(file),
                List.of(sections));
    }
    static KnowledgeSource metadata(String version) {
        return new KnowledgeSource("TEST_ADULT_GUIDE", "Invented adult movement guide", "Test Organization",
                "https://example.org/guide", LocalDate.of(2026, 1, 1), version, "en",
                KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT, "Test author permission");
    }
    static KnowledgeManifest.Section section(String path, int first, int last) {
        return new KnowledgeManifest.Section(path, first, last, null, null, null);
    }
    static KnowledgeManifest.Source revision(KnowledgeManifest.Source source, String status, boolean allowed,
                                             String checksum, String cache, List<KnowledgeManifest.Section> sections) {
        return new KnowledgeManifest.Source(source.metadata(), status, allowed, source.licenseUrl(),
                source.reviewNote(), source.downloadUrl(), cache, checksum, sections);
    }
}
