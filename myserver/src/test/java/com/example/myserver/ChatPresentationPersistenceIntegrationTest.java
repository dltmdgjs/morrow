package com.example.myserver;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatMessageResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.exception.ChatMessageNotFoundException;
import com.example.myserver.exception.ChatRoomNotFoundException;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatPersistenceService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.example.myserver.support.ChatPresentationFixtures.daily;
import static com.example.myserver.support.ChatPresentationFixtures.missingAndZero;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class ChatPresentationPersistenceIntegrationTest {
    @Autowired AiChatPersistenceService persistence;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository rooms;
    @Autowired ChatMessageRepository messages;
    @Autowired EntityManager entityManager;
    @Autowired JdbcTemplate jdbc;

    @Test void savesAtomicAssistantSnapshotAndReopensTheSameValuesAfterProfileChanges() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "오늘 섭취량 분석해줘");
        var completed = complete(owner, turn, daily(479.0));
        Long assistantId = completed.response().assistantMessage().id();
        owner.updateProfile("이름 변경", Gender.FEMALE, 40, new BigDecimal("170"),
                new BigDecimal("60"), 3000, ActivityLevel.MODERATE);
        entityManager.flush(); entityManager.clear();

        var restored = persistence.getRoomHistory(owner.getId(), room, null, 30);
        assertThat(restored.messages()).hasSize(2);
        assertThat(restored.messages().get(0).presentation()).isNull();
        assertThat(restored.messages().get(1).id()).isEqualTo(assistantId);
        assertThat(restored.messages().get(1).presentation()).isEqualTo(daily(479.0));
        assertThat(messages.findById(assistantId).orElseThrow().getPresentationJson()).contains("479.0");
        assertThat(members.findById(owner.getId()).orElseThrow().getDailyCalorieGoal()).isEqualTo(3000);
    }

    @Test void statusDuplicateSendRetryAndRepeatedCompletionPreserveTheFirstSnapshot() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "섭취 분석");
        var initial = complete(owner, turn, daily(479.0)).response().assistantMessage();
        var repeated = complete(owner, turn, daily(999.0)).response().assistantMessage();
        var duplicate = persistence.prepareSend(owner.getId(), room, "섭취 분석", turn.userMessage().clientRequestId());
        var retry = persistence.prepareRetry(owner.getId(), room, turn.userMessage().id());
        assertThat(repeated).isEqualTo(initial);
        assertThat(duplicate.existingAssistant()).isEqualTo(initial);
        assertThat(retry.existingAssistant()).isEqualTo(initial);
        assertThat(persistence.getStatus(owner.getId(), room, turn.userMessage().id()).assistantMessage()).isEqualTo(initial);
        assertThat(messages.countByConversationId(room)).isEqualTo(2);
    }

    @Test void cursorPaginationKeepsEachSnapshotWithoutDuplicateOrLatestRecordRecalculation() {
        Member owner = member(); long room = room(owner);
        List<Long> expected = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            var turn = prepare(owner, room, "질문 " + index);
            expected.add(complete(owner, turn, daily(100.0 + index)).response().assistantMessage().id());
        }
        List<ChatMessageResponse> loaded = new ArrayList<>(); Long cursor = null;
        do {
            var page = persistence.getRoomHistory(owner.getId(), room, cursor, 2);
            loaded.addAll(page.messages().stream().filter(message -> message.role() == ChatMessageRole.ASSISTANT).toList());
            cursor = page.nextBeforeId();
        } while (cursor != null);
        assertThat(loaded).extracting(ChatMessageResponse::id).containsExactly(expected.get(2), expected.get(1), expected.get(0));
        assertThat(loaded).extracting(message -> message.presentation().blocks().get(0).consumed().calories())
                .containsExactly(102.0, 101.0, 100.0);
    }

    @Test void anotherRoomAndAnotherMemberCannotReadTheSnapshot() {
        Member owner = member(), other = member(); long a = room(owner), b = room(owner);
        var turn = prepare(owner, a, "내 섭취 분석"); complete(owner, turn, daily(479.0));
        assertThat(persistence.getRoomHistory(owner.getId(), b, null, 30).messages()).isEmpty();
        assertThatThrownBy(() -> persistence.getStatus(owner.getId(), b, turn.userMessage().id()))
                .isInstanceOf(ChatMessageNotFoundException.class);
        assertThatThrownBy(() -> persistence.getStatus(other.getId(), turn.userMessage().id()))
                .isInstanceOf(ChatMessageNotFoundException.class);
        assertThatThrownBy(() -> persistence.getRoomHistory(other.getId(), a, null, 30))
                .isInstanceOf(ChatRoomNotFoundException.class);
    }

    @Test void invalidSnapshotDoesNotPreventSuccessfulTextReply() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "기록 분석");
        var unsupported = new ChatPresentationResponse(9, daily(479.0).blocks());
        var result = complete(owner, turn, unsupported);
        assertThat(result.status()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(result.response().assistantMessage().content()).isEqualTo("저장된 답변");
        assertThat(result.response().assistantMessage().presentation()).isNull();
    }

    @Test void staleAttemptCannotWriteAGuiAndFailedRetryCanSaveOneOnTheSameUserRow() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "기록 분석");
        persistence.failAttempt(owner.getId(), room, turn.userMessage().id(), turn.attemptToken());
        var retry = persistence.prepareRetry(owner.getId(), room, turn.userMessage().id());
        var late = complete(owner, turn, daily(999.0));
        assertThat(late.status()).isEqualTo(ChatResponseStatus.PENDING);
        assertThat(late.response().assistantMessage()).isNull();
        assertThat(messages.countByConversationId(room)).isOne();
        var completed = complete(owner, retry, daily(479.0));
        assertThat(completed.response().userMessage().id()).isEqualTo(turn.userMessage().id());
        assertThat(completed.response().assistantMessage().presentation()).isEqualTo(daily(479.0));
        assertThat(messages.countByConversationId(room)).isEqualTo(2);
    }

    @Test void invalidAssistantContentCannotLeaveASnapshotRow() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "기록 분석");
        // Entity validation rejects the entire assistant before a snapshot can be inserted.
        // The surrounding test transaction is deliberately retained to inspect message rows.
        assertThatThrownBy(() -> persistence.completeAttempt(owner.getId(), room, turn.userMessage().id(),
                turn.attemptToken(), " ", daily(479.0))).isInstanceOf(IllegalArgumentException.class);
        assertThat(messages.countByConversationId(room)).isOne();
    }

    @Test void damagedStoredOptionalJsonFallsBackToTextWithoutLosingTheMessage() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "기록 분석");
        long assistantId = complete(owner, turn, daily(479.0)).response().assistantMessage().id();
        entityManager.flush(); entityManager.clear();
        jdbc.update("update chat_messages set presentation_json = ? where id = ?", "{bad-json", assistantId);
        var status = persistence.getStatus(owner.getId(), room, turn.userMessage().id());
        assertThat(status.assistantMessage().content()).isEqualTo("저장된 답변");
        assertThat(status.assistantMessage().presentation()).isNull();
        assertThat(status.userMessage().responseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
    }

    @Test void legacyTextOnlyRowsAndOldConstructorRemainCompatible() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "이전 질문");
        var completed = persistence.completeAttempt(owner.getId(), room, turn.userMessage().id(), turn.attemptToken(), "이전 답변");
        assertThat(completed.response().assistantMessage().presentation()).isNull();
        assertThat(new ChatMessageResponse(1L, ChatMessageRole.ASSISTANT, "구버전", null, null, LocalDateTime.now()).presentation()).isNull();
        entityManager.flush(); entityManager.clear();
        assertThat(persistence.getRoomHistory(owner.getId(), room, null, 30).messages().get(1).presentation()).isNull();
    }

    @Test void missingAndZeroSurviveDatabaseRoundTripAndDeleteRemovesTheSnapshotsWithTheRoom() {
        Member owner = member(); long room = room(owner);
        var turn = prepare(owner, room, "주간 비교"); complete(owner, turn, missingAndZero());
        entityManager.flush(); entityManager.clear();
        assertThat(persistence.getStatus(owner.getId(), room, turn.userMessage().id()).assistantMessage().presentation())
                .isEqualTo(missingAndZero());
        // Status and DELETE are separate requests in production; do not retain the prior
        // request's managed reply/user entities while the bulk-delete removes them.
        entityManager.clear();
        persistence.deleteRoom(owner.getId(), room); entityManager.flush();
        assertThat(messages.countByConversationId(room)).isZero();
        assertThat(rooms.existsById(room)).isFalse();
    }

    private Member member() { return members.save(new Member("gui-" + UUID.randomUUID() + "@example.invalid", "encoded", "검증회원")); }
    private long room(Member owner) { return persistence.createRoom(owner.getId(), null).id(); }
    private AiChatPersistenceService.PreparedChat prepare(Member owner, long room, String content) {
        return persistence.prepareSend(owner.getId(), room, content, UUID.randomUUID().toString());
    }
    private AiChatPersistenceService.PersistedOutcome complete(Member owner, AiChatPersistenceService.PreparedChat turn,
                                                              ChatPresentationResponse presentation) {
        return persistence.completeAttempt(owner.getId(), turn.conversationId(), turn.userMessage().id(),
                turn.attemptToken(), "저장된 답변", presentation);
    }
}
