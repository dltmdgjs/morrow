package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatPersistenceService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static com.example.myserver.support.ChatPresentationFixtures.daily;
import static com.example.myserver.support.ChatPresentationFixtures.missingAndZero;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ChatPresentationHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired AiChatPersistenceService persistence;

    @Test void reopenedHistoryStatusReplayAndRetryReturnTheSameSnapshotWithoutProviderCalls() throws Exception {
        Fixture f = completed(false);
        JsonNode history = body(mvc.perform(get(f.base() + "/messages").with(asMember(f.owner().getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages[1].presentation.version").value(1))
                .andReturn().getResponse().getContentAsString());
        JsonNode expected = history.path("messages").get(1).path("presentation");
        String item = f.base() + "/messages/" + f.turn().userMessage().id();
        JsonNode polled = body(mvc.perform(get(item + "/status").with(asMember(f.owner().getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode replay = body(mvc.perform(post(f.base() + "/messages").with(asMember(f.owner().getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "message", "오늘 기록 분석", "clientRequestId", f.turn().userMessage().clientRequestId()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode retry = body(mvc.perform(post(item + "/retry").with(asMember(f.owner().getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(polled.path("assistantMessage").path("presentation")).isEqualTo(expected);
        assertThat(replay.path("assistantMessage").path("presentation")).isEqualTo(expected);
        assertThat(retry.path("assistantMessage").path("presentation")).isEqualTo(expected);
        assertThat(expected.has("valid")).isFalse();
    }

    @Test void wireJsonPreservesNullMissingValuesAndRecordedZero() throws Exception {
        Fixture f = completed(true);
        mvc.perform(get(f.base() + "/messages").with(asMember(f.owner().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[1].presentation.blocks[0].points[0].foodRecorded").value(false))
                .andExpect(jsonPath("$.messages[1].presentation.blocks[0].points[0].consumedCalories").isEmpty())
                .andExpect(jsonPath("$.messages[1].presentation.blocks[0].points[1].foodRecorded").value(true))
                .andExpect(jsonPath("$.messages[1].presentation.blocks[0].points[1].consumedCalories").value(0.0));
    }

    @Test void anotherMemberAndWrongRoomCannotReadTheSavedPrivateVisuals() throws Exception {
        Fixture f = completed(false);
        Member other = member(); long otherRoom = persistence.createRoom(other.getId(), null).id();
        mvc.perform(get(f.base() + "/messages").with(asMember(other.getId()))).andExpect(status().isForbidden());
        mvc.perform(get("/api/members/" + other.getId() + "/chat/rooms/" + otherRoom + "/messages/"
                        + f.turn().userMessage().id() + "/status").with(asMember(other.getId())))
                .andExpect(status().isNotFound());
        long another = persistence.createRoom(f.owner().getId(), null).id();
        mvc.perform(get("/api/members/" + f.owner().getId() + "/chat/rooms/" + another + "/messages/"
                        + f.turn().userMessage().id() + "/status").with(asMember(f.owner().getId())))
                .andExpect(status().isNotFound());
    }

    @Test void textOnlyRepliesStayReadableInHistoryAndSseCompletedUsesTheSameResponseContract() throws Exception {
        Member owner = member(); long room = persistence.createRoom(owner.getId(), null).id();
        var turn = persistence.prepareSend(owner.getId(), room, "예전 질문", UUID.randomUUID().toString());
        var text = persistence.completeAttempt(owner.getId(), room, turn.userMessage().id(), turn.attemptToken(), "텍스트 답변");
        mvc.perform(get("/api/members/" + owner.getId() + "/chat/rooms/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages[1].content").value("텍스트 답변"))
                .andExpect(jsonPath("$.messages[1].presentation").isEmpty());
        Fixture f = completed(false);
        var snapshot = persistence.getStatus(f.owner().getId(), f.turn().conversationId(), f.turn().userMessage().id());
        JsonNode event = json.valueToTree(new ChatStreamCompletedEvent(snapshot.userMessage(), snapshot.assistantMessage()));
        assertThat(event.path("assistantMessage").path("presentation")).isEqualTo(json.valueToTree(daily(479.0)));
    }

    private Fixture completed(boolean missing) {
        Member owner = member(); long room = persistence.createRoom(owner.getId(), null).id();
        var turn = persistence.prepareSend(owner.getId(), room, "오늘 기록 분석", UUID.randomUUID().toString());
        persistence.completeAttempt(owner.getId(), room, turn.userMessage().id(), turn.attemptToken(), "저장된 분석 답변",
                missing ? missingAndZero() : daily(479.0));
        return new Fixture(owner, turn, "/api/members/" + owner.getId() + "/chat/rooms/" + room);
    }
    private Member member() { return members.save(new Member("gui-http-" + UUID.randomUUID() + "@example.invalid", "encoded", "검증회원")); }
    private JsonNode body(String content) throws Exception { return json.readTree(content); }
    private record Fixture(Member owner, AiChatPersistenceService.PreparedChat turn, String base) {}
}
