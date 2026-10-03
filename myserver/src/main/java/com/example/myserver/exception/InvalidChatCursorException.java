package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class InvalidChatCursorException extends ApiException {
    public InvalidChatCursorException() {
        super(HttpStatus.BAD_REQUEST, "유효하지 않은 채팅 커서입니다.");
    }
}
