package com.example.myserver.dto.auth;

import java.time.Instant;

public record AuthGoogleChallengeResponse(String challengeId, String nonce, Instant expiresAt) {}
