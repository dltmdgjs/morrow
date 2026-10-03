package com.example.myserver.service;

import com.example.myserver.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;

/** BCrypt accepts at most 72 input bytes; character-count validation alone is insufficient. */
public final class PasswordPolicy {
    public static final int MAX_BCRYPT_BYTES = 72;

    private PasswordPolicy() {}

    public static boolean isDirectBcryptCompatible(String rawPassword) {
        return rawPassword != null
                && rawPassword.getBytes(StandardCharsets.UTF_8).length <= MAX_BCRYPT_BYTES;
    }

    public static void requireDirectBcryptCompatible(String rawPassword) {
        if (!isDirectBcryptCompatible(rawPassword)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "비밀번호는 UTF-8 기준 72바이트 이하여야 합니다.");
        }
    }
}
