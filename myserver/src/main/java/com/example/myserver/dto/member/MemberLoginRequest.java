package com.example.myserver.dto.member;

import jakarta.validation.constraints.*;

public record MemberLoginRequest(
        @NotBlank @Email String email,
        @NotBlank String password) {}
