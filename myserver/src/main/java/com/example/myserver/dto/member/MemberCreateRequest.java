package com.example.myserver.dto.member;

import jakarta.validation.constraints.*;

public record MemberCreateRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 100) String password,
        @NotBlank @Size(max = 100) String name) {}
