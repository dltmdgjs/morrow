package com.example.myserver.controller;

import com.example.myserver.dto.chat.ChatHistoryResponse;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatSendResponse;
import com.example.myserver.service.AiChatService;
import com.example.myserver.service.AiChatStreamingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/members/{memberId}/chat")
public class AiChatController {
    private final AiChatService service;
    private final AiChatStreamingService streamingService;

    public AiChatController(
            AiChatService service,
            AiChatStreamingService streamingService) {
        this.service = service;
        this.streamingService = streamingService;
    }

    @GetMapping("/messages")
    public ChatHistoryResponse getHistory(
            @PathVariable Long memberId,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(required = false) Integer size) {
        return service.getHistory(memberId, beforeId, size);
    }

    @PostMapping("/messages")
    public ResponseEntity<ChatSendResponse> send(
            @PathVariable Long memberId,
            @Valid @RequestBody ChatMessageRequest request) {
        AiChatService.ChatOperationResult result = service.send(memberId, request);
        return ResponseEntity.status(status(result.kind())).body(result.response());
    }

    @GetMapping("/messages/{userMessageId}/status")
    public ChatSendResponse getStatus(
            @PathVariable Long memberId,
            @PathVariable Long userMessageId) {
        return service.getStatus(memberId, userMessageId);
    }

    @PostMapping("/messages/{userMessageId}/retry")
    public ResponseEntity<ChatSendResponse> retry(
            @PathVariable Long memberId,
            @PathVariable Long userMessageId) {
        AiChatService.ChatOperationResult result = service.retry(memberId, userMessageId);
        return ResponseEntity.status(status(result.kind())).body(result.response());
    }

    @PostMapping(
            value = "/messages/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter sendStream(
            @PathVariable Long memberId,
            @Valid @RequestBody ChatMessageRequest request) {
        SseEmitterAiChatEventSink sink = new SseEmitterAiChatEventSink();
        streamingService.send(memberId, request, sink);
        return sink.emitter();
    }

    @PostMapping(
            value = "/messages/{userMessageId}/retry/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter retryStream(
            @PathVariable Long memberId,
            @PathVariable Long userMessageId) {
        SseEmitterAiChatEventSink sink = new SseEmitterAiChatEventSink();
        streamingService.retry(memberId, userMessageId, sink);
        return sink.emitter();
    }

    private static HttpStatus status(AiChatService.ResponseKind kind) {
        return switch (kind) {
            case CREATED -> HttpStatus.CREATED;
            case OK -> HttpStatus.OK;
            case ACCEPTED -> HttpStatus.ACCEPTED;
        };
    }
}
