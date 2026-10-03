package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.ObjectProvider;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

class SpringAiMissionCandidateGeneratorTest {
    @SuppressWarnings("unchecked")
    private final SpringAiMissionCandidateGenerator generator = new SpringAiMissionCandidateGenerator(
            mock(ObjectProvider.class), new ObjectMapper(), "gpt-5.4-mini", 500);

    @Test void parsesStructuredMissionAndRejectsExtraOrMalformedJson() throws Exception {
        String valid = """
                {"category":"ACTIVITY","title":"가볍게 몸 움직여보기",
                 "description":"부담 없는 활동을 선택해보세요.",
                 "reason":"최근 앱에 저장된 운동 기록이 적었어요.","usedFactIds":["F1"]}
                """;
        var mission = generator.parse(valid);
        assertThat(mission.category()).isEqualTo(MissionCategory.ACTIVITY);
        assertThat(mission.usedFactIds()).containsExactly("F1");
        assertThatThrownBy(() -> generator.parse(valid + "{}"))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> generator.parse(valid.replace("\"title\":", "\"title\":\"중복\",\"title\":")))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> generator.parse(valid.replace("\"ACTIVITY\"", "\"MEDICAL\"")))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> generator.parse(valid.replace("\"usedFactIds\"", "\"extraFactIds\"")))
                .isInstanceOf(Exception.class);
    }
}
