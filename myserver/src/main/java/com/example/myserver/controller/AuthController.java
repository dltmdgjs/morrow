package com.example.myserver.controller;

import com.example.myserver.dto.auth.AuthLoginRequest;
import com.example.myserver.dto.auth.AuthLogoutRequest;
import com.example.myserver.dto.auth.AuthRefreshRequest;
import com.example.myserver.dto.auth.AuthSessionResponse;
import com.example.myserver.dto.auth.AuthSignupRequest;
import com.example.myserver.dto.auth.AuthGoogleChallengeResponse;
import com.example.myserver.dto.auth.AuthGoogleRequest;
import com.example.myserver.service.AuthService;
import com.example.myserver.service.GoogleAuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    private final GoogleAuthService googleAuth;

    public AuthController(AuthService auth, GoogleAuthService googleAuth) {
        this.auth = auth;
        this.googleAuth = googleAuth;
    }

    @PostMapping("/google/challenge")
    public AuthGoogleChallengeResponse googleChallenge() { return googleAuth.challenge(); }

    @PostMapping("/google")
    public AuthSessionResponse google(@RequestBody AuthGoogleRequest request) { return googleAuth.login(request); }

    @PostMapping("/signup")
    public ResponseEntity<AuthSessionResponse> signup(
            @Valid @RequestBody AuthSignupRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(auth.signup(request));
    }

    @PostMapping("/login")
    public AuthSessionResponse login(@Valid @RequestBody AuthLoginRequest request) {
        return auth.login(request);
    }

    @PostMapping("/refresh")
    public AuthSessionResponse refresh(@Valid @RequestBody AuthRefreshRequest request) {
        return auth.refresh(request.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody AuthLogoutRequest request) {
        auth.logout(request.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
