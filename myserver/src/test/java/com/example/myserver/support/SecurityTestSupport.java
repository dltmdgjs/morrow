package com.example.myserver.support;

import com.example.myserver.security.AuthenticatedMember;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

public final class SecurityTestSupport {
    private SecurityTestSupport() {
    }

    public static RequestPostProcessor asMember(long memberId) {
        if (memberId <= 0) {
            throw new IllegalArgumentException("memberId must be positive");
        }
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedMember(memberId),
                null,
                List.of()));
    }
}
