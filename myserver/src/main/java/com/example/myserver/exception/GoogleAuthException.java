package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public final class GoogleAuthException extends ApiException {
    private final String code;
    private GoogleAuthException(HttpStatus status, String code, String message) {
        super(status, message);
        this.code = code;
    }
    public String code() { return code; }
    public static GoogleAuthException unavailable() {
        return new GoogleAuthException(HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_LOGIN_UNAVAILABLE",
                "지금은 Google 로그인을 사용할 수 없습니다. 잠시 후 다시 시도해 주세요.");
    }
    public static GoogleAuthException challengeInvalid() {
        return new GoogleAuthException(HttpStatus.UNAUTHORIZED, "GOOGLE_CHALLENGE_INVALID",
                "Google 로그인 요청이 만료되었거나 이미 사용되었습니다. 다시 시작해 주세요.");
    }
    public static GoogleAuthException tokenInvalid() {
        return new GoogleAuthException(HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID",
                "Google 계정을 확인하지 못했습니다. Google 로그인을 다시 시작해 주세요.");
    }
    public static GoogleAuthException linkRequired() {
        return new GoogleAuthException(HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_LINK_REQUIRED",
                "기존 계정과 연결하려면 기존 계정의 비밀번호를 입력해 주세요.");
    }
    public static GoogleAuthException linkPasswordInvalid() {
        return new GoogleAuthException(HttpStatus.UNPROCESSABLE_ENTITY, "GOOGLE_LINK_PASSWORD_INVALID",
                "기존 계정의 비밀번호를 확인하지 못했습니다. 다시 확인해 주세요.");
    }
    public static GoogleAuthException accountConflict() {
        return new GoogleAuthException(HttpStatus.CONFLICT, "GOOGLE_ACCOUNT_CONFLICT",
                "이 Google 계정으로 기존 계정을 연결할 수 없습니다. 기존 로그인 방법을 이용해 주세요.");
    }
}
