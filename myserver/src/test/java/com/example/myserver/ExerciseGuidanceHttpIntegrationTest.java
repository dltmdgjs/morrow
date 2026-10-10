package com.example.myserver;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.exerciseguide.ExerciseGuideVideo;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import com.example.myserver.service.exerciseguide.ExerciseVideoProvider;
import com.example.myserver.service.exerciseguide.ExerciseVideoProviderException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExerciseGuidanceHttpIntegrationTest {
    private static final String SOURCE = "국민체육진흥공단";
    private static final String SOURCE_URL = "https://nfa.kspo.or.kr";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository rooms;
    @Autowired ChatMessageRepository messages;
    @MockitoBean AiChatGenerator generator;
    @MockitoBean ExerciseVideoProvider provider;

    @Test
    void authenticatesAndEnforcesMemberPathBeforeCallingProviders() throws Exception {
        Member owner = member(), other = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회를 해보세요.");

        mvc.perform(get(guides(owner, fixture.assistant().getId())))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(other.getId())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(provider, generator);
    }

    @Test
    void foreignUserMissingAndInactiveMessagesAreNotFound() throws Exception {
        Member owner = member(), other = member();
        Conversation own = conversation(owner, false, "스쿼트 10회를 해보세요.");
        Conversation foreign = conversation(other, false, "런지 8회를 해보세요.");
        Conversation inactive = conversation(owner, true, "스쿼트 10회를 해보세요.");

        for (long id : List.of(own.user().getId(), foreign.assistant().getId(),
                inactive.assistant().getId(), Long.MAX_VALUE)) {
            mvc.perform(get(guides(owner, id)).with(asMember(owner.getId())))
                    .andExpect(status().isNotFound());
        }

        verifyNoInteractions(provider, generator);
    }

    @Test
    void rejectsNonPositiveAndMalformedMessageIds() throws Exception {
        Member owner = member();
        for (String id : List.of("0", "-1", " ", "not-a-number", "9223372036854775808")) {
            mvc.perform(get(chat(owner) + "/messages/" + id + "/exercise-guides")
                            .with(asMember(owner.getId())))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(provider, generator);
    }

    @Test
    void notConfiguredReturnsAnOptionalSafeStatusWithoutChangingChat() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회를 해보세요.");
        JsonNode before = snapshot(fixture);
        when(provider.isConfigured()).thenReturn(false);

        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.exercises").isEmpty());

        verify(provider).isConfigured();
        verify(provider, never()).search(anyString());
        verifyNoInteractions(generator);
        assertThat(snapshot(fixture)).isEqualTo(before);
    }

    @Test
    void noExerciseInSavedAssistantReplyNeverSearchesEvenIfUserAskedForExercise() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "식사를 규칙적으로 하고 물을 충분히 마셔보세요.");
        JsonNode before = snapshot(fixture);

        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_MATCH"))
                .andExpect(jsonPath("$.exercises").isEmpty());

        verifyNoInteractions(provider, generator);
        assertThat(snapshot(fixture)).isEqualTo(before);
    }

    @Test
    void avoidsNegatedExercisesAndNamesInsideUnrelatedWords() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false,
                "스쿼트는 하지 마세요. 런지는 피하세요. 푸시업데이트와 런지점프는 다른 단어입니다.");

        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_MATCH"))
                .andExpect(jsonPath("$.exercises").isEmpty());

        verifyNoInteractions(provider, generator);
    }

    @Test
    void attachmentWorksForExplicitAndLegacyRoomsWithMetadataOutsideDatabaseTransaction() throws Exception {
        Member owner = member();
        Conversation explicit = conversation(owner, false, "스쿼트 10회 2세트를 해보세요.");
        Conversation legacy = legacyConversation(owner, "스쿼트 10회 2세트를 해보세요.");
        JsonNode explicitBefore = snapshot(explicit), legacyBefore = snapshot(legacy);
        when(provider.isConfigured()).thenAnswer(ignored -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return true;
        });
        when(provider.search("스쿼트")).thenAnswer(ignored -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return List.of(video("스쿼트"));
        });

        for (Conversation fixture : List.of(explicit, legacy)) {
            mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.status").value("READY"))
                    .andExpect(jsonPath("$.source").isNotEmpty())
                    .andExpect(jsonPath("$.sourceUrl").isNotEmpty())
                    .andExpect(jsonPath("$.message").isString())
                    .andExpect(jsonPath("$.exercises.length()").value(1))
                    .andExpect(jsonPath("$.exercises[0].exerciseName").value("스쿼트"))
                    .andExpect(jsonPath("$.exercises[0].title").value("스쿼트 기본 자세"))
                    .andExpect(jsonPath("$.exercises[0].description").value("기본 자세를 확인하세요."))
                    .andExpect(jsonPath("$.exercises[0].videoUrl").value("https://nfa.kspo.or.kr/video/squat.mp4"))
                    .andExpect(jsonPath("$.exercises[0].imageUrl").value("https://nfa.kspo.or.kr/image/squat.jpg"))
                    .andExpect(jsonPath("$.exercises[0].duration").value("00:45"))
                    .andExpect(jsonPath("$.exercises[0].bodyPart").value("하체"))
                    .andExpect(jsonPath("$.exercises[0].equipment").value("맨몸"))
                    .andExpect(jsonPath("$.exercises[0].sets").value("2"))
                    .andExpect(jsonPath("$.exercises[0].repetitions").value("10"))
                    .andExpect(jsonPath("$.exercises[0].source").value(SOURCE))
                    .andExpect(jsonPath("$.exercises[0].sourceUrl").value(SOURCE_URL));
        }

        verify(provider, times(2)).search("스쿼트");
        verifyNoInteractions(generator);
        assertThat(snapshot(explicit)).isEqualTo(explicitBefore);
        assertThat(snapshot(legacy)).isEqualTo(legacyBefore);
    }

    @Test
    void onlyCanonicalNamesLeaveServerAndBothQueriesAndResultsAreBounded() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false,
                "private-medical-marker 체중 83kg과 나이 48세를 고려하세요. "
                        + "걷기, 달리기, 스쿼트, 런지, 푸시업, 플랭크를 해보세요. 스쿼트는 10회입니다.");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search(anyString())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            String name = invocation.getArgument(0);
            ExerciseGuideVideo result = uniqueVideo(name);
            return List.of(result, result, result);
        });

        JsonNode response = getGuides(owner, fixture.assistant().getId());

        assertThat(response.path("status").asText()).isEqualTo("READY");
        assertThat(response.path("exercises").size()).isEqualTo(3);
        ArgumentCaptor<String> queries = ArgumentCaptor.forClass(String.class);
        verify(provider, times(3)).search(queries.capture());
        assertThat(queries.getAllValues()).doesNotHaveDuplicates()
                .allSatisfy(name -> assertThat(name).isIn("걷기", "달리기", "스쿼트", "런지", "팔굽혀펴기", "플랭크"));
        assertThat(queries.getAllValues()).allSatisfy(name ->
                assertThat(name).doesNotContain("private-medical-marker", "83", "48", owner.getId().toString()));
        verifyNoInteractions(generator);
    }

    @Test
    void neverAttachesAProviderResultForADifferentExercise() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회를 해보세요.");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("스쿼트")).thenReturn(List.of(video("런지")));

        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_MATCH"))
                .andExpect(jsonPath("$.exercises").isEmpty());

        verifyNoInteractions(generator);
    }

    @Test
    void noProviderMatchDoesNotTurnTextChatIntoAnError() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회를 해보세요.");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("스쿼트")).thenReturn(List.of());

        mvc.perform(get(guides(owner, fixture.assistant().getId())).with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_MATCH"))
                .andExpect(jsonPath("$.exercises").isEmpty());

        verifyNoInteractions(generator);
    }

    @Test
    void providerFailureIsSafeAndDoesNotAlterChatOrExposeCredentials() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회를 해보세요.");
        JsonNode before = snapshot(fixture);
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("스쿼트")).thenThrow(providerFailure());

        JsonNode response = getGuides(owner, fixture.assistant().getId());

        assertThat(response.path("status").asText()).isEqualTo("UNAVAILABLE");
        assertThat(response.path("exercises").isEmpty()).isTrue();
        assertThat(response.toString()).doesNotContain("fixture-secret", "serviceKey", "apis.data.go.kr");
        assertThat(snapshot(fixture)).isEqualTo(before);
        verifyNoInteractions(generator);
    }

    @Test
    void partialProviderFailurePreservesAvailableVideoAndContinuesOtherSearches() throws Exception {
        Member owner = member();
        Conversation fixture = conversation(owner, false, "스쿼트 10회 2세트. 런지 8회.");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("스쿼트")).thenThrow(providerFailure());
        when(provider.search("런지")).thenReturn(List.of(video("런지")));

        JsonNode response = getGuides(owner, fixture.assistant().getId());

        assertThat(response.path("status").asText()).isEqualTo("READY");
        assertThat(response.path("exercises").size()).isOne();
        assertThat(response.path("exercises").get(0).path("exerciseName").asText()).isEqualTo("런지");
        assertThat(response.toString()).doesNotContain("fixture-secret", "serviceKey", "apis.data.go.kr");
        verify(provider).search("스쿼트");
        verify(provider).search("런지");
        verifyNoInteractions(generator);
    }

    @Test
    void completedTextSendHistoryStatusAndIdempotentReplayRemainUnchanged() throws Exception {
        Member owner = member();
        long room = createRoom(owner);
        String requestId = UUID.randomUUID().toString();
        when(generator.generate(anyLong(), anyString(), anyList())).thenReturn("스쿼트 10회를 해보세요.");
        when(provider.isConfigured()).thenReturn(true);
        when(provider.search("스쿼트")).thenReturn(List.of(video("스쿼트")));

        JsonNode first = send(owner, room, requestId, 201);
        long userId = first.path("userMessage").path("id").asLong();
        long assistantId = first.path("assistantMessage").path("id").asLong();
        assertThat(first.path("userMessage").path("responseStatus").asText()).isEqualTo("SUCCEEDED");
        verifyNoInteractions(provider);
        String historyPath = chat(owner) + "/rooms/" + room + "/messages";
        JsonNode historyBefore = response(mvc.perform(get(historyPath).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        getGuides(owner, assistantId);

        mvc.perform(get(historyPath + "/" + userId + "/status").with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(userId))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.assistantMessage.id").value(assistantId))
                .andExpect(jsonPath("$.assistantMessage.content").value("스쿼트 10회를 해보세요."));
        JsonNode replay = send(owner, room, requestId, 200);
        assertThat(replay).isEqualTo(first);
        JsonNode historyAfter = response(mvc.perform(get(historyPath).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(historyAfter).isEqualTo(historyBefore);
        assertThat(messages.countByConversationId(room)).isEqualTo(2);
        verify(generator).generate(anyLong(), anyString(), anyList());
        verify(provider).search("스쿼트");
    }

    @Test
    void failedTextSendRetryKeepsSameUserAndDoesNotInvokeExerciseProvider() throws Exception {
        Member owner = member();
        long room = createRoom(owner);
        when(generator.generate(anyLong(), anyString(), anyList()))
                .thenThrow(new AiChatProviderUnavailableException()).thenReturn("스쿼트 10회를 해보세요.");

        JsonNode failed = send(owner, room, UUID.randomUUID().toString(), 503);
        long userId = failed.path("userMessage").path("id").asLong();
        mvc.perform(post(chat(owner) + "/rooms/" + room + "/messages/" + userId + "/retry")
                        .with(asMember(owner.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userMessage.id").value(userId))
                .andExpect(jsonPath("$.userMessage.responseStatus").value("SUCCEEDED"))
                .andExpect(jsonPath("$.assistantMessage.content").value("스쿼트 10회를 해보세요."));

        assertThat(messages.countByConversationId(room)).isEqualTo(2);
        verify(generator, times(2)).generate(anyLong(), anyString(), anyList());
        verifyNoInteractions(provider);
    }

    private Member member() {
        return members.save(new Member("exercise-guide-" + UUID.randomUUID() + "@example.invalid", "encoded", "가상 회원"));
    }

    private String chat(Member member) {
        return "/api/members/" + member.getId() + "/chat";
    }

    private String guides(Member member, long assistantId) {
        return chat(member) + "/messages/" + assistantId + "/exercise-guides";
    }

    private Conversation conversation(Member owner, boolean inactive, String answer) {
        ChatConversation room = ChatConversation.room(owner, "운동 안내 테스트", LocalDateTime.now());
        if (inactive) room.deactivate(LocalDateTime.now());
        return messages(rooms.save(room), answer);
    }

    private Conversation legacyConversation(Member owner, String answer) {
        return messages(rooms.save(new ChatConversation(owner, LocalDateTime.now())), answer);
    }

    private Conversation messages(ChatConversation room, String answer) {
        ChatMessage user = messages.save(ChatMessage.user(room,
                "스쿼트와 런지 운동 영상도 알려주세요. private-user-marker 체중 83kg", LocalDateTime.now()));
        ChatMessage assistant = messages.save(ChatMessage.assistant(room, user, answer, LocalDateTime.now()));
        return new Conversation(room, user, assistant);
    }

    private JsonNode snapshot(Conversation fixture) {
        ChatConversation room = rooms.findById(fixture.room().getId()).orElseThrow();
        ChatMessage user = messages.findById(fixture.user().getId()).orElseThrow();
        ChatMessage assistant = messages.findById(fixture.assistant().getId()).orElseThrow();
        return json.valueToTree(List.of(
                Map.of("roomCount", rooms.count(), "messageCount", messages.count(),
                        "roomId", room.getId(), "active", room.isActive(),
                        "createdAt", room.getCreatedAt(), "updatedAt", room.getUpdatedAt()),
                List.of(user.getId(), user.getContent(), user.getCreatedAt(), user.getRole().name()),
                List.of(assistant.getId(), assistant.getContent(), assistant.getCreatedAt(),
                        assistant.getRole().name(), assistant.getReplyToUserMessage().getId())));
    }

    private ExerciseGuideVideo video(String name) {
        return new ExerciseGuideVideo(name, name + " 기본 자세", "기본 자세를 확인하세요.",
                "https://nfa.kspo.or.kr/video/squat.mp4", "https://nfa.kspo.or.kr/image/squat.jpg",
                "00:45", "하체", "맨몸", "2", "10", SOURCE, SOURCE_URL);
    }

    private ExerciseGuideVideo uniqueVideo(String name) {
        ExerciseGuideVideo base = video(name);
        return new ExerciseGuideVideo(base.exerciseName(), base.title(), base.description(),
                base.videoUrl() + "?exercise=" + name, base.imageUrl(), base.duration(),
                base.bodyPart(), base.equipment(), base.sets(), base.repetitions(), base.source(), base.sourceUrl());
    }

    private ExerciseVideoProviderException providerFailure() {
        return new ExerciseVideoProviderException(ExerciseVideoProviderException.Code.PROVIDER_UNAVAILABLE);
    }

    private JsonNode getGuides(Member owner, long assistantId) throws Exception {
        return response(mvc.perform(get(guides(owner, assistantId)).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private long createRoom(Member owner) throws Exception {
        return response(mvc.perform(post(chat(owner) + "/rooms").with(asMember(owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString())
                .path("id").asLong();
    }

    private JsonNode send(Member owner, long roomId, String requestId, int expectedStatus) throws Exception {
        return response(mvc.perform(post(chat(owner) + "/rooms/" + roomId + "/messages")
                        .with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("message", "운동 질문", "clientRequestId", requestId))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString());
    }

    private JsonNode response(String body) throws Exception {
        return json.readTree(body);
    }

    private record Conversation(ChatConversation room, ChatMessage user, ChatMessage assistant) { }
}
