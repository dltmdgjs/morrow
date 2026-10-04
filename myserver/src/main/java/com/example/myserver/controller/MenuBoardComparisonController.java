package com.example.myserver.controller;

import com.example.myserver.dto.places.MenuBoardComparisonRequest;
import com.example.myserver.dto.places.MenuBoardComparisonResponse;
import com.example.myserver.exception.ErrorResponse;
import com.example.myserver.service.places.MenuBoardComparisonService;
import com.example.myserver.service.places.MenuComparisonRateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/dining/menu-board-comparisons")
public class MenuBoardComparisonController {
    private final MenuBoardComparisonService comparisons;
    private final MenuComparisonRateLimiter limiter;
    public MenuBoardComparisonController(MenuBoardComparisonService comparisons, MenuComparisonRateLimiter limiter) {
        this.comparisons = comparisons; this.limiter = limiter;
    }
    @PostMapping public MenuBoardComparisonResponse compare(@PathVariable Long memberId,
            @Valid @RequestBody MenuBoardComparisonRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        limiter.acquire(memberId);
        return comparisons.compare(memberId, request);
    }

    /** Keep malformed user text out of Spring's default parse-error logs as well as responses. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse invalidBody(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return new ErrorResponse(400, "메뉴명만 입력하고 확인과 비교 동의를 완료해 주세요.", Map.of(), LocalDateTime.now());
    }
}
