package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class AiFeedbackGenerationException extends ApiException {
    public AiFeedbackGenerationException() {
        super(HttpStatus.BAD_GATEWAY,
                "AI 피드백 응답을 처리하지 못했습니다. 다시 시도해주세요.");
    }

    public AiFeedbackGenerationException(Throwable cause) {
        this();
        initCause(cause);
    }
}
