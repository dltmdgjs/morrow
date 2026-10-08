package com.example.myserver.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** OAuth client identifiers are public; no OAuth client secret is required for ID-token sign-in. */
@Component
public class GoogleAuthProperties {
    public static final String DEFAULT_CLIENT_ID =
            "56745197662-n0d4kmiqiv1hr6me923cfe6o12oko8v2.apps.googleusercontent.com";
    private final boolean enabled;
    private final String clientId;

    public GoogleAuthProperties(
            @Value("${app.google-auth.enabled:${GOOGLE_AUTH_ENABLED:true}}") boolean enabled,
            @Value("${app.google-auth.client-id:${GOOGLE_AUTH_CLIENT_ID:" + DEFAULT_CLIENT_ID + "}}") String clientId) {
        this.enabled = enabled;
        this.clientId = clientId == null ? "" : clientId.strip();
    }

    public boolean enabled() { return enabled && !clientId.isEmpty(); }
    public String clientId() { return clientId; }
}
