package com.example.myserver.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** Whole-name identities reviewed by the application, not recipe inference or nutrition revisions. */
@Component
public final class FoodIdentityCatalog {
    public static final int MAX_GROUPS = 8;
    public static final int MAX_NAMES = 24;
    private static final String RESOURCE = "data/food-identities-v1.json";
    private final boolean enabled;
    private final String version;
    private final Map<String, Food> foods;
    private final Map<String, Food> aliases;

    @Autowired
    public FoodIdentityCatalog(ObjectMapper mapper,
            @Value("${food-master.identity.enabled:true}") boolean enabled) {
        this(mapper, new ClassPathResource(RESOURCE), enabled);
    }

    /** Read-only external/synthetic policy input for isolated verification. */
    public FoodIdentityCatalog(ObjectMapper mapper, Resource resource, boolean enabled) {
        this(enabled ? read(mapper, resource) : null, enabled);
    }

    /** A synthetic immutable catalog for tests; never writes database or source data. */
    public FoodIdentityCatalog(String version, List<Food> foods) {
        this(new Document(1, version, FoodCatalogPolicy.SOURCE_DATASET, versionDate(version).toString(), foods), true);
    }

    public static FoodIdentityCatalog disabled() { return new FoodIdentityCatalog((Document) null, false); }

    private FoodIdentityCatalog(Document document, boolean enabled) {
        this.enabled = enabled;
        if (!enabled) {
            version = null;
            foods = Map.of();
            aliases = Map.of();
            return;
        }
        if (document == null || document.schemaVersion() != 1
                || !FoodCatalogPolicy.SOURCE_DATASET.equals(document.sourceDataset())
                || document.policyVersion() == null || document.policyVersion().isBlank()
                || document.policyVersion().length() > 100 || document.foods() == null
                || document.foods().isEmpty() || document.foods().size() > 200) {
            throw invalid("invalid header or size");
        }
        try {
            if (!versionDate(document.policyVersion()).equals(LocalDate.parse(document.reviewedOn()))) {
                throw invalid("review date must match policy version");
            }
        }
        catch (RuntimeException e) { throw invalid("invalid review date"); }
        version = document.policyVersion();
        Map<String, Food> byId = new LinkedHashMap<>();
        Map<String, Food> byAlias = new HashMap<>();
        for (Food food : document.foods()) {
            if (food == null || food.id() == null || !food.id().matches("[a-z][a-z0-9-]{0,79}")
                    || food.label() == null || food.label().isBlank() || food.aliases() == null
                    || food.catalogNames() == null || food.children() == null
                    || food.aliases().size() > MAX_NAMES || food.catalogNames().size() > MAX_NAMES
                    || food.children().size() > MAX_GROUPS || byId.putIfAbsent(food.id(), food) != null) {
                throw invalid("invalid or duplicate food");
            }
            if (new HashSet<>(food.children()).size() != food.children().size()) throw invalid("duplicate children");
            if (!food.children().isEmpty() && food.representative() != null) throw invalid("parent cannot have representative");
            Representative ref = food.representative();
            if (ref != null && (ref.sourceRowNumber() <= 0 || ref.fingerprint() == null
                    || !ref.fingerprint().matches("[a-f0-9]{64}") || ref.reason() == null
                    || ref.reason().isBlank() || ref.reason().length() > 200)) throw invalid("invalid representative");
            List<String> names = new ArrayList<>();
            names.add(food.label()); names.addAll(food.aliases()); names.addAll(food.catalogNames());
            for (String name : names) {
                String normalized = normalize(name);
                Food previous = byAlias.putIfAbsent(normalized, food);
                if (previous != null && !previous.id().equals(food.id())) throw invalid("ambiguous alias: " + normalized);
            }
        }
        foods = Map.copyOf(byId);
        aliases = Map.copyOf(byAlias);
        for (Food food : foods.values()) groups(food); // validates references, cycles, depth and query bound
    }

    public boolean enabled() { return enabled; }
    public String version() { return version; }
    public Optional<Food> resolve(String name) { return Optional.ofNullable(aliases.get(normalize(name))); }

    /** Includes exact untyped parent rows as a separate manual-choice group, never as a subtype. */
    public List<Food> groups(Food food) {
        List<Food> result = new ArrayList<>();
        collect(food, new LinkedHashSet<>(), new HashSet<>(), result, 1);
        if (result.size() > MAX_GROUPS) throw invalid("too many candidate groups");
        return List.copyOf(result);
    }

    private void collect(Food food, Set<String> path, Set<String> seen, List<Food> result, int depth) {
        if (depth > 4 || !path.add(food.id())) throw invalid("cycle or excessive depth");
        if ((!food.catalogNames().isEmpty() || food.children().isEmpty()) && seen.add(food.id())) result.add(food);
        for (String childId : food.children()) {
            Food child = foods.get(childId);
            if (child == null) throw invalid("missing child: " + childId);
            collect(child, path, seen, result, depth + 1);
        }
        path.remove(food.id());
    }

    public static String normalize(String name) {
        return FoodMasterService.normalizeKeyword(name).replaceAll("\\p{Z}+", "");
    }

    private static LocalDate versionDate(String version) {
        if (version == null || !version.matches("reviewed-food-identities-[0-9]{4}-[0-9]{2}-[0-9]{2}-v1")) {
            throw invalid("unsupported policy version");
        }
        try { return LocalDate.parse(version.substring("reviewed-food-identities-".length(), version.length() - 3)); }
        catch (RuntimeException e) { throw invalid("invalid policy version date"); }
    }

    private static Document read(ObjectMapper mapper, Resource resource) {
        try (var input = resource.getInputStream()) {
            return mapper.readValue(input, Document.class);
        } catch (IOException e) { throw new IllegalStateException("Cannot load food identity catalog", e); }
    }
    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("Invalid food identity catalog: " + message);
    }

    public record Representative(long sourceRowNumber, String fingerprint, String reason) {}
    public record Food(String id, String label, List<String> aliases, List<String> catalogNames,
            List<String> children, Representative representative) {
        public Food {
            aliases = aliases == null ? null : List.copyOf(aliases);
            catalogNames = catalogNames == null ? null : List.copyOf(catalogNames);
            children = children == null ? null : List.copyOf(children);
        }
        public List<String> normalizedCatalogNames() { return catalogNames.stream().map(FoodIdentityCatalog::normalize).distinct().toList(); }
        public boolean parent() { return !children.isEmpty(); }
    }
    private record Document(int schemaVersion, String policyVersion, String sourceDataset,
            String reviewedOn, List<Food> foods) {}
}
