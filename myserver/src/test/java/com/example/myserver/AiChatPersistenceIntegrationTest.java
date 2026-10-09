package com.example.myserver;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.Member;
import com.example.myserver.exception.ChatMessageNotFoundException;
import com.example.myserver.exception.ChatRetryNotAllowedException;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatPersistenceService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class AiChatPersistenceIntegrationTest {
    @Autowired AiChatPersistenceService persistence;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired Clock clock;
    @Autowired JdbcTemplate jdbc;
    private Statistics statistics;

    @AfterEach
    void disableStatistics() {
        if (statistics != null) statistics.setStatisticsEnabled(false);
    }

    @Test
    void firstEntryCreatesOneActiveConversationAndRepeatedEntryReusesIt() {
        Member member = members.save(member("chat-conversation@example.com"));

        var first = persistence.getOrCreateHistory(member.getId(), null, null);
        var second = persistence.getOrCreateHistory(member.getId(), null, 30);

        assertThat(first.conversationId()).isEqualTo(second.conversationId());
        assertThat(first.messages()).isEmpty();
        assertThat(first.hasMore()).isFalse();
        assertThat(first.nextBeforeId()).isNull();
        assertThat(conversations.findAll())
                .filteredOn(conversation -> conversation.getMember().getId().equals(member.getId()))
                .singleElement()
                .satisfies(conversation -> assertThat(conversation.isActive()).isTrue());
    }

    @Test
    void modelHistoryRemainsTwelveChronologicalMessagesAndIncludesCurrentUserOnce() {
        Member member = members.save(member("chat-history-limit@example.com"));
        AiChatPersistenceService.PreparedChat latest = null;
        for (int index = 1; index <= 100; index++) {
            latest = persistence.prepareSend(
                    member.getId(), "질문 " + index, requestId(index));
            if (index < 100) persistence.completeAttempt(member.getId(), latest.conversationId(),
                    latest.userMessage().id(), latest.attemptToken(), "답변 " + index);
        }

        assertThat(latest).isNotNull();
        assertThat(messages.countByConversationId(latest.conversationId())).isEqualTo(199);
        assertThat(latest.history()).hasSize(12);
        assertThat(latest.history())
                .extracting(context -> context.content())
                .containsExactly(
                        "답변 94", "질문 95", "답변 95", "질문 96", "답변 96", "질문 97",
                        "답변 97", "질문 98", "답변 98", "질문 99", "답변 99", "질문 100");
        assertThat(latest.history())
                .filteredOn(context -> context.content().equals("질문 100"))
                .hasSize(1);
    }

    @Test
    void onlyAnsweredPriorTurnsEnterContextAndUnansweredRowsDoNotConsumeTheBound() {
        Member member = members.save(member("chat-usable-history@example.com"));
        var answered = persistence.prepareSend(member.getId(), "오늘 저녁 메뉴 추천해줘", requestId(701));
        persistence.completeAttempt(member.getId(), answered.conversationId(), answered.userMessage().id(),
                answered.attemptToken(), "두부 채소 덮밥은 어때요?");
        ChatConversation conversation = conversations.findById(answered.conversationId()).orElseThrow();
        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage legacy = messages.save(ChatMessage.user(conversation, "답변 있는 이전 질문", now));
        messages.save(ChatMessage.assistant(conversation, legacy, "이전 답변", now));
        messages.save(ChatMessage.user(conversation, "답변 없는 이전 질문", now));
        for (int index = 0; index < 20; index++) {
            var unanswered = persistence.prepareSend(member.getId(), "응답 실패 질문 " + index, requestId(710 + index));
            if (index % 2 == 0) persistence.failAttempt(member.getId(), unanswered.conversationId(),
                    unanswered.userMessage().id(), unanswered.attemptToken());
        }

        var followup = persistence.prepareSend(member.getId(), "그럼 다른 거 추천해줘", requestId(750));

        assertThat(followup.history()).extracting(context -> context.content()).containsExactly(
                "오늘 저녁 메뉴 추천해줘", "두부 채소 덮밥은 어때요?", "답변 있는 이전 질문", "이전 답변", "그럼 다른 거 추천해줘");
        assertThat(followup.history()).extracting(context -> context.role()).containsExactly(
                ChatMessageRole.USER, ChatMessageRole.ASSISTANT, ChatMessageRole.USER,
                ChatMessageRole.ASSISTANT, ChatMessageRole.USER);
        assertThat(persistence.getOrCreateHistory(member.getId(), null, 50).messages()).hasSize(26);
    }

    @Test
    void configuredHistoryBoundIsAppliedBeforeTheProviderWithoutAHardcodedSecondLimit() {
        var configured = new AiChatPersistenceService(members, conversations, messages, clock,
                20, 30, 50, java.time.Duration.ofMinutes(2));
        Member member = members.save(member("chat-configured-history@example.com"));
        for (int index = 1; index <= 12; index++) {
            var turn = configured.prepareSend(member.getId(), "질문 " + index, requestId(800 + index));
            configured.completeAttempt(member.getId(), turn.conversationId(), turn.userMessage().id(),
                    turn.attemptToken(), "답변 " + index);
        }

        var current = configured.prepareSend(member.getId(), "현재 질문", requestId(850));

        assertThat(current.history()).hasSize(20);
        assertThat(current.history().get(0).content()).isEqualTo("답변 3");
        assertThat(current.history().get(19).content()).isEqualTo("현재 질문");
    }

    @Test
    void retryCannotIncludeALateReplyToAnEarlierStillPendingTurn() {
        Member member = members.save(member("chat-late-history@example.com"));
        var earlier = persistence.prepareSend(member.getId(), "앞서 처리 중인 질문", requestId(760));
        var target = persistence.prepareSend(member.getId(), "재시도할 질문", requestId(761));
        persistence.failAttempt(member.getId(), target.conversationId(), target.userMessage().id(), target.attemptToken());
        persistence.completeAttempt(member.getId(), earlier.conversationId(), earlier.userMessage().id(),
                earlier.attemptToken(), "나중에 완료된 앞선 질문의 답변");

        var retry = persistence.prepareRetry(member.getId(), target.userMessage().id());

        assertThat(retry.history()).extracting(context -> context.content()).containsExactly("재시도할 질문");
    }

    @Test
    void retryUsesFreshClaimButExcludesMessagesAfterItsTargetId() {
        Member member = members.save(member("chat-retry-future@example.com"));
        var target = persistence.prepareSend(
                member.getId(), "과거 실패 질문", requestId(501));
        var failed = persistence.failAttempt(
                member.getId(),
                target.conversationId(),
                target.userMessage().id(),
                target.attemptToken());
        assertThat(failed.status()).isEqualTo(ChatResponseStatus.FAILED);

        var future = persistence.prepareSend(
                member.getId(), "미래 질문", requestId(502));
        persistence.completeAttempt(
                member.getId(),
                future.conversationId(),
                future.userMessage().id(),
                future.attemptToken(),
                "미래 답변");

        var retry = persistence.prepareRetry(member.getId(), target.userMessage().id());

        assertThat(retry.disposition())
                .isEqualTo(AiChatPersistenceService.ClaimDisposition.GENERATE);
        assertThat(retry.history()).extracting(context -> context.content())
                .containsExactly("과거 실패 질문")
                .doesNotContain("미래 질문", "미래 답변");
    }

    @Test
    void retryIsMemberIsolatedRejectsAssistantIdsAndReusesSucceededReply() {
        Member owner = members.save(member("chat-owner@example.com"));
        Member other = members.save(member("chat-other@example.com"));
        var prepared = persistence.prepareSend(owner.getId(), "내 질문", requestId(101));

        assertThatThrownBy(() -> persistence.prepareRetry(other.getId(), prepared.userMessage().id()))
                .isInstanceOf(ChatMessageNotFoundException.class);

        var completed = persistence.completeAttempt(
                owner.getId(),
                prepared.conversationId(),
                prepared.userMessage().id(),
                prepared.attemptToken(),
                "내 답변");
        var retry = persistence.prepareRetry(owner.getId(), prepared.userMessage().id());

        assertThat(completed.status()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(retry.disposition())
                .isEqualTo(AiChatPersistenceService.ClaimDisposition.SUCCEEDED);
        assertThat(retry.userMessage().responseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(retry.existingAssistant()).isEqualTo(completed.response().assistantMessage());
        assertThat(messages.countByConversationId(prepared.conversationId())).isEqualTo(2);
        assertThatThrownBy(() -> persistence.prepareRetry(
                owner.getId(), completed.response().assistantMessage().id()))
                .isInstanceOf(ChatRetryNotAllowedException.class);
    }

    @Test
    void cursorPaginationUsesExclusiveIdBoundOrdersAscendingAndNeverDuplicates() {
        Member member = members.save(member("chat-pagination@example.com"));
        long conversationId = persistence
                .getOrCreateHistory(member.getId(), null, null)
                .conversationId();
        ChatConversation conversation = conversations.findById(conversationId).orElseThrow();
        List<Long> expectedIds = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now(clock);
        for (int index = 1; index <= 100; index++) {
            expectedIds.add(messages.save(ChatMessage.user(
                    conversation, "legacy " + index, now.plusNanos(index))).getId());
        }
        entityManager.flush();

        List<Long> loadedIds = new ArrayList<>();
        Long beforeId = null;
        int pageCount = 0;
        do {
            var page = persistence.getOrCreateHistory(member.getId(), beforeId, 30);
            pageCount++;
            assertThat(page.messages()).extracting(message -> message.id()).isSorted();
            loadedIds.addAll(page.messages().stream().map(message -> message.id()).toList());
            beforeId = page.nextBeforeId();
            if (!page.hasMore()) assertThat(beforeId).isNull();
        } while (beforeId != null);

        assertThat(pageCount).isEqualTo(4);
        assertThat(new HashSet<>(loadedIds)).hasSize(100);
        assertThat(loadedIds).containsExactlyInAnyOrderElementsOf(expectedIds);

        var first = persistence.getOrCreateHistory(member.getId(), null, 30);
        assertThat(first.messages()).extracting(message -> message.id())
                .containsExactlyElementsOf(expectedIds.subList(70, 100));
        assertThat(first.hasMore()).isTrue();
        assertThat(first.nextBeforeId()).isEqualTo(expectedIds.get(70));
        var second = persistence.getOrCreateHistory(
                member.getId(), first.nextBeforeId(), 30);
        assertThat(second.messages()).extracting(message -> message.id())
                .doesNotContainAnyElementsOf(
                        first.messages().stream().map(message -> message.id()).toList());
    }

    @Test
    void cursorFromAnotherMemberIsOnlyANumericBoundAndCannotExposeTheirRows() {
        Member owner = members.save(member("chat-cursor-owner@example.com"));
        Member other = members.save(member("chat-cursor-other@example.com"));
        var ownerMessage = persistence.prepareSend(
                owner.getId(), "owner", requestId(201));
        var otherMessage = persistence.prepareSend(
                other.getId(), "other", requestId(202));

        var page = persistence.getOrCreateHistory(
                owner.getId(), otherMessage.userMessage().id(), 30);

        assertThat(page.messages())
                .extracting(message -> message.id())
                .containsOnly(ownerMessage.userMessage().id())
                .doesNotContain(otherMessage.userMessage().id());
    }

    @Test
    void legacyRowsUseBatchFallbackAndStalePendingIsExpiredOnHistoryRead() {
        Member member = members.save(member("chat-legacy@example.com"));
        long conversationId = persistence
                .getOrCreateHistory(member.getId(), null, null)
                .conversationId();
        ChatConversation conversation = conversations.findById(conversationId).orElseThrow();
        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage answered = messages.save(ChatMessage.user(
                conversation, "answered legacy", now.minusMinutes(5)));
        ChatMessage unanswered = messages.save(ChatMessage.user(
                conversation, "failed legacy", now.minusMinutes(4)));
        messages.save(ChatMessage.assistant(
                conversation, answered, "legacy answer", now.minusMinutes(3)));
        ChatMessage stale = messages.save(ChatMessage.pendingUser(
                conversation,
                "stale pending",
                requestId(301),
                requestId(302),
                now.minusMinutes(3)));
        Long staleId = stale.getId();
        entityManager.flush();
        entityManager.clear();

        var page = persistence.getOrCreateHistory(member.getId(), null, 30);

        assertThat(page.messages())
                .filteredOn(message -> message.id().equals(answered.getId()))
                .singleElement()
                .extracting(message -> message.responseStatus())
                .isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(page.messages())
                .filteredOn(message -> message.id().equals(unanswered.getId()))
                .singleElement()
                .extracting(message -> message.responseStatus())
                .isEqualTo(ChatResponseStatus.FAILED);
        assertThat(page.messages())
                .filteredOn(message -> message.id().equals(staleId))
                .singleElement()
                .extracting(message -> message.responseStatus())
                .isEqualTo(ChatResponseStatus.FAILED);
        entityManager.clear();
        assertThat(messages.findById(staleId).orElseThrow().getProcessingToken()).isNull();
    }

    @Test
    void staleAttemptTokenCannotCompleteOrFailANewerClaim() {
        Member member = members.save(member("chat-stale-owner@example.com"));
        long conversationId = persistence
                .getOrCreateHistory(member.getId(), null, null)
                .conversationId();
        ChatConversation conversation = conversations.findById(conversationId).orElseThrow();
        LocalDateTime old = LocalDateTime.now(clock).minusMinutes(3);
        ChatMessage stale = messages.save(ChatMessage.pendingUser(
                conversation,
                "stale owner",
                requestId(401),
                requestId(402),
                old));
        entityManager.flush();
        Long userMessageId = stale.getId();

        var reclaimed = persistence.prepareRetry(member.getId(), userMessageId);
        assertThat(reclaimed.disposition())
                .isEqualTo(AiChatPersistenceService.ClaimDisposition.GENERATE);
        assertThat(reclaimed.attemptToken()).isNotEqualTo(requestId(402));

        var staleCompletion = persistence.completeAttempt(
                member.getId(), conversationId, userMessageId, requestId(402), "늦은 답변");
        var staleFailure = persistence.failAttempt(
                member.getId(), conversationId, userMessageId, requestId(402));
        assertThat(staleCompletion.status()).isEqualTo(ChatResponseStatus.PENDING);
        assertThat(staleCompletion.response().assistantMessage()).isNull();
        assertThat(staleFailure.status()).isEqualTo(ChatResponseStatus.PENDING);

        var completed = persistence.completeAttempt(
                member.getId(),
                conversationId,
                userMessageId,
                reclaimed.attemptToken(),
                "새 attempt 답변");
        assertThat(completed.status()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(messages.findByReplyToUserMessageId(userMessageId)).isPresent();

        Long assistantId = completed.response().assistantMessage().id();
        var lateFailureAfterSuccess = persistence.failAttempt(
                member.getId(), conversationId, userMessageId, requestId(402));
        var lateCompletionAfterSuccess = persistence.completeAttempt(
                member.getId(), conversationId, userMessageId, requestId(402), "더 늦은 답변");
        assertThat(lateFailureAfterSuccess.status()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(lateCompletionAfterSuccess.status()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(lateFailureAfterSuccess.response().assistantMessage().id())
                .isEqualTo(assistantId);
        assertThat(lateCompletionAfterSuccess.response().assistantMessage().id())
                .isEqualTo(assistantId);
        assertThat(messages.countByConversationId(conversationId)).isEqualTo(2);
    }

    @Test
    void invalidPageArgumentsAreRejectedBeforeConversationCreation() {
        Member member = members.save(member("chat-invalid-page@example.com"));

        assertThatThrownBy(() -> persistence.getOrCreateHistory(member.getId(), 0L, 30))
                .isInstanceOf(com.example.myserver.exception.InvalidChatCursorException.class);
        assertThatThrownBy(() -> persistence.getOrCreateHistory(member.getId(), null, 51))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(conversations.countByMemberIdAndActiveTrue(member.getId())).isZero();
    }

    @Test
    void databaseUniqueScopeRejectsSameConversationButAllowsAnotherConversation() {
        Member member = members.save(member("chat-db-unique@example.com"));
        LocalDateTime now = LocalDateTime.now(clock);
        ChatConversation first = conversations.save(new ChatConversation(member, now));
        ChatConversation second = conversations.save(new ChatConversation(member, now));
        entityManager.flush();
        String requestId = requestId(601);

        assertThat(insertPendingFixture(first.getId(), requestId, requestId(602), now)).isOne();
        assertThatThrownBy(() -> insertPendingFixture(
                first.getId(), requestId, requestId(603), now))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(insertPendingFixture(second.getId(), requestId, requestId(604), now)).isOne();
    }

    @Test
    void pageQueryStatementAndHydrationCountsStayBoundedFromOneHundredToOneThousandRows() {
        Member smallMember = members.save(member("chat-query-small@example.com"));
        Member largeMember = members.save(member("chat-query-large@example.com"));
        long smallConversationId = persistence
                .getOrCreateHistory(smallMember.getId(), null, null)
                .conversationId();
        long largeConversationId = persistence
                .getOrCreateHistory(largeMember.getId(), null, null)
                .conversationId();
        ChatConversation small = conversations.findById(smallConversationId).orElseThrow();
        ChatConversation large = conversations.findById(largeConversationId).orElseThrow();
        LocalDateTime now = LocalDateTime.now(clock);
        for (int index = 1; index <= 100; index++) {
            messages.save(ChatMessage.pendingUser(
                    small,
                    "small " + index,
                    requestId(10_000 + index),
                    requestId(20_000 + index),
                    now));
        }
        for (int index = 1; index <= 1_000; index++) {
            messages.save(ChatMessage.pendingUser(
                    large,
                    "large " + index,
                    requestId(30_000 + index),
                    requestId(40_000 + index),
                    now));
        }
        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);

        QueryMetrics smallMetrics = queryMetrics(smallMember.getId());
        QueryMetrics largeMetrics = queryMetrics(largeMember.getId());

        assertThat(smallMetrics.messageCount()).isEqualTo(30);
        assertThat(largeMetrics.messageCount()).isEqualTo(30);
        assertThat(smallMetrics.statementCount()).isEqualTo(largeMetrics.statementCount());
        assertThat(largeMetrics.statementCount()).isLessThanOrEqualTo(5);
        assertThat(smallMetrics.entityLoadCount()).isEqualTo(largeMetrics.entityLoadCount());
        assertThat(largeMetrics.entityLoadCount()).isBetween(30L, 35L);
    }

    private QueryMetrics queryMetrics(Long memberId) {
        entityManager.clear();
        statistics.clear();
        var page = persistence.getOrCreateHistory(memberId, null, 30);
        return new QueryMetrics(
                statistics.getPrepareStatementCount(),
                statistics.getEntityLoadCount(),
                page.messages().size());
    }

    private record QueryMetrics(
            long statementCount, long entityLoadCount, int messageCount) {}

    private int insertPendingFixture(
            Long conversationId,
            String clientRequestId,
            String processingToken,
            LocalDateTime now) {
        return jdbc.update("""
                insert into chat_messages(
                    content, created_at, role, conversation_id,
                    client_request_id, response_status,
                    processing_token, processing_started_at)
                values (?, ?, 'USER', ?, ?, 'PENDING', ?, ?)
                """,
                "unique fixture",
                now,
                conversationId,
                clientRequestId,
                processingToken,
                now);
    }

    private static String requestId(int value) {
        return String.format("00000000-0000-0000-0000-%012d", value);
    }

    private static Member member(String email) {
        return new Member(email, "encoded", "채팅회원");
    }
}
