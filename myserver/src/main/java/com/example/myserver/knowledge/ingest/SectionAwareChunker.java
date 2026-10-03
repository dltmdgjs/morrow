package com.example.myserver.knowledge.ingest;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import com.example.myserver.knowledge.ChunkDraft;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Section first, sentence packing second, bounded token splitting only for oversized text. */
public final class SectionAwareChunker {
    public static final String VERSION = "section-sentence-cl100k-v2";
    private final Encoding encoding = Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);
    private record Unit(int page, String text) { }
    public int tokens(String text) { return encoding.countTokensOrdinary(text); }
    public List<ChunkDraft> chunk(String fingerprint, SectionAwarePdfParser.ParsedDocument document,
                                 KnowledgeManifest.Chunking config) {
        config.validate(); var result = new ArrayList<ChunkDraft>();
        for (var section : document.sections()) {
            var units = new ArrayList<Unit>();
            for (var page : section.pages()) {
                String normalized = page.text().replaceAll("[ \\t]+", " ").strip();
                for (String sentence : normalized.split("(?<=[.!?。！？])\\s+|\\n\\s*\\n")) {
                    sentence = sentence.strip();
                    if (!sentence.isEmpty()) units.add(new Unit(page.page(), sentence));
                }
            }
            var pending = new ArrayList<Unit>();
            for (Unit unit : units) {
                if (!pending.isEmpty() && !fits(append(pending, unit.text()), config.targetTokens())) {
                    add(result, fingerprint, section.path(), pending, config.maxChunks());
                    pending = overlap(pending, config.overlapTokens());
                }
                String remaining = unit.text();
                while (!remaining.isEmpty()) {
                    // Split against the actual space left after overlap, not an empty chunk.
                    // Otherwise a full-size long-sentence unit silently drops every overlap.
                    int end = boundedPrefix(remaining, pending, config.targetTokens());
                    if (end == 0) throw new IllegalArgumentException("Text cannot fit bounded chunk");
                    pending.add(new Unit(unit.page(), remaining.substring(0, end).strip()));
                    remaining = remaining.substring(end).strip();
                    if (!remaining.isEmpty()) {
                        add(result, fingerprint, section.path(), pending, config.maxChunks());
                        pending = overlap(pending, config.overlapTokens());
                    }
                }
            }
            if (!pending.isEmpty()) add(result, fingerprint, section.path(), pending, config.maxChunks());
        }
        return List.copyOf(result);
    }
    private boolean fits(String text, int limit) { return text.length() <= 4000 && tokens(text) <= limit; }
    private int boundedPrefix(String text, List<Unit> prefix, int limit) {
        if (fits(append(prefix, text), limit)) return text.length();
        int[] points = text.codePoints().toArray(); int low = 0, high = Math.min(points.length, 4000);
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (fits(append(prefix, new String(points, 0, mid)), limit)) low = mid; else high = mid - 1;
        }
        return text.offsetByCodePoints(0, low);
    }
    private ArrayList<Unit> overlap(List<Unit> units, int limit) {
        var tail = new ArrayList<Unit>();
        if (limit == 0) return tail;
        for (int i = units.size() - 1; i >= 0; i--) {
            var candidate = new ArrayList<Unit>(); candidate.add(units.get(i)); candidate.addAll(tail);
            if (tokens(join(candidate)) > limit || join(candidate).length() > 2000) break;
            tail = candidate;
        }
        if (tail.isEmpty()) {
            var last = units.get(units.size() - 1); int[] points = last.text().codePoints().toArray();
            int low = 0, high = points.length;
            while (low < high) {
                int mid = (low + high + 1) / 2;
                String suffix = new String(points, points.length - mid, mid);
                if (tokens(suffix) <= limit && suffix.length() <= 2000) low = mid;
                else high = mid - 1;
            }
            if (low > 0) tail.add(new Unit(last.page(), new String(points, points.length - low, low)));
        }
        return tail;
    }
    private String join(List<Unit> units) { return String.join("\n", units.stream().map(Unit::text).toList()); }
    private String append(List<Unit> units, String text) { return units.isEmpty() ? text : join(units) + "\n" + text; }
    private void add(List<ChunkDraft> chunks, String fingerprint, String section, List<Unit> units, int maximum) {
        if (chunks.size() >= maximum) throw new IllegalArgumentException("Document exceeds bounded chunk count");
        String text = join(units).strip(); String hash = KnowledgeHashes.text(text);
        String id = UUID.nameUUIDFromBytes((fingerprint + "|" + section + "|" + chunks.size() + "|" + hash)
                .getBytes(StandardCharsets.UTF_8)).toString();
        chunks.add(new ChunkDraft(id, section, units.get(0).page(), units.get(units.size() - 1).page(), text, hash));
    }
}
