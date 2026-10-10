package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.ArrayList;

/**
 * Bounded snapshots never control the textual reply. Unsupported or damaged optional
 * data is omitted without breaking history, status polling or duplicate-send replay.
 */
public final class ChatPresentationCodec {
    private static final ObjectMapper JSON = JsonMapper.builder()
            .addModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private ChatPresentationCodec() {}

    public static String encode(ChatPresentationResponse presentation) {
        if (presentation == null) return null;
        try {
            if (!presentation.isValid()) return null;
            String encoded = JSON.writeValueAsString(presentation);
            return fits(encoded) ? encoded : null;
        } catch (Exception malformed) {
            // Never log nutrition snapshots or private record data.
            return null;
        }
    }

    public static ChatPresentationResponse decode(String encoded) {
        if (encoded == null || encoded.isBlank() || !fits(encoded)) return null;
        try {
            ChatPresentationResponse presentation = JSON.readValue(encoded, ChatPresentationResponse.class);
            return presentation != null && presentation.isValid() ? presentation : null;
        } catch (Exception malformed) {
            return null;
        }
    }

    /** Bounded prior-card references for follow-ups, not a substitute for fresh personal-record tools. */
    public static String historyContext(String encoded) {
        ChatPresentationResponse snapshot = decode(encoded);
        if (snapshot == null) return null;
        try {
            var references = new ArrayList<Object>();
            for (var block : snapshot.blocks()) {
                var item = new LinkedHashMap<String, Object>();
                item.put("type", block.type()); item.put("startDate", block.startDate()); item.put("endDate", block.endDate());
                if ("RECORD_ANALYSIS_OPTIONS".equals(block.type())) item.put("analysisOptions", block.analysisOptions());
                if ("WORKOUT_OPTIONS".equals(block.type())) item.put("workouts", block.workouts());
                if ("MEAL_OPTIONS".equals(block.type())) {
                    var meals = new ArrayList<Object>();
                    for (var meal : block.meals()) {
                        var choice = new LinkedHashMap<String, Object>();
                        choice.put("foodMasterId", meal.foodMasterId()); choice.put("name", meal.name());
                        choice.put("amount", meal.amount()); choice.put("unit", meal.unit()); choice.put("nutrition", meal.nutrition());
                        meals.add(choice);
                    }
                    item.put("meals", meals);
                }
                references.add(item);
            }
            String json = JSON.writeValueAsString(references);
            return json.length() <= 2400 ? json : null;
        } catch (Exception invalidSnapshot) { return null; }
    }

    private static boolean fits(String encoded) {
        // Guard character count first to avoid allocating an unbounded UTF-8 byte array.
        return encoded.length() <= ChatMessage.MAX_PRESENTATION_BYTES
                && encoded.getBytes(StandardCharsets.UTF_8).length <= ChatMessage.MAX_PRESENTATION_BYTES;
    }
}
