package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public final class ChatRoomNotFoundException extends ApiException {
    public ChatRoomNotFoundException() { super(HttpStatus.NOT_FOUND, "채팅방을 찾을 수 없습니다."); }
}
