package com.example.myserver.service.mission;

public class InvalidMissionCandidateException extends RuntimeException {
    public InvalidMissionCandidateException(String reason) { super(reason); }
}
