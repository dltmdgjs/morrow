package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class ChatRetryNotAllowedException extends ApiException {
    public ChatRetryNotAllowedException() {
        super(HttpStatus.CONFLICT, "해당 메시지는 다시 시도할 수 없습니다.");
    }
}
