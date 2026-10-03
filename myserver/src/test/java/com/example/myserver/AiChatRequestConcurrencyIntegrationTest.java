package com.example.myserver;

import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatRequestConcurrencyIntegrationTest {
    private static final String REQUEST_ID =
            "550e8400-e29b-41d4-a716-446655449000";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AiChatGenerator generator;
    private final List<Long> fixtureMemberIds = new ArrayList<>();

    @AfterEach
    void removeOnlyThisTestsFixtures() {
        for (Long memberId : fixtureMemberIds) {
            List<Long> conversationIds = jdbc.queryForList(
                    "select id from chat_conversations where member_id = ?",
                    Long.class,
                    memberId);
            for (Long conversationId : conversationIds) {
                jdbc.update(
                        "delete from chat_messages where conversation_id = ? and role = 'ASSISTANT'",
                        conversationId);
                jdbc.update("delete from chat_messages where conversation_id = ?", conversationId);
            }
            jdbc.update("delete from chat_conversations where member_id = ?", memberId);
            jdbc.update("delete from members where id = ?", memberId);
        }
        fixtureMemberIds.clear();
    }

    @Test
    void concurrentDuplicateInitialPostsCreateAndGenerateExactlyOnce() throws Exception {
        Member member = saveFixture(new Member(
                "chat-concurrent-request@example.com", "encoded", "동시요청회원"));
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenAnswer(invocation -> {
            providerCalls.incrementAndGet();
            providerEntered.countDown();
            assertThat(releaseProvider.await(5, TimeUnit.SECONDS)).isTrue();
            return "한 번만 생성한 답변";
        });

        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> send(member.getId(), REQUEST_ID, "같은 질문"));
            assertThat(providerEntered.await(5, TimeUnit.SECONDS)).isTrue();
            var duplicate = executor.submit(() -> send(
                    member.getId(), REQUEST_ID.toUpperCase(), "같은 질문"));

            MvcResult pending = duplicate.get(5, TimeUnit.SECONDS);
            assertThat(pending.getResponse().getStatus()).isEqualTo(202);
            assertThat(objectMapper.readTree(pending.getResponse().getContentAsString())
                    .path("userMessage").path("responseStatus").asText())
                    .isEqualTo("PENDING");
            assertThat(objectMapper.readTree(pending.getResponse().getContentAsString())
                    .path("assistantMessage").isNull()).isTrue();

            long inFlightUserId = messages.findAll().stream()
                    .filter(message -> REQUEST_ID.equals(message.getClientRequestId()))
                    .findFirst().orElseThrow().getId();
            MvcResult pendingRetry = executor.submit(
                    () -> retry(member.getId(), inFlightUserId))
                    .get(5, TimeUnit.SECONDS);
            assertThat(pendingRetry.getResponse().getStatus()).isEqualTo(202);

            releaseProvider.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(201);
        } finally {
            releaseProvider.countDown();
            executor.shutdownNow();
        }

        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        var user = messages.findAll().stream()
                .filter(message -> message.getConversation().getId().equals(conversationId))
                .filter(message -> REQUEST_ID.equals(message.getClientRequestId()))
                .findFirst()
                .orElseThrow();
        assertThat(providerCalls).hasValue(1);
        assertThat(messages.countByConversationIdAndClientRequestId(
                conversationId, REQUEST_ID)).isOne();
        assertThat(messages.findByReplyToUserMessageId(user.getId())).isPresent();
        assertThat(user.getResponseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
    }

    @Test
    void concurrentRetryAndIdempotentPostShareTheSameUserRowClaim() throws Exception {
        Member member = saveFixture(new Member(
                "chat-concurrent-retry@example.com", "encoded", "동시재시도회원"));
        CountDownLatch retryProviderEntered = new CountDownLatch(1);
        CountDownLatch releaseRetryProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenAnswer(invocation -> {
                    if (providerCalls.incrementAndGet() == 1) {
                        throw new com.example.myserver.exception.AiChatProviderUnavailableException();
                    }
                    retryProviderEntered.countDown();
                    assertThat(releaseRetryProvider.await(5, TimeUnit.SECONDS)).isTrue();
                    return "재시도 한 번의 답변";
                });

        MvcResult failed = send(member.getId(), REQUEST_ID, "복구할 질문");
        assertThat(failed.getResponse().getStatus()).isEqualTo(503);
        long userMessageId = objectMapper.readTree(failed.getResponse().getContentAsString())
                .path("userMessage").path("id").asLong();

        var executor = Executors.newFixedThreadPool(2);
        try {
            var retry = executor.submit(() -> retry(member.getId(), userMessageId));
            assertThat(retryProviderEntered.await(5, TimeUnit.SECONDS)).isTrue();
            var repeatedPost = executor.submit(() -> send(
                    member.getId(), REQUEST_ID, "복구할 질문"));

            assertThat(repeatedPost.get(5, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(202);
            releaseRetryProvider.countDown();
            assertThat(retry.get(5, TimeUnit.SECONDS).getResponse().getStatus()).isEqualTo(200);
        } finally {
            releaseRetryProvider.countDown();
            executor.shutdownNow();
        }

        var user = messages.findById(userMessageId).orElseThrow();
        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        assertThat(providerCalls).hasValue(2); // one failed initial + one claimed retry
        assertThat(user.getResponseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(messages.findByReplyToUserMessageId(userMessageId)).isPresent();
        assertThat(messages.countByConversationIdAndClientRequestId(
                conversationId, REQUEST_ID)).isOne();
    }

    @Test
    void concurrentRetriesAllowOnlyOneProviderCallAndOneAssistant() throws Exception {
        String requestId = "550e8400-e29b-41d4-a716-446655449001";
        Member member = saveFixture(new Member(
                "chat-two-retries@example.com", "encoded", "두재시도회원"));
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(generator.generate(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenAnswer(invocation -> {
            if (providerCalls.incrementAndGet() == 1) {
                throw new com.example.myserver.exception.AiChatProviderUnavailableException();
            }
            providerEntered.countDown();
            assertThat(releaseProvider.await(5, TimeUnit.SECONDS)).isTrue();
            return "유일한 retry 답변";
        });
        MvcResult failed = send(member.getId(), requestId, "retry 경쟁 질문");
        long userMessageId = objectMapper.readTree(failed.getResponse().getContentAsString())
                .path("userMessage").path("id").asLong();

        var executor = Executors.newFixedThreadPool(2);
        try {
            var firstRetry = executor.submit(() -> retry(member.getId(), userMessageId));
            assertThat(providerEntered.await(5, TimeUnit.SECONDS)).isTrue();
            var secondRetry = executor.submit(() -> retry(member.getId(), userMessageId));

            assertThat(secondRetry.get(5, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(202);
            releaseProvider.countDown();
            assertThat(firstRetry.get(5, TimeUnit.SECONDS).getResponse().getStatus())
                    .isEqualTo(200);
        } finally {
            releaseProvider.countDown();
            executor.shutdownNow();
        }

        assertThat(providerCalls).hasValue(2); // initial failure + exactly one retry
        assertThat(messages.findById(userMessageId).orElseThrow().getResponseStatus())
                .isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(messages.findByReplyToUserMessageId(userMessageId)).isPresent();
    }

    private MvcResult send(Long memberId, String requestId, String message) throws Exception {
        return mvc.perform(post("/api/members/{memberId}/chat/messages", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "message", message,
                                "clientRequestId", requestId))))
                .andReturn();
    }

    private MvcResult retry(Long memberId, Long userMessageId) throws Exception {
        return mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry",
                        memberId,
                        userMessageId)
                        .with(asMember(memberId)))
                .andReturn();
    }

    private Member saveFixture(Member member) {
        Member saved = members.save(member);
        fixtureMemberIds.add(saved.getId());
        return saved;
    }
}
