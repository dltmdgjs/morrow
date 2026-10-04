package com.example.myserver.service.places;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Set;

/** Shared strict envelope checks; callers separately verify every selected option and allowed evidence. */
final class MenuComparisonOutputValidator {
    private MenuComparisonOutputValidator() {}
    static JsonNode selections(ObjectMapper json, String output, int optionCount) throws IOException {
        if (output == null || output.isBlank() || output.length() > 12000) invalid();
        JsonNode root;
        try (var parser = json.getFactory().createParser(output)) {
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            root = json.readTree(parser);
            if (parser.nextToken() != null) invalid();
        }
        exactFields(root, Set.of("selections"));
        JsonNode selections = root.get("selections");
        if (!selections.isArray() || selections.isEmpty() || selections.size() > Math.min(3, optionCount)) invalid();
        return selections;
    }
    static void exactFields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || node.size() != expected.size()) invalid();
        node.fieldNames().forEachRemaining(name -> { if (!expected.contains(name)) invalid(); });
    }
    static String string(JsonNode node) {
        if (node == null || !node.isTextual()) invalid();
        return node.asText();
    }
    static void invalid() { throw new IllegalArgumentException("Unverified menu comparison"); }
}
