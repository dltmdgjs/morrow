package com.example.myserver.service.chatguard;

/** Immutable server-approved sentence. IDs are request-local, never provider-created citations. */
public record GroundedCandidate(String claimId, String evidenceId, String text,
        String sourceId, String section) {
    public boolean knowledge() { return evidenceId.startsWith("K"); }
}
