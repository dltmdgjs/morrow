package com.example.myserver.security;

/**
 * The authenticated application identity placed in Spring Security's principal.
 */
public record AuthenticatedMember(long memberId) {
    public AuthenticatedMember {
        if (memberId <= 0) {
            throw new IllegalArgumentException("memberId must be positive");
        }
    }
}
