package com.example.myserver.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

@Component
public class MemberAccessGuard {
    public void assertSelf(long authenticatedMemberId, long requestedMemberId) {
        if (authenticatedMemberId != requestedMemberId) {
            throw new AccessDeniedException(SecurityErrorWriter.FORBIDDEN_MESSAGE);
        }
    }
}
