package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class ChatRequestIdConflictException extends ApiException {
    public ChatRequestIdConflictException() {
        super(HttpStatus.CONFLICT, "같은 clientRequestId에 다른 메시지를 사용할 수 없습니다.");
    }
}
