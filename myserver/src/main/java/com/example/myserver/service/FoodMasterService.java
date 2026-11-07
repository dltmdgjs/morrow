package com.example.myserver.service;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.dto.foodvision.FoodVisionChoiceResponse;
import com.example.myserver.exception.FoodMasterNotFoundException;
import com.example.myserver.repository.FoodMasterRepository;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.List;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.HashSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FoodMasterService {
    private static final int MAX_RESULTS = 20;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private final FoodMasterRepository masters;
    private final FoodCatalogPolicy policy;
    private final FoodIdentityCatalog identities;
    // Fetch one extra row so an incomplete profile window can never imply uniqueness.
    public static final int MAX_PROFILES_PER_GROUP = 20;

    public FoodMasterService(FoodMasterRepository masters) {
        this(masters, FoodCatalogPolicy.disabled());
    }

    public FoodMasterService(FoodMasterRepository masters, FoodCatalogPolicy policy) {
        this(masters, policy, FoodIdentityCatalog.disabled());
    }

    @Autowired
    public FoodMasterService(FoodMasterRepository masters, FoodCatalogPolicy policy, FoodIdentityCatalog identities) {
        this.masters = masters;
        this.policy = policy;
        this.identities = identities;
    }

    @Transactional(readOnly = true)
    public List<FoodMasterSearchResponse> search(String keyword) {
        return search(keyword, MAX_RESULTS);
    }

    @Transactional(readOnly = true)
    public List<FoodMasterSearchResponse> search(String keyword, int maxResults) {
        if (maxResults <= 0 || maxResults > MAX_RESULTS) {
            throw new IllegalArgumentException("검색 결과 개수는 1개 이상 20개 이하여야 합니다.");
        }
        String normalized = normalizeKeyword(keyword);
        var identity = identities.resolve(normalized);
        Set<Long> hiddenSourceRows = hiddenSourceRows();
        List<FoodMasterSearchResponse> relevant = identity.isPresent()
                ? resolveIdentity(identity.get(), maxResults, hiddenSourceRows).candidates() : List.of();
        if (relevant.size() == maxResults) return relevant;
        PageRequest page = PageRequest.of(0, maxResults);
        List<FoodMaster> result = hiddenSourceRows.isEmpty()
                ? masters.searchComplete(normalized, escapeLike(normalized), page)
                : masters.searchCompleteReviewed(
                        normalized, escapeLike(normalized), FoodCatalogPolicy.SOURCE_DATASET, hiddenSourceRows, page);
        // Manual discovery is broader than photo matching. Keep reviewed kinds
        // first, then preserve existing LIKE results for explicit user selection.
        Map<Long, FoodMasterSearchResponse> combined = new LinkedHashMap<>();
        relevant.forEach(food -> combined.putIfAbsent(food.id(), food));
        for (FoodMaster master : result) {
            if (combined.size() == maxResults) break;
            combined.putIfAbsent(master.getId(), response(master));
        }
        return List.copyOf(combined.values());
    }

    /** Photo recognition must never turn an ingredient into an unrelated compound dish. */
    @Transactional(readOnly = true)
    public List<FoodMasterSearchResponse> searchForPhoto(String detectedName, int maxResults) {
        return resolveForPhoto(detectedName, maxResults).candidates();
    }

    /** Photo identity is a read-only proposal; neither master IDs nor past records are remapped. */
    @Transactional(readOnly = true)
    public PhotoResolution resolveForPhoto(String detectedName, int maxResults) {
        if (maxResults <= 0 || maxResults > MAX_RESULTS) {
            throw new IllegalArgumentException("검색 결과 개수는 1개 이상 20개 이하여야 합니다.");
        }
        FoodVisionCatalogMatchPolicy.MatchRequest match = FoodVisionCatalogMatchPolicy.resolve(detectedName);
        var identity = identities.resolve(match.normalizedName());
        if (identity.isPresent()) return resolveIdentity(identity.get(), maxResults);
        Set<Long> hiddenSourceRows = hiddenSourceRows();
        PageRequest page = PageRequest.of(0, maxResults);
        // Semantic whole-name filtering and reviewed duplicate exclusion happen
        // in the repository predicate, before applying the candidate limit.
        List<FoodMaster> result = hiddenSourceRows.isEmpty()
                ? masters.searchPhotoComplete(match.normalizedName(), match.eligibleSearchNames(), page)
                : masters.searchPhotoCompleteReviewed(match.normalizedName(), match.eligibleSearchNames(),
                        FoodCatalogPolicy.SOURCE_DATASET, hiddenSourceRows, page);
        return new PhotoResolution(result.stream().map(this::response).toList(),
                identities.enabled() ? "NO_CATALOG_MATCH" : "LEGACY", null, null,
                identities.enabled() ? "등록된 음식 종류가 없어 직접 확인해 주세요." : null,
                identities.version(), true, List.of());
    }

    private PhotoResolution resolveIdentity(FoodIdentityCatalog.Food identity, int maxResults) {
        return resolveIdentity(identity, maxResults, hiddenSourceRows());
    }

    private PhotoResolution resolveIdentity(FoodIdentityCatalog.Food identity, int maxResults, Set<Long> hidden) {
        List<FoodIdentityCatalog.Food> kinds = identities.groups(identity);
        Set<Long> referenceRows = new HashSet<>();
        for (var kind : kinds) if (kind.representative() != null) referenceRows.add(kind.representative().sourceRowNumber());
        List<FoodMaster> currentReferences = referenceRows.isEmpty() ? List.of()
                : masters.findAllBySourceDatasetAndSourceRowNumberIn(FoodCatalogPolicy.SOURCE_DATASET, referenceRows);
        List<CandidateGroup> groups = new ArrayList<>();
        for (var kind : kinds) {
            List<String> names = kind.normalizedCatalogNames();
            List<FoodMaster> rows = names.isEmpty() ? List.of() : exactRows(names.get(0), names, hidden,
                    MAX_PROFILES_PER_GROUP + 1);
            // Check both the current whole display name and indexed search name.
            // A stale/misclassified DB label may not be accepted merely because its index still matches.
            List<FoodMaster> eligible = rows.stream().filter(row -> validKindRow(row, kind)).toList();
            FoodMaster reference = verifiedReference(kind, currentReferences);
            if (reference != null && hidden.contains(reference.getSourceRowNumber())) reference = null;
            if (reference != null) {
                List<String> referenceProfile = nutritionProfile(reference);
                // A source row fingerprint alone cannot approve a changed candidate
                // population. Never infer agreement beyond a bounded query window.
                Long referenceId = reference.getId();
                if (rows.size() > MAX_PROFILES_PER_GROUP || eligible.stream().noneMatch(row -> referenceId.equals(row.getId()))
                        || eligible.stream()
                        .anyMatch(row -> !referenceProfile.equals(nutritionProfile(row)))) reference = null;
            }
            List<FoodMaster> ordered = new ArrayList<>();
            if (reference != null) ordered.add(reference);
            for (FoodMaster row : eligible) if (ordered.stream().noneMatch(existing -> existing.getId().equals(row.getId()))) ordered.add(row);
            groups.add(new CandidateGroup(kind, List.copyOf(ordered), reference));
        }
        // Round robin operates on whole kind groups BEFORE the endpoint cap. Twenty
        // same-name profiles cannot consume all five slots ahead of a different kind.
        LinkedHashMap<Long, FoodMaster> selected = new LinkedHashMap<>();
        for (int profileIndex = 0; selected.size() < maxResults; profileIndex++) {
            boolean any = false;
            for (var group : groups) {
                if (profileIndex < group.rows().size()) {
                    any = true;
                    FoodMaster row = group.rows().get(profileIndex);
                    selected.putIfAbsent(row.getId(), row);
                    if (selected.size() == maxResults) break;
                }
            }
            if (!any) break;
        }
        List<FoodVisionChoiceResponse> choices = new ArrayList<>();
        for (var group : groups) {
            List<Long> ids = group.rows().stream().map(FoodMaster::getId).filter(selected::containsKey).toList();
            if (ids.isEmpty()) continue;
            Long suggestion = group.reference() != null && ids.contains(group.reference().getId())
                    ? group.reference().getId() : null;
            choices.add(new FoodVisionChoiceResponse(group.kind().id(), group.kind().label()
                    + (group.kind().parent() ? " (종류 미지정)" : ""), ids, suggestion));
        }
        FoodMaster suggested = !identity.parent() && groups.size() == 1 ? groups.get(0).reference() : null;
        boolean ready = suggested != null && selected.containsKey(suggested.getId());
        String status = identity.parent() ? "TYPE_REQUIRED" : ready ? "REFERENCE_READY" : "PROFILE_REQUIRED";
        String basis = identity.parent() ? "음식 종류나 조리법을 직접 선택해 주세요."
                : ready ? "기본 참고 영양" : "확인된 대표 영양정보가 없어 항목을 직접 선택해 주세요.";
        return new PhotoResolution(selected.values().stream().map(this::response).toList(), status, identity.id(),
                ready ? suggested.getId() : null, basis, identities.version(), !ready, choices);
    }

    private List<FoodMaster> exactRows(String keyword, List<String> names, Set<Long> hidden, int limit) {
        PageRequest page = PageRequest.of(0, limit);
        return hidden.isEmpty() ? masters.searchPhotoComplete(keyword, names, page)
                : masters.searchPhotoCompleteReviewed(keyword, names, FoodCatalogPolicy.SOURCE_DATASET, hidden, page);
    }

    private boolean validKindRow(FoodMaster row, FoodIdentityCatalog.Food kind) {
        if (row == null || row.getId() == null || row.getId() <= 0 || !row.isNutritionComplete()
                || row.getName() == null || row.getSearchName() == null) return false;
        try {
            return kind.normalizedCatalogNames().contains(FoodIdentityCatalog.normalize(row.getName()))
                    && kind.normalizedCatalogNames().contains(FoodIdentityCatalog.normalize(row.getSearchName()));
        } catch (IllegalArgumentException e) { return false; }
    }

    private FoodMaster verifiedReference(FoodIdentityCatalog.Food kind, List<FoodMaster> current) {
        if (kind.parent() || kind.representative() == null) return null;
        var ref = kind.representative();
        List<FoodMaster> matches = current.stream().filter(row -> FoodCatalogPolicy.SOURCE_DATASET.equals(row.getSourceDataset())
                && Long.valueOf(ref.sourceRowNumber()).equals(row.getSourceRowNumber())).toList();
        if (matches.size() != 1) return null;
        FoodMaster row = matches.get(0);
        if (!validKindRow(row, kind) || !ref.fingerprint().equals(FoodCatalogPolicy.fingerprint(row))
                || effectiveUnit(row) == null || row.getBaseAmount() == null || row.getBaseAmount().signum() <= 0
                || row.getCalories().signum() < 0 || row.getCarbohydrate().signum() < 0
                || row.getProtein().signum() < 0 || row.getFat().signum() < 0
                || (row.getServingWeight() != null && row.getServingWeight().signum() <= 0)) return null;
        return row;
    }

    private List<String> nutritionProfile(FoodMaster row) {
        List<String> profile = new ArrayList<>();
        FoodUnit unit = effectiveUnit(row);
        profile.add(unit == null ? "~" : unit.value());
        for (BigDecimal value : java.util.Arrays.asList(row.getBaseAmount(), row.getServingWeight(), row.getCalories(),
                row.getCarbohydrate(), row.getProtein(), row.getFat(), row.getSugar(), row.getFiber(), row.getSodium())) {
            profile.add(value == null ? "~" : value.stripTrailingZeros().toPlainString());
        }
        return List.copyOf(profile);
    }

    private record CandidateGroup(FoodIdentityCatalog.Food kind, List<FoodMaster> rows, FoodMaster reference) {}
    public record PhotoResolution(List<FoodMasterSearchResponse> candidates, String selectionStatus,
            String canonicalFoodId, Long suggestedFoodMasterId, String referenceBasis, String catalogPolicyVersion,
            boolean selectionRequired, List<FoodVisionChoiceResponse> choices) {
        public PhotoResolution { candidates = List.copyOf(candidates); choices = List.copyOf(choices); }
    }

    @Transactional(readOnly = true)
    public FoodMasterSearchResponse get(Long id) {
        return response(requireComplete(id));
    }

    @Transactional(readOnly = true)
    public FoodMaster requireComplete(Long id) {
        return masters.findByIdAndCarbohydrateIsNotNullAndFatIsNotNull(id)
                .orElseThrow(FoodMasterNotFoundException::new);
    }

    @Transactional(readOnly = true)
    public Map<Long, FoodMaster> requireComplete(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new FoodMasterNotFoundException();
        }
        Map<Long, FoodMaster> found = new LinkedHashMap<>();
        masters.findAllByIdInAndCarbohydrateIsNotNullAndFatIsNotNull(ids)
                .forEach(master -> found.put(master.getId(), master));
        if (found.size() != ids.stream().distinct().count()) {
            throw new FoodMasterNotFoundException();
        }
        return Map.copyOf(found);
    }

    public FoodUnit effectiveUnit(FoodMaster master) {
        return policy.unitFor(master);
    }

    public static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            throw new IllegalArgumentException("검색어를 입력해 주세요.");
        }
        String trimmed = keyword.trim();
        if (trimmed.codePointCount(0, trimmed.length()) > MAX_KEYWORD_LENGTH) {
            throw new IllegalArgumentException("검색어는 100자 이하여야 합니다.");
        }
        return Normalizer.normalize(trimmed, Normalizer.Form.NFC)
                .replaceAll("\\s+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static String escapeLike(String keyword) {
        return keyword.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private Set<Long> hiddenSourceRows() {
        Set<Long> reviewedSourceRows = policy.enabled() ? policy.reviewedSourceRows() : Set.of();
        return reviewedSourceRows.isEmpty() ? Set.of() : policy.hiddenSourceRows(
                masters.findAllBySourceDatasetAndSourceRowNumberIn(FoodCatalogPolicy.SOURCE_DATASET, reviewedSourceRows));
    }

    private FoodMasterSearchResponse response(FoodMaster master) {
        FoodUnit unit = effectiveUnit(master);
        boolean corrected = unit != master.getBaseUnit();
        return new FoodMasterSearchResponse(
                master.getId(),
                master.getName(),
                master.getBaseAmount(),
                unit,
                master.getServingWeight() == null ? master.getBaseAmount() : master.getServingWeight(),
                master.getCalories(),
                master.getCarbohydrate(),
                master.getProtein(),
                master.getFat(),
                true,
                master.getBaseUnit(),
                corrected,
                corrected ? policy.version() : null);
    }
}
