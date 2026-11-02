package com.example.myserver.service.places;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Provider-only closed selectors. Public API and the independent fact validator keep their existing contract. */
final class MenuSelectionContract {
    private static final String SCHEMA = """
        {"type":"object","properties":{"selections":{"type":"array","maxItems":3,"items":{"type":"object",
        "properties":{"selectionId":{"type":"string"}},"required":["selectionId"],"additionalProperties":false}}},
        "required":["selections"],"additionalProperties":false}
        """;
    private final Map<String, Selection> selections;
    private final int menuCount;

    private MenuSelectionContract(Map<String, Selection> selections, int menuCount) {
        this.selections = Collections.unmodifiableMap(new LinkedHashMap<>(selections));
        this.menuCount = menuCount;
    }

    static MenuSelectionContract create(MenuComparisonInput input) {
        if (input == null || input.rationaleChoices() == null || input.rationaleChoices().size() > 120
                || input.menus() == null || input.menus().isEmpty() || input.menus().size() > 60
                || input.evidence() == null || input.evidence().isEmpty()) invalidInput();
        var menus = new LinkedHashMap<String, MenuComparisonInput.Menu>();
        for (int index = 0; index < input.menus().size(); index++) {
            var menu = input.menus().get(index);
            if (menu == null || !("M" + index).equals(menu.optionId()) || menus.put(menu.optionId(), menu) != null)
                invalidInput();
        }
        var facts = new LinkedHashMap<String, MenuComparisonInput.Evidence>();
        for (var fact : input.evidence()) {
            if (fact == null || fact.id() == null || fact.optionId() == null || fact.text() == null
                    || fact.id().length() > 100 || !fact.id().matches("(?:C_[A-Z_]+|M[0-9]{1,2}_[A-Z_]+)")
                    || facts.put(fact.id(), fact) != null || fact.optionId().isEmpty() && !fact.id().startsWith("C_")
                    || !fact.optionId().isEmpty() && (!menus.containsKey(fact.optionId())
                            || !fact.id().startsWith(fact.optionId() + "_"))) invalidInput();
        }
        // The input snapshot is not authority on its own: independently recompute its relationships.
        List<MenuComparisonInput.RationaleChoice> recomputed;
        try { recomputed = MenuRecommendationRationales.choices(input); }
        catch (RuntimeException invalid) { throw inputFailure(); }
        if (!recomputed.equals(input.rationaleChoices())) invalidInput();
        var choices = new LinkedHashMap<String, Selection>();
        Set<String> relatedOptions = new HashSet<>();
        for (var choice : recomputed) {
            if (choice == null || choice.rationaleId() == null || choice.type() == null
                    || !menus.containsKey(choice.optionId())
                    || !choice.rationaleId().equals(choice.optionId() + "_R_" + choice.type())
                    || choice.requiredEvidenceIds() == null || choice.requiredEvidenceIds().size() < 2
                    || choice.requiredEvidenceIds().size() > 4
                    || Set.copyOf(choice.requiredEvidenceIds()).size() != choice.requiredEvidenceIds().size()) invalidInput();
            String focus = switch (choice.type()) {
                case "PROTEIN_PLAN_PROGRESS", "ACTIVITY_PROTEIN_PLAN", "PREVIOUS_DAY_PROTEIN_PLAN" -> "PROTEIN";
                case "CALORIE_PLAN_FIT", "ACTIVITY_CALORIE_PLAN" -> "CALORIES";
                case "NAME_VARIETY", "PREVIOUS_DAY_VARIETY" -> "MENU_NAME";
                default -> throw inputFailure();
            };
            for (var id : choice.requiredEvidenceIds()) {
                var fact = facts.get(id);
                if (fact == null || !fact.optionId().isEmpty() && !choice.optionId().equals(fact.optionId())) invalidInput();
            }
            var selection = new Selection(choice.optionId(), focus, List.copyOf(choice.requiredEvidenceIds()), choice.rationaleId());
            if (choices.put(choice.rationaleId(), selection) != null) invalidInput();
            relatedOptions.add(choice.optionId());
        }
        for (String option : menus.keySet()) {
            if (relatedOptions.contains(option)) continue;
            var context = facts.get("C_GOAL"); var name = facts.get(option + "_NAME");
            if (context == null || !context.optionId().isEmpty() || name == null || !option.equals(name.optionId())) invalidInput();
            // Honest limited alternatives remain possible, but cannot bypass an available relationship.
            choices.put(option + "_R_INFORMATION_LIMITED", new Selection(option, "MENU_NAME",
                    List.of("C_GOAL", option + "_NAME"), null));
        }
        return new MenuSelectionContract(choices, menus.size());
    }

    String schema(ObjectMapper json) throws IOException {
        var schema = json.readTree(SCHEMA);
        var codes = ((com.fasterxml.jackson.databind.node.ObjectNode) schema.at("/properties/selections/items/properties/selectionId"))
                .putArray("enum");
        selections.keySet().forEach(codes::add);
        return json.writeValueAsString(schema);
    }

    /** Expand only registered codes; existing MenuComparisonService.validate still verifies every resulting fact. */
    String expand(String output, ObjectMapper json) throws IOException {
        if (output == null || output.isBlank() || output.length() > 12000) invalid(DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
        JsonNode root;
        try (var parser = json.getFactory().createParser(output)) {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            root = json.readTree(parser);
            if (parser.nextToken() != null) invalid(DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
        } catch (JsonProcessingException invalidJson) {
            throw DiningAiDiagnostics.validation(DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
        }
        exactFields(root, Set.of("selections"));
        var chosen = root.get("selections");
        if (!chosen.isArray() || chosen.size() > Math.min(3, menuCount)) invalid(DiningAiDiagnostics.Reason.SELECTION_COUNT);
        var expanded = json.createObjectNode(); var rows = expanded.putArray("selections");
        Set<String> options = new HashSet<>();
        for (var row : chosen) {
            exactFields(row, Set.of("selectionId"));
            var id = row.get("selectionId");
            if (!id.isTextual()) invalid(DiningAiDiagnostics.Reason.RESPONSE_SHAPE);
            var selection = selections.get(id.asText());
            if (selection == null) invalid(DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
            if (!options.add(selection.optionId())) invalid(DiningAiDiagnostics.Reason.OPTION_REFERENCE);
            var value = rows.addObject().put("optionId", selection.optionId()).put("focus", selection.focus());
            var evidence = value.putArray("evidenceIds"); selection.evidenceIds().forEach(evidence::add);
            if (selection.rationaleId() == null) value.putNull("rationaleId"); else value.put("rationaleId", selection.rationaleId());
        }
        return json.writeValueAsString(expanded);
    }

    private static void exactFields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || node.size() != expected.size()) invalid(DiningAiDiagnostics.Reason.RESPONSE_SHAPE);
        node.fieldNames().forEachRemaining(name -> { if (!expected.contains(name)) invalid(DiningAiDiagnostics.Reason.RESPONSE_SHAPE); });
    }
    private static void invalidInput() { throw inputFailure(); }
    private static DiningAiDiagnostics.Failure inputFailure() {
        return DiningAiDiagnostics.failure("Menu comparison unavailable", DiningAiDiagnostics.Reason.INVALID_INPUT);
    }
    private static void invalid(DiningAiDiagnostics.Reason reason) { throw DiningAiDiagnostics.validation(reason); }
    private record Selection(String optionId, String focus, List<String> evidenceIds, String rationaleId) {}
}
