package com.example.myserver.config;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.json.gson.GsonFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;
import java.util.List;

@Configuration(proxyBeanMethods = false)
public class GoogleAuthConfiguration {
    @Bean
    GoogleIdTokenVerifier googleIdTokenVerifier(GoogleAuthProperties properties, Clock clock) {
        // Construction never contacts Google. Certificates are fetched lazily and cached by the verifier.
        return new GoogleIdTokenVerifier.Builder(new GoogleCertificateTransport(), GsonFactory.getDefaultInstance())
                .setAudience(List.of(properties.clientId()))
                .setIssuers(List.of("accounts.google.com", "https://accounts.google.com"))
                .setAcceptableTimeSkewSeconds(0)
                .setClock(clock::millis)
                .build();
    }
}
