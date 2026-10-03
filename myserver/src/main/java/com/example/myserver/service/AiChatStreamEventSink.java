package com.example.myserver.service;

import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import com.example.myserver.dto.chat.ChatStreamFailedEvent;

/** Transport boundary. Implementations must never cancel the Provider attempt on delivery failure. */
public interface AiChatStreamEventSink {
    void accepted(ChatStreamAcceptedEvent event);
    void delta(ChatStreamDeltaEvent event);
    void completed(ChatStreamCompletedEvent event);
    void failed(ChatStreamFailedEvent event);
    void complete();
}
