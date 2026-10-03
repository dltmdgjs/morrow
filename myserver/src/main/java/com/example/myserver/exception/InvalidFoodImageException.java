package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class InvalidFoodImageException extends ApiException {
    public InvalidFoodImageException(String message) {
        super(HttpStatus.BAD_REQUEST, message);
    }

    public InvalidFoodImageException(String message, Throwable cause) {
        this(message);
        initCause(cause);
    }
}
