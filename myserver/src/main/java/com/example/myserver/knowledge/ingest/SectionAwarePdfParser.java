package com.example.myserver.knowledge.ingest;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Reviewed chapter/section/page regions only. No OCR or reconstructed numeric tables. */
public final class SectionAwarePdfParser {
    public record PageText(int page, String text) { }
    public record ParsedSection(String path, List<PageText> pages) { }
    public record ParsedDocument(int pageCount, List<ParsedSection> sections) { }
    public ParsedDocument parse(Path file, KnowledgeManifest.Source source) throws IOException {
        source.requireReviewed();
        if (!KnowledgeHashes.file(file).equals(source.sha256()))
            throw new IOException("PDF checksum differs: review section selection before reindexing");
        try (var pdf = Loader.loadPDF(file.toFile())) {
            if (pdf.isEncrypted() || pdf.getNumberOfPages() > 2000)
                throw new IOException("Unsupported encrypted or oversized document");
            List<ParsedSection> sections = new ArrayList<>();
            for (var selected : source.sections()) {
                if (selected.pageEnd() > pdf.getNumberOfPages()) throw new IOException("Reviewed page outside document");
                var pages = new ArrayList<PageText>();
                for (int page = selected.pageStart(); page <= selected.pageEnd(); page++) {
                    String text;
                    if (selected.crop() == null) {
                        var stripper = new PDFTextStripper(); stripper.setSortByPosition(true);
                        stripper.setStartPage(page); stripper.setEndPage(page); text = stripper.getText(pdf);
                    } else {
                        var crop = selected.crop(); var box = pdf.getPage(page - 1).getCropBox();
                        if (crop.x() + crop.width() > box.getWidth() || crop.y() + crop.height() > box.getHeight())
                            throw new IOException("Reviewed PDF crop outside page");
                        var stripper = new PDFTextStripperByArea(); stripper.setSortByPosition(true);
                        stripper.addRegion("narrative", new Rectangle2D.Double(crop.x(), crop.y(), crop.width(), crop.height()));
                        stripper.extractRegions(pdf.getPage(page - 1)); text = stripper.getTextForRegion("narrative");
                    }
                    text = text.replace('\u00a0', ' ').replace("\r", "").strip();
                    if (page == selected.pageStart() && selected.startAfter() != null) {
                        int start = text.indexOf(selected.startAfter());
                        if (start < 0) throw new IOException("Reviewed section start marker missing");
                        text = text.substring(start + selected.startAfter().length()).strip();
                    }
                    if (page == selected.pageEnd() && selected.endBefore() != null) {
                        int end = text.indexOf(selected.endBefore());
                        if (end < 0) throw new IOException("Reviewed section end marker missing");
                        text = text.substring(0, end).strip();
                    }
                    if (text.length() < 20 || text.indexOf('\ufffd') >= 0)
                        throw new IOException("Unreliable or empty PDF text: manual review required");
                    if (text.lines().anyMatch(line -> line.strip().matches("(?i)^(table|표)\\s*\\d.*")))
                        throw new IOException("Numeric table must be excluded explicitly");
                    pages.add(new PageText(page, text));
                }
                sections.add(new ParsedSection(selected.path(), List.copyOf(pages)));
            }
            return new ParsedDocument(pdf.getNumberOfPages(), List.copyOf(sections));
        }
    }
}
