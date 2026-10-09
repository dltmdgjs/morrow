package com.example.myserver.service.exerciseguide;

/** Never includes a provider body, request URI, credential, or original exception cause. */
public final class ExerciseVideoProviderException extends RuntimeException {
    public enum Code { PROVIDER_AUTH, PROVIDER_LIMIT, PROVIDER_UNAVAILABLE }

    private final Code code;

    public ExerciseVideoProviderException(Code code) {
        super(switch (code) {
            case PROVIDER_AUTH -> "운동 영상 제공 서비스의 인증 설정을 확인해 주세요.";
            case PROVIDER_LIMIT -> "운동 영상 제공 서비스의 요청 한도를 초과했습니다.";
            case PROVIDER_UNAVAILABLE -> "현재 운동 영상 정보를 가져올 수 없습니다.";
        });
        this.code = code;
    }

    public Code code() { return code; }
}
