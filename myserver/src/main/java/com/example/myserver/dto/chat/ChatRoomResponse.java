package com.example.myserver.dto.chat;

import com.example.myserver.domain.chat.ChatConversation;
import java.time.LocalDateTime;

public record ChatRoomResponse(Long id, String title, LocalDateTime createdAt, LocalDateTime updatedAt) {
    public static ChatRoomResponse from(ChatConversation room) {
        return new ChatRoomResponse(room.getId(), room.getRoomTitle(), room.getCreatedAt(), room.getUpdatedAt());
    }
}
