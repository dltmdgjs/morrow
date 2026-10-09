package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.exception.ApiException;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.repository.*;
import com.example.myserver.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import java.util.concurrent.*;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class ChatRoomHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository rooms;
    @Autowired ChatMessageRepository messages;
    @Autowired AiChatPersistenceService persistence;
    @Autowired AiChatService chat;
    @MockitoBean AiChatGenerator generator;

    @Test void authenticatesAndEnforcesMemberAndRoomOwnership() throws Exception {
        Member owner = member(), other = member(); long room = create(owner, "private");
        mvc.perform(get(path(owner))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(owner)).with(asMember(other.getId()))).andExpect(status().isForbidden());
        mvc.perform(get(path(other) + "/" + room + "/messages").with(asMember(other.getId()))).andExpect(status().isNotFound());
        mvc.perform(delete(path(other) + "/" + room).with(asMember(other.getId()))).andExpect(status().isNotFound());
        assertThat(rooms.existsById(room)).isTrue();
    }

    @Test void paginatesExplicitRoomsAndNeverIncludesLegacyDefault() throws Exception {
        Member owner = member(); persistence.getOrCreateHistory(owner.getId(), null, null);
        long first = create(owner, "첫 방"), second = create(owner, "둘째 방");
        JsonNode page = json.readTree(mvc.perform(get(path(owner)).param("size", "1").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasMore").value(true))
                .andReturn().getResponse().getContentAsString());
        assertThat(page.path("rooms").get(0).path("id").asLong()).isEqualTo(second);
        mvc.perform(get(path(owner)).param("beforeId", Long.toString(second)).param("size", "1").with(asMember(owner.getId())))
                .andExpect(jsonPath("$.rooms.length()").value(1)).andExpect(jsonPath("$.rooms[0].id").value(first))
                .andExpect(jsonPath("$.hasMore").value(false));
        mvc.perform(get(path(owner)).param("size", "51").with(asMember(owner.getId()))).andExpect(status().isBadRequest());
    }

    @Test void eachRoomAndLegacyHaveIndependentHistoryAndAiContext() throws Exception {
        Member owner = member(); long a = create(owner, null), b = create(owner, null);
        List<List<String>> contexts = new ArrayList<>();
        when(generator.generate(anyLong(), anyString(), anyList())).thenAnswer(invocation -> {
            List<com.example.myserver.dto.chat.ChatMessageContext> history = invocation.getArgument(2);
            contexts.add(history.stream().map(com.example.myserver.dto.chat.ChatMessageContext::content).toList());
            return "확인했습니다.";
        });
        send(owner, a, "방 A 운동 질문", UUID.randomUUID().toString(), 201);
        send(owner, b, "방 B 식사 질문", UUID.randomUUID().toString(), 201);
        chat.send(owner.getId(), new ChatMessageRequest("이전 대화 질문", UUID.randomUUID().toString()));
        Member other = member();
        long otherRoom = create(other, null);
        send(other, otherRoom, "다른 회원의 운동 질문", UUID.randomUUID().toString(), 201);
        send(owner, a, "그럼 일주일에는 얼마나?", UUID.randomUUID().toString(), 201);
        assertThat(contexts).containsExactly(List.of("방 A 운동 질문"), List.of("방 B 식사 질문"),
                List.of("이전 대화 질문"), List.of("다른 회원의 운동 질문"),
                List.of("방 A 운동 질문", "확인했습니다.", "그럼 일주일에는 얼마나?"));
        mvc.perform(get(path(owner) + "/" + a + "/messages").with(asMember(owner.getId())))
                .andExpect(jsonPath("$.messages.length()").value(4)).andExpect(jsonPath("$.messages[0].content").value("방 A 운동 질문"));
        mvc.perform(get(path(owner)).with(asMember(owner.getId())))
                .andExpect(jsonPath("$.rooms[0].title").value("방 B 식사 질문"));
    }

    @Test void requestUuidIsIdempotentWithinRoomButIndependentAcrossRooms() throws Exception {
        Member owner = member(); long a = create(owner, null), b = create(owner, null);
        when(generator.generate(anyLong(), anyString(), anyList())).thenReturn("답변");
        String key = UUID.randomUUID().toString();
        JsonNode first = send(owner, a, "운동 질문", key, 201);
        JsonNode replay = send(owner, a, "운동 질문", key, 200);
        JsonNode otherRoom = send(owner, b, "다른 질문", key, 201);
        assertThat(first.path("userMessage").path("id")).isEqualTo(replay.path("userMessage").path("id"));
        assertThat(first.path("userMessage").path("id")).isNotEqualTo(otherRoom.path("userMessage").path("id"));
        send(owner, a, "수정된 질문", key, 409);
        verify(generator, times(2)).generate(anyLong(), anyString(), anyList());
    }

    @Test void statusAndRetryCannotCrossRoomsEvenForSameMember() throws Exception {
        Member owner = member(); long a = create(owner, null), b = create(owner, null);
        var pending = persistence.prepareSend(owner.getId(), a, "질문", UUID.randomUUID().toString());
        String wrong = path(owner) + "/" + b + "/messages/" + pending.userMessage().id();
        mvc.perform(get(wrong + "/status").with(asMember(owner.getId()))).andExpect(status().isNotFound());
        mvc.perform(post(wrong + "/retry").with(asMember(owner.getId()))).andExpect(status().isNotFound());
        verifyNoInteractions(generator);
    }

    @Test void deleteErasesRepliesAndUsersWithoutDeletingLegacyOrOtherRoom() throws Exception {
        Member owner = member(); long a = create(owner, null), b = create(owner, null);
        when(generator.generate(anyLong(), anyString(), anyList())).thenReturn("답변");
        send(owner, a, "삭제 질문", UUID.randomUUID().toString(), 201);
        long legacy = persistence.getOrCreateHistory(owner.getId(), null, null).conversationId();
        mvc.perform(delete(path(owner) + "/" + a).with(asMember(owner.getId()))).andExpect(status().isNoContent());
        assertThat(messages.countByConversationId(a)).isZero();
        assertThat(rooms.existsById(a)).isFalse();
        assertThat(rooms.existsById(b)).isTrue(); assertThat(rooms.existsById(legacy)).isTrue();
        mvc.perform(get(path(owner) + "/" + a + "/messages").with(asMember(owner.getId()))).andExpect(status().isNotFound());
        mvc.perform(delete(path(owner) + "/" + a).with(asMember(owner.getId()))).andExpect(status().isNotFound());
    }

    @Test void lateProviderCompletionCannotResurrectDeletedRoom() throws Exception {
        Member owner = member(); long room = create(owner, null);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(generator.generate(anyLong(), anyString(), anyList())).thenAnswer(ignored -> {
            entered.countDown(); assertThat(release.await(5, TimeUnit.SECONDS)).isTrue(); return "늦은 답변";
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> pending = executor.submit(() -> chat.sendToRoom(owner.getId(), room,
                    new ChatMessageRequest("삭제 전 질문", UUID.randomUUID().toString())));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            persistence.deleteRoom(owner.getId(), room); release.countDown();
            assertThatThrownBy(() -> pending.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(ApiException.class);
            assertThat(rooms.existsById(room)).isFalse(); assertThat(messages.countByConversationId(room)).isZero();
        } finally { release.countDown(); executor.shutdownNow(); }
    }

    @Test void failedReplyCanRetrySameUserWithinItsRoom() throws Exception {
        Member owner = member(); long room = create(owner, null);
        when(generator.generate(anyLong(), anyString(), anyList())).thenThrow(new AiChatProviderUnavailableException()).thenReturn("재시도 답변");
        JsonNode failed = send(owner, room, "운동 질문", UUID.randomUUID().toString(), 503);
        long userId = failed.path("userMessage").path("id").asLong();
        mvc.perform(post(path(owner) + "/" + room + "/messages/" + userId + "/retry").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.userMessage.id").value(userId))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"));
    }

    @Test void validatesTitleAndTruncatesFirstQuestionWithoutExtraAiCalls() throws Exception {
        Member owner = member();
        mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "가".repeat(81))))).andExpect(status().isBadRequest());
        long room = create(owner, null);
        when(generator.generate(anyLong(), anyString(), anyList())).thenReturn("답변");
        send(owner, room, "가".repeat(100), UUID.randomUUID().toString(), 201);
        assertThat(rooms.findById(room).orElseThrow().getRoomTitle()).isEqualTo("가".repeat(80));
        verify(generator, times(1)).generate(anyLong(), anyString(), anyList());
    }

    private Member member() { return members.save(new Member("room-" + UUID.randomUUID() + "@example.invalid", "encoded", "가상 회원")); }
    private String path(Member member) { return "/api/members/" + member.getId() + "/chat/rooms"; }
    private long create(Member owner, String title) throws Exception {
        String body = title == null ? "{}" : json.writeValueAsString(Map.of("title", title));
        return json.readTree(mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }
    private JsonNode send(Member owner, long room, String text, String requestId, int expected) throws Exception {
        return json.readTree(mvc.perform(post(path(owner) + "/" + room + "/messages").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("message", text, "clientRequestId", requestId))))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
}
