package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuBoardComparisonRequest;
import com.example.myserver.dto.places.MenuBoardComparisonResponse;
import com.example.myserver.dto.places.MenuBoardComparisonResponse.Selection;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static com.example.myserver.service.places.MenuComparisonOutputValidator.*;

/** Ephemeral comparison of user-confirmed names, never a reviewed catalog entry or saved food record. */
@Service
public class MenuBoardComparisonService {
    private final PersonalDiningContextService contexts;
    private final MenuComparisonGenerator generator;
    private final ObjectMapper json;
    private final boolean enabled;
    private final MenuComparisonBudget budget;
    public MenuBoardComparisonService(PersonalDiningContextService contexts, MenuComparisonGenerator generator,
            ObjectMapper json, @Value("${app.ai.dining.enabled:false}") boolean enabled, MenuComparisonBudget budget) {
        this.contexts = contexts; this.generator = generator; this.json = json; this.enabled = enabled; this.budget = budget;
    }

    public MenuBoardComparisonResponse compare(Long memberId, MenuBoardComparisonRequest request) {
        List<String> names = MenuBoardInputPolicy.names(request);
        if (!enabled) return MenuBoardComparisonResponse.empty("UNAVAILABLE", names.size());
        Personalization context = contexts.create(memberId); // Read-only snapshot ends before provider I/O.
        if (!"READY".equals(context.status())) return MenuBoardComparisonResponse.empty("REVIEW_REQUIRED", names.size());
        MenuComparisonInput input = input(names, context);
        if (!budget.tryAcquire()) return MenuBoardComparisonResponse.empty("UNAVAILABLE", names.size());
        try {
            if (json.writeValueAsBytes(input).length > 131072) return MenuBoardComparisonResponse.empty("UNAVAILABLE", names.size());
            String output = generator.generate(input); // One bounded attempt; no OCR, tools, repairs or retries.
            List<Selection> selections = validate(output, input);
            return new MenuBoardComparisonResponse("COMPARED", names.size(), names.size(), selections);
        } catch (Exception unavailable) {
            // Never log prompts, names, records, model text or provider error bodies; never save them.
            return MenuBoardComparisonResponse.empty("UNAVAILABLE", names.size());
        } finally { budget.release(); }
    }

    static MenuComparisonInput input(List<String> names, Personalization context) {
        // Reuse only bounded local context facts, without constructing or consulting a catalog Entry.
        MenuComparisonInput snapshot = MenuComparisonService.input(List.of(), Map.of(), context);
        List<MenuComparisonInput.Menu> menus = new ArrayList<>();
        List<MenuComparisonInput.Evidence> evidence = new ArrayList<>(snapshot.evidence());
        for (int index = 0; index < names.size(); index++) {
            String id = "M" + index;
            menus.add(new MenuComparisonInput.Menu(id, names.get(index), null, null, null, null, null, "NAME_ONLY"));
            evidence.add(new MenuComparisonInput.Evidence(id + "_NAME", id,
                    "사용자가 직접 확인한 메뉴명이에요. 공식 메뉴 자료나 영양 수치로 확인된 것은 아니에요."));
        }
        return new MenuComparisonInput(snapshot.savedDailyCalorieGoal(), snapshot.today(), snapshot.recent(),
                List.copyOf(menus), List.copyOf(evidence));
    }

    List<Selection> validate(String output, MenuComparisonInput input) throws java.io.IOException {
        JsonNode selections = selections(json, output, input.menus().size());
        Map<String, MenuComparisonInput.Evidence> facts = new HashMap<>();
        for (var fact : input.evidence()) facts.put(fact.id(), fact);
        Set<Integer> selected = new HashSet<>(); List<Selection> result = new ArrayList<>();
        for (JsonNode selection : selections) {
            exactFields(selection, Set.of("optionId", "evidenceIds", "focus"));
            String id = string(selection.get("optionId")), focus = string(selection.get("focus"));
            if (!id.matches("M[0-9]{1,2}") || !"MENU_NAME".equals(focus)) invalid();
            int index = Integer.parseInt(id.substring(1));
            if (index >= input.menus().size() || !id.equals("M" + index) || !selected.add(index)) invalid();
            JsonNode ids = selection.get("evidenceIds");
            if (!ids.isArray() || ids.size() < 2 || ids.size() > 4) invalid();
            boolean own = false, personal = false; Set<String> used = new HashSet<>();
            List<String> reasons = new ArrayList<>(List.of("직접 확인한 메뉴명과 입력한 기록을 참고한 선택지예요."));
            for (JsonNode value : ids) {
                String factId = string(value); var fact = facts.get(factId);
                if (fact == null || !used.add(factId) || !fact.optionId().isEmpty() && !factId.equals(id + "_NAME")) invalid();
                own |= fact.optionId().equals(id); personal |= fact.optionId().isEmpty();
                if (fact.text() == null || fact.text().length() > 500) invalid();
                reasons.add(fact.text());
            }
            if (!own || !personal || !used.contains(id + "_NAME")) invalid();
            result.add(new Selection(index, "MENU_NAME", List.copyOf(reasons), List.of(
                    "사용자가 직접 확인한 메뉴명이며, 식당·판매 여부·메뉴판 출처를 서버가 검증한 자료는 아니에요.",
                    "메뉴명만으로 열량·탄단지·분량·실제 재료·조리법·알레르기 안전성을 판단하지 않았어요.")));
        }
        return List.copyOf(result);
    }
}
