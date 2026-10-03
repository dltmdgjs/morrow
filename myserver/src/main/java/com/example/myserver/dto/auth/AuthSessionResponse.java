package com.example.myserver.dto.auth;

import com.example.myserver.dto.member.MemberResponse;

import java.time.Instant;

public record AuthSessionResponse(
        String accessToken,
        String refreshToken,
        Instant accessTokenExpiresAt,
        Instant refreshTokenExpiresAt,
        MemberResponse member) {}
