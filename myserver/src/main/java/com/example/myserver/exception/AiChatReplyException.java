package com.example.myserver.exception;

import com.example.myserver.dto.chat.ChatMessageResponse;
import org.springframework.http.HttpStatus;

public class AiChatReplyException extends ApiException {
    private final ChatMessageResponse userMessage;
    private final boolean retryable;

    public AiChatReplyException(
            HttpStatus status,
            String message,
            ChatMessageResponse userMessage,
            boolean retryable,
            Throwable cause) {
        super(status, message);
        this.userMessage = userMessage;
        this.retryable = retryable;
        if (cause != null) initCause(cause);
    }

    public ChatMessageResponse getUserMessage() { return userMessage; }
    public boolean isRetryable() { return retryable; }
}
