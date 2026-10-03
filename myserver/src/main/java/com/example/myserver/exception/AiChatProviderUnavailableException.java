package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class AiChatProviderUnavailableException extends ApiException {
    public AiChatProviderUnavailableException() {
        super(HttpStatus.SERVICE_UNAVAILABLE,
                "AI 코치 기능이 비활성화되어 있습니다. OpenAI API Key와 ai 프로필 설정을 확인해주세요.");
    }

    public AiChatProviderUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE,
                "AI 코치와 통신할 수 없습니다. 잠시 후 다시 시도해주세요.");
        initCause(cause);
    }
}
