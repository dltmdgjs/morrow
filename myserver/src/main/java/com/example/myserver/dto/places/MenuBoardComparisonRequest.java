package com.example.myserver.dto.places;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** User-confirmed text only. No image, restaurant identity, location, source URL or provider content fields. */
@JsonDeserialize(using = MenuBoardComparisonRequest.StrictReader.class)
public record MenuBoardComparisonRequest(
        @NotNull @Size(min = 1, max = 20) List<@NotBlank @Size(max = 80) String> menuNames,
        @NotNull @AssertTrue Boolean confirmed,
        @NotNull @Min(1) @Max(1) Integer consentVersion) {
    /** Avoid Jackson's scalar coercions or last-wins duplicate consent fields on this explicit-consent API. */
    public static final class StrictReader extends JsonDeserializer<MenuBoardComparisonRequest> {
        @Override public MenuBoardComparisonRequest deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            parser.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            JsonNode root = parser.getCodec().readTree(parser);
            Set<String> fields = new java.util.HashSet<>();
            if (!root.isObject()) return invalid(context);
            root.fieldNames().forEachRemaining(fields::add);
            if (!fields.equals(Set.of("menuNames", "confirmed", "consentVersion"))) return invalid(context);
            JsonNode names = root.get("menuNames"), confirmed = root.get("confirmed"), consent = root.get("consentVersion");
            if (!names.isArray() || names.isEmpty() || names.size() > 20 || !confirmed.isBoolean()
                    || !consent.isIntegralNumber() || !consent.canConvertToInt()) return invalid(context);
            List<String> values = new ArrayList<>();
            for (JsonNode name : names) {
                if (!name.isTextual()) return invalid(context);
                values.add(name.textValue());
            }
            if (parser.nextToken() != null) return invalid(context);
            return new MenuBoardComparisonRequest(List.copyOf(values), confirmed.booleanValue(), consent.intValue());
        }
        private static MenuBoardComparisonRequest invalid(DeserializationContext context) throws IOException {
            return context.reportInputMismatch(MenuBoardComparisonRequest.class, "Invalid menu-board comparison request");
        }
    }
}
