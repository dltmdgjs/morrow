package com.example.myserver.dto.chat;

import com.example.myserver.domain.chat.ChatMessage;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChatMessageRequest(
        @NotBlank
        @Size(max = ChatMessage.MAX_CONTENT_LENGTH)
        String message,
        @NotBlank
        @Size(min = 36, max = 36)
        @Pattern(
                regexp = "(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$",
                message = "clientRequestId는 UUID 형식이어야 합니다.")
        String clientRequestId) {}
