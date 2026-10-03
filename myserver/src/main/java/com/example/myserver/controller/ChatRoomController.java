package com.example.myserver.controller;

import com.example.myserver.dto.chat.*;
import com.example.myserver.service.AiChatPersistenceService;
import com.example.myserver.service.AiChatService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/chat/rooms")
public class ChatRoomController {
    private final AiChatPersistenceService persistence;
    private final AiChatService chat;

    public ChatRoomController(AiChatPersistenceService persistence, AiChatService chat) {
        this.persistence = persistence; this.chat = chat;
    }

    @PostMapping
    public ResponseEntity<ChatRoomResponse> create(@PathVariable Long memberId,
            @Valid @RequestBody(required = false) ChatRoomRequest request) {
        return ResponseEntity.status(201).body(persistence.createRoom(memberId, request == null ? null : request.title()));
    }

    @GetMapping
    public ChatRoomsResponse list(@PathVariable Long memberId, @RequestParam(required = false) Long beforeId,
                                  @RequestParam(required = false) Integer size) {
        return persistence.getRooms(memberId, beforeId, size);
    }

    @DeleteMapping("/{roomId}")
    public ResponseEntity<Void> delete(@PathVariable Long memberId, @PathVariable Long roomId) {
        persistence.deleteRoom(memberId, roomId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{roomId}/messages")
    public ChatHistoryResponse history(@PathVariable Long memberId, @PathVariable Long roomId,
            @RequestParam(required = false) Long beforeId, @RequestParam(required = false) Integer size) {
        return persistence.getRoomHistory(memberId, roomId, beforeId, size);
    }

    @PostMapping("/{roomId}/messages")
    public ResponseEntity<ChatSendResponse> send(@PathVariable Long memberId, @PathVariable Long roomId,
                                               @Valid @RequestBody ChatMessageRequest request) {
        return response(chat.sendToRoom(memberId, roomId, request));
    }

    @GetMapping("/{roomId}/messages/{userMessageId}/status")
    public ChatSendResponse status(@PathVariable Long memberId, @PathVariable Long roomId,
                                  @PathVariable Long userMessageId) {
        return persistence.getStatus(memberId, roomId, userMessageId);
    }

    @PostMapping("/{roomId}/messages/{userMessageId}/retry")
    public ResponseEntity<ChatSendResponse> retry(@PathVariable Long memberId, @PathVariable Long roomId,
                                                @PathVariable Long userMessageId) {
        return response(chat.retryInRoom(memberId, roomId, userMessageId));
    }

    private static ResponseEntity<ChatSendResponse> response(AiChatService.ChatOperationResult result) {
        return ResponseEntity.status(switch (result.kind()) { case CREATED -> 201; case OK -> 200; case ACCEPTED -> 202; })
                .body(result.response());
    }
}
