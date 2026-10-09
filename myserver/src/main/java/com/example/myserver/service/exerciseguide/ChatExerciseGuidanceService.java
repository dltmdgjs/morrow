package com.example.myserver.service.exerciseguide;

import com.example.myserver.dto.exerciseguide.ExerciseGuideVideo;
import com.example.myserver.dto.exerciseguide.ExerciseGuidanceResponse;
import com.example.myserver.dto.exerciseguide.ExerciseGuidanceResponse.Status;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Only known movement names leave the server; private chat/health records never do. */
@Service
public class ChatExerciseGuidanceService {
    private static final String SOURCE = "국민체력100";
    private static final String SOURCE_URL = "https://www.data.go.kr/data/15108846/openapi.do";
    private final ChatExerciseMessageReader messages;
    private final ExerciseVideoProvider provider;

    public ChatExerciseGuidanceService(ChatExerciseMessageReader messages, ExerciseVideoProvider provider) {
        this.messages = messages;
        this.provider = provider;
    }

    public ExerciseGuidanceResponse guides(Long memberId, Long messageId) {
        if (memberId == null || memberId < 1 || messageId == null || messageId < 1) {
            throw new IllegalArgumentException("회원과 메시지 ID는 양수여야 합니다.");
        }
        // The proxied reader transaction ends before isConfigured()/search().
        var names = ExerciseGuideNames.mentioned(messages.read(memberId, messageId));
        if (names.isEmpty()) return result(Status.NO_MATCH, "", List.of());
        if (!provider.isConfigured()) return result(Status.NOT_CONFIGURED,
                "운동 자세 영상 연결을 준비하고 있어요.", List.of());
        List<ExerciseGuideVideo> videos = new ArrayList<>();
        Set<String> seenUrls = new HashSet<>();
        boolean unavailable = false;
        for (var name : names) {
            try {
                // Exact allowlisted aliases only: no matching a squat to a jump squat, for example.
                provider.search(name.query()).stream()
                        .filter(video -> name.matches(video.exerciseName()))
                        .filter(video -> video.videoUrl() != null && !video.videoUrl().isBlank())
                        .filter(video -> !seenUrls.contains(video.videoUrl()))
                        .findFirst().ifPresent(video -> {
                            seenUrls.add(video.videoUrl());
                            videos.add(video);
                        });
            } catch (ExerciseVideoProviderException failure) {
                // Never serialize provider body, request URL or a cause containing serviceKey.
                unavailable = true;
                if (failure.code() != ExerciseVideoProviderException.Code.PROVIDER_UNAVAILABLE) break;
            }
        }
        if (!videos.isEmpty()) return result(Status.READY, "", videos);
        return unavailable ? result(Status.UNAVAILABLE, "자세 영상을 불러오지 못했어요. 잠시 후 다시 시도해 주세요.", List.of())
                : result(Status.NO_MATCH, "이 운동에 연결할 수 있는 자세 영상이 아직 없어요.", List.of());
    }

    private static ExerciseGuidanceResponse result(Status status, String message, List<ExerciseGuideVideo> videos) {
        return new ExerciseGuidanceResponse(status, SOURCE, SOURCE_URL, message, videos);
    }
}
