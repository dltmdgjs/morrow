package com.example.myserver.dto.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AuthRefreshRequest(
        @NotBlank @Size(max = 4096) String refreshToken) {}
