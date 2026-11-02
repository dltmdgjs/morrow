package com.example.myserver.service;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.exception.FoodMasterNotFoundException;
import com.example.myserver.repository.FoodMasterRepository;
import java.text.Normalizer;
import java.util.List;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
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

    public FoodMasterService(FoodMasterRepository masters) {
        this(masters, FoodCatalogPolicy.disabled());
    }

    @Autowired
    public FoodMasterService(FoodMasterRepository masters, FoodCatalogPolicy policy) {
        this.masters = masters;
        this.policy = policy;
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
        Set<Long> hiddenSourceRows = hiddenSourceRows();
        PageRequest page = PageRequest.of(0, maxResults);
        List<FoodMaster> result = hiddenSourceRows.isEmpty()
                ? masters.searchComplete(normalized, escapeLike(normalized), page)
                : masters.searchCompleteReviewed(
                        normalized, escapeLike(normalized), FoodCatalogPolicy.SOURCE_DATASET, hiddenSourceRows, page);
        return result.stream()
                .map(this::response)
                .toList();
    }

    /** Photo recognition must never turn an ingredient into an unrelated compound dish. */
    @Transactional(readOnly = true)
    public List<FoodMasterSearchResponse> searchForPhoto(String detectedName, int maxResults) {
        if (maxResults <= 0 || maxResults > MAX_RESULTS) {
            throw new IllegalArgumentException("검색 결과 개수는 1개 이상 20개 이하여야 합니다.");
        }
        FoodVisionCatalogMatchPolicy.MatchRequest match = FoodVisionCatalogMatchPolicy.resolve(detectedName);
        Set<Long> hiddenSourceRows = hiddenSourceRows();
        PageRequest page = PageRequest.of(0, maxResults);
        // Semantic whole-name filtering and reviewed duplicate exclusion happen
        // in the repository predicate, before applying the candidate limit.
        List<FoodMaster> result = hiddenSourceRows.isEmpty()
                ? masters.searchPhotoComplete(match.normalizedName(), match.eligibleSearchNames(), page)
                : masters.searchPhotoCompleteReviewed(match.normalizedName(), match.eligibleSearchNames(),
                        FoodCatalogPolicy.SOURCE_DATASET, hiddenSourceRows, page);
        return result.stream().map(this::response).toList();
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
