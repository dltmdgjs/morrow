package com.example.myserver.controller;

import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import com.example.myserver.dto.chat.ChatStreamFailedEvent;
import com.example.myserver.service.AiChatStreamEventSink;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The HTTP connection is only a delivery channel. Losing it closes delivery but deliberately
 * does not propagate cancellation to the independently running Provider attempt.
 */
public final class SseEmitterAiChatEventSink implements AiChatStreamEventSink {
    private static final long NO_MVC_TIMEOUT = 0L;

    private final SseEmitter emitter;
    private final AtomicBoolean deliveryOpen = new AtomicBoolean(true);

    public SseEmitterAiChatEventSink() {
        this(new SseEmitter(NO_MVC_TIMEOUT));
    }

    SseEmitterAiChatEventSink(SseEmitter emitter) {
        this.emitter = emitter;
        emitter.onTimeout(this::closeDelivery);
        emitter.onError(ignored -> closeDelivery());
        emitter.onCompletion(this::closeDelivery);
    }

    public SseEmitter emitter() {
        return emitter;
    }

    @Override
    public void accepted(ChatStreamAcceptedEvent event) {
        send("accepted", event);
    }

    @Override
    public void delta(ChatStreamDeltaEvent event) {
        send("delta", event);
    }

    @Override
    public void completed(ChatStreamCompletedEvent event) {
        send("completed", event);
    }

    @Override
    public void failed(ChatStreamFailedEvent event) {
        send("failed", event);
    }

    @Override
    public void complete() {
        if (!deliveryOpen.compareAndSet(true, false)) return;
        emitter.complete();
    }

    boolean isDeliveryOpen() {
        return deliveryOpen.get();
    }

    private void send(String eventName, Object data) {
        if (!deliveryOpen.get()) return;
        try {
            emitter.send(SseEmitter.event()
                    .name(eventName)
                    .data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ignored) {
            // The Provider subscription is intentionally owned by AiChatStreamingService.
            closeDelivery();
        }
    }

    private void closeDelivery() {
        deliveryOpen.set(false);
    }
}
