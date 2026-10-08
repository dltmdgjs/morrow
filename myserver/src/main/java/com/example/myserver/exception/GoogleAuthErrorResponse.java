package com.example.myserver.exception;

import java.time.LocalDateTime;
import java.util.Map;

/** The existing error envelope plus a stable machine-readable Google-auth code. */
public record GoogleAuthErrorResponse(int status, String message, Map<String, String> errors,
                                      LocalDateTime timestamp, String code) {}
