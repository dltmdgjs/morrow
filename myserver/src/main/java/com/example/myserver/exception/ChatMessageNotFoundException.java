package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class ChatMessageNotFoundException extends ApiException {
    public ChatMessageNotFoundException() {
        super(HttpStatus.NOT_FOUND, "채팅 메시지가 존재하지 않습니다.");
    }
}
