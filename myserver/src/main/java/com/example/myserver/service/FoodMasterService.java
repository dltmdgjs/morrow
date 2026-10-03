package com.example.myserver.service;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.exception.FoodMasterNotFoundException;
import com.example.myserver.repository.FoodMasterRepository;
import java.text.Normalizer;
import java.util.List;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FoodMasterService {
    private static final int MAX_RESULTS = 20;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private final FoodMasterRepository masters;

    public FoodMasterService(FoodMasterRepository masters) {
        this.masters = masters;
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
        return masters.searchComplete(normalized, escapeLike(normalized), PageRequest.of(0, maxResults)).stream()
                .map(FoodMasterService::response)
                .toList();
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

    private static FoodMasterSearchResponse response(FoodMaster master) {
        return new FoodMasterSearchResponse(
                master.getId(),
                master.getName(),
                master.getBaseAmount(),
                master.getBaseUnit(),
                master.getServingWeight() == null ? master.getBaseAmount() : master.getServingWeight(),
                master.getCalories(),
                master.getCarbohydrate(),
                master.getProtein(),
                master.getFat(),
                true);
    }
}
