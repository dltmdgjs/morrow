package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class AiProviderUnavailableException extends ApiException {
    public AiProviderUnavailableException() {
        super(HttpStatus.SERVICE_UNAVAILABLE,
                "AI 피드백 기능이 비활성화되어 있습니다. OpenAI API Key와 ai 프로필 설정을 확인해주세요.");
    }

    public AiProviderUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE,
                "AI 제공자와 통신할 수 없습니다. 잠시 후 다시 시도해주세요.");
        initCause(cause);
    }
}
