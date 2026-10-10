package com.example.myserver.service;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Application-reviewed label corrections, not official nutrition revisions or
 * a volume-to-mass conversion. Never mutates managed masters or historical rows.
 * Only a reviewed source key AND its unchanged full stored value fingerprint apply.
 */
@Component
public class FoodCatalogPolicy {
    public static final String SOURCE_DATASET = "food-db-v1";
    private static final String RESOURCE = "data/food-catalog-review-v1.json";
    private final boolean enabled;
    private final String version;
    private final Map<Long, UnitCorrection> corrections;
    private final Map<Long, DuplicateAlias> aliases;
    private final Set<Long> reviewedRows;

    @Autowired
    public FoodCatalogPolicy(ObjectMapper mapper,
            @Value("${food-master.review.enabled:true}") boolean enabled) {
        this(enabled ? read(mapper) : null, enabled);
    }

    /** Explicit synthetic policy constructor for isolated tests. */
    public FoodCatalogPolicy(List<UnitCorrection> corrections, List<DuplicateAlias> aliases) {
        this(new CatalogDocument(1, "synthetic-review-v1", SOURCE_DATASET,
                "0".repeat(64), "2026-10-07", "APPLICATION_REVIEWED_NOT_OFFICIAL", corrections, aliases), true);
    }

    public static FoodCatalogPolicy disabled() {
        return new FoodCatalogPolicy((CatalogDocument) null, false);
    }

