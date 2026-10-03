package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class AiChatGenerationException extends ApiException {
    public AiChatGenerationException() {
        super(HttpStatus.BAD_GATEWAY,
                "AI 코치 응답을 처리하지 못했습니다. 다시 시도해주세요.");
    }

    public AiChatGenerationException(Throwable cause) {
        this();
        initCause(cause);
    }
}
