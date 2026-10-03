package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.dto.exercise.ExerciseMasterSearchResponse;
import com.example.myserver.exception.ExerciseMasterNotFoundException;
import com.example.myserver.repository.ExerciseMasterRepository;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExerciseMasterService {
    private static final int MAX_RESULTS = 20;
    private static final int MAX_KEYWORD_LENGTH = 100;
    private final ExerciseMasterRepository masters;

    public ExerciseMasterService(ExerciseMasterRepository masters) {
        this.masters = masters;
    }

    @Transactional(readOnly = true)
    public List<ExerciseMasterSearchResponse> search(String keyword) {
        String normalized = normalizeKeyword(keyword);
        return masters.searchActive(normalized, escapeLike(normalized), PageRequest.of(0, MAX_RESULTS)).stream()
                .map(ExerciseMasterService::response)
                .toList();
    }

    @Transactional(readOnly = true)
    public ExerciseMaster requireActive(Long id) {
        return masters.findByIdAndActiveTrue(id).orElseThrow(ExerciseMasterNotFoundException::new);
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

    private static ExerciseMasterSearchResponse response(ExerciseMaster master) {
        return new ExerciseMasterSearchResponse(
                master.getId(),
                master.getName(),
                master.getCategory(),
                master.getMet(),
                master.getInputType());
    }
}