    private FoodCatalogPolicy(CatalogDocument document, boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            version = null;
            corrections = Map.of();
            aliases = Map.of();
            reviewedRows = Set.of();
            return;
        }
        validateHeader(document);
        version = document.policyVersion();
        Map<Long, UnitCorrection> unitMap = new LinkedHashMap<>();
        for (UnitCorrection correction : document.unitCorrections()) {
            if (correction == null || correction.sourceRowNumber() <= 0 || correction.unit() != FoodUnit.G
                    || !validFingerprint(correction.fingerprint())
                    || unitMap.putIfAbsent(correction.sourceRowNumber(), correction) != null) {
                throw invalid("invalid or duplicate unit correction");
            }
        }
        Map<Long, DuplicateAlias> aliasMap = new LinkedHashMap<>();
        Set<Long> lookupRows = new HashSet<>();
        for (DuplicateAlias alias : document.duplicateAliases()) {
            if (alias == null || alias.sourceRowNumber() <= 0 || alias.representativeSourceRowNumber() <= 0
                    || alias.sourceRowNumber() == alias.representativeSourceRowNumber()
                    || !validFingerprint(alias.fingerprint())
                    || aliasMap.putIfAbsent(alias.sourceRowNumber(), alias) != null) {
                throw invalid("invalid or duplicate alias");
            }
            lookupRows.add(alias.sourceRowNumber());
            lookupRows.add(alias.representativeSourceRowNumber());
        }
        for (DuplicateAlias alias : aliasMap.values()) {
            if (aliasMap.containsKey(alias.representativeSourceRowNumber())) {
                throw invalid("aliases must point directly to a representative");
            }
            UnitCorrection source = unitMap.get(alias.sourceRowNumber());
            UnitCorrection target = unitMap.get(alias.representativeSourceRowNumber());
            if ((source == null) != (target == null)
                    || (source != null && (!source.fingerprint().equals(target.fingerprint())
                    || !source.fingerprint().equals(alias.fingerprint()) || source.unit() != target.unit()))) {
                throw invalid("aliases must retain the same reviewed unit");
            }
        }
        corrections = Map.copyOf(unitMap);
        aliases = Map.copyOf(aliasMap);
        reviewedRows = Set.copyOf(lookupRows);
    }

    public boolean enabled() { return enabled; }
    public String version() { return version; }
    public Set<Long> reviewedSourceRows() { return reviewedRows; }

    public FoodUnit unitFor(FoodMaster master) {
        if (master == null) throw new IllegalArgumentException("음식 기준 데이터가 필요합니다.");
        UnitCorrection correction = enabled && SOURCE_DATASET.equals(master.getSourceDataset())
                ? corrections.get(master.getSourceRowNumber()) : null;
        return correction != null && master.getBaseUnit() == FoodUnit.ML
                && correction.fingerprint().equals(fingerprint(master)) ? correction.unit() : master.getBaseUnit();
    }

    /** Missing, changed, ambiguous, or incomplete representatives never hide a row. */
    public Set<Long> hiddenSourceRows(Collection<FoodMaster> currentRows) {
        if (!enabled || aliases.isEmpty()) return Set.of();
        Map<Long, FoodMaster> byRow = new HashMap<>();
        Set<Long> conflicts = new HashSet<>();
        for (FoodMaster master : currentRows) {
            if (!SOURCE_DATASET.equals(master.getSourceDataset())) continue;
            if (byRow.putIfAbsent(master.getSourceRowNumber(), master) != null) conflicts.add(master.getSourceRowNumber());
        }
        Set<Long> hidden = new HashSet<>();
        for (DuplicateAlias alias : aliases.values()) {
            FoodMaster source = byRow.get(alias.sourceRowNumber());
            FoodMaster target = byRow.get(alias.representativeSourceRowNumber());
            if (source != null && target != null && target.isNutritionComplete()
                    && !conflicts.contains(alias.sourceRowNumber()) && !conflicts.contains(alias.representativeSourceRowNumber())
                    && alias.fingerprint().equals(fingerprint(source))
                    && alias.fingerprint().equals(fingerprint(target)) && unitFor(source) == unitFor(target)) {
                hidden.add(alias.sourceRowNumber());
            }
        }
        return Set.copyOf(hidden);
    }

    /** UTF-16 length-prefixed nullable fields; decimal scale and DB IDs do not affect identity. */
    public static String fingerprint(FoodMaster master) {
        List<String> fields = new ArrayList<>();
        fields.add(master.getName()); fields.add(master.getSearchName());
        fields.add(decimal(master.getBaseAmount())); fields.add(master.getBaseUnit() == null ? null : master.getBaseUnit().value());
        fields.add(decimal(master.getServingWeight())); fields.add(decimal(master.getCalories()));
        fields.add(decimal(master.getCarbohydrate())); fields.add(decimal(master.getProtein()));
        fields.add(decimal(master.getFat())); fields.add(decimal(master.getSugar()));
        fields.add(decimal(master.getFiber())); fields.add(decimal(master.getSodium()));
        String payload = fields.stream().map(value -> value == null ? "~" : value.length() + ":" + value)
                .collect(java.util.stream.Collectors.joining("|"));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }
    private static boolean validFingerprint(String value) { return value != null && value.matches("[a-f0-9]{64}"); }
    private static void validateHeader(CatalogDocument document) {
        if (document == null || document.schemaVersion() != 1 || !SOURCE_DATASET.equals(document.sourceDataset())
                || document.policyVersion() == null || document.policyVersion().isBlank()
                || !validFingerprint(document.sourceSha256()) || document.unitCorrections() == null
                || document.duplicateAliases() == null || !"APPLICATION_REVIEWED_NOT_OFFICIAL".equals(document.reviewBasis())) {
            throw invalid("invalid schema, dataset or review basis");
        }
        try { LocalDate.parse(document.reviewedOn()); }
        catch (RuntimeException e) { throw invalid("invalid review date"); }
    }
    private static CatalogDocument read(ObjectMapper mapper) {
        try (var input = new ClassPathResource(RESOURCE).getInputStream()) {
            return mapper.readValue(input, CatalogDocument.class);
        } catch (IOException e) { throw new IllegalStateException("Cannot load food catalog review policy", e); }
    }
    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid food catalog review policy: " + reason);
    }
    public record UnitCorrection(long sourceRowNumber, String fingerprint, FoodUnit unit) {}
    public record DuplicateAlias(long sourceRowNumber, long representativeSourceRowNumber, String fingerprint) {}
    private record CatalogDocument(int schemaVersion, String policyVersion, String sourceDataset,
            String sourceSha256, String reviewedOn, String reviewBasis,
            List<UnitCorrection> unitCorrections, List<DuplicateAlias> duplicateAliases) {}
}
