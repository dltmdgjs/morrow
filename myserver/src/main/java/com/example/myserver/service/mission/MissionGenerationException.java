package com.example.myserver.service.mission;

public class MissionGenerationException extends RuntimeException {
    public MissionGenerationException(Throwable cause) { super("Mission generation failed", cause); }
}
