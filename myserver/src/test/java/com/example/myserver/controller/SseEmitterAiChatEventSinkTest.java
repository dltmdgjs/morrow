package com.example.myserver.controller;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.chat.ChatMessageResponse;
import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class SseEmitterAiChatEventSinkTest {
    @Test
    void sendFailureClosesOnlyDeliveryAndAllLaterEventsAreNoOps() {
        FailingEmitter emitter = new FailingEmitter();
        SseEmitterAiChatEventSink sink = new SseEmitterAiChatEventSink(emitter);

        assertThatCode(() -> sink.accepted(new ChatStreamAcceptedEvent(user(), true)))
                .doesNotThrowAnyException();
        assertThat(sink.isDeliveryOpen()).isFalse();
        assertThatCode(() -> sink.delta(new ChatStreamDeltaEvent(10L, 1L, "ignored")))
                .doesNotThrowAnyException();
        assertThatCode(sink::complete).doesNotThrowAnyException();
        assertThat(emitter.sendAttempts).hasValue(1);
        assertThat(emitter.completeAttempts).hasValue(0);
    }

    private static ChatMessageResponse user() {
        return new ChatMessageResponse(
                10L,
                ChatMessageRole.USER,
                "질문",
                "550e8400-e29b-41d4-a716-446655440042",
                ChatResponseStatus.PENDING,
                LocalDateTime.of(2026, 8, 21, 10, 0));
    }

    private static class FailingEmitter extends SseEmitter {
        final AtomicInteger sendAttempts = new AtomicInteger();
        final AtomicInteger completeAttempts = new AtomicInteger();

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            sendAttempts.incrementAndGet();
            throw new IOException("client disconnected");
        }

        @Override
        public void complete() {
            completeAttempts.incrementAndGet();
        }
    }
}
