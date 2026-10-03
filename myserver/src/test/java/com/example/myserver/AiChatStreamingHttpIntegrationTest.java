package com.example.myserver;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatStreamingGenerator;
import com.example.myserver.service.AiChatStreamingService;
import com.example.myserver.service.AiChatStreamEventSink;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import com.example.myserver.dto.chat.ChatStreamFailedEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AiChatStreamingHttpIntegrationTest {
    private static final String REQUEST_ID =
            "550e8400-e29b-41d4-a716-446655440142";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;
    @Autowired ChatMessageRepository messages;
    @Autowired AiChatStreamingService streamingService;
    @MockitoBean AiChatStreamingGenerator generator;

    @Test
    void sseContractIsOrderedAndFinalAssistantIsPersistedExactlyOnce() throws Exception {
        Member member = members.save(new Member(
                "ai-chat-stream-http@example.com", "encoded", "스트리밍회원"));
        AtomicBoolean transactionActiveAtSubscription = new AtomicBoolean(true);
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.defer(() -> {
            transactionActiveAtSubscription.set(
                    TransactionSynchronizationManager.isActualTransactionActive());
            return Flux.just("최근", " 7일", " 운동");
        }));

        String body = stream(member.getId(), REQUEST_ID, "이번 주 운동량 어때?");

        assertThat(body)
                .contains("event:accepted", "\"generationStarted\":true")
                .contains("event:delta", "\"sequence\":1", "\"sequence\":2", "\"sequence\":3")
                .contains("event:completed", "\"responseStatus\":\"SUCCEEDED\"")
                .doesNotContain("processingToken", "healthContext");
        assertThat(body.indexOf("event:accepted"))
                .isLessThan(body.indexOf("event:delta"));
        assertThat(body.indexOf("event:delta"))
                .isLessThan(body.indexOf("event:completed"));
        assertThat(transactionActiveAtSubscription).isFalse();

        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        var user = messages.findAll().stream()
                .filter(message -> message.getConversation().getId().equals(conversationId))
                .filter(message -> REQUEST_ID.equals(message.getClientRequestId()))
                .findFirst().orElseThrow();
        var assistant = messages.findByReplyToUserMessageId(user.getId()).orElseThrow();
        assertThat(user.getResponseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(assistant.getRole()).isEqualTo(ChatMessageRole.ASSISTANT);
        assertThat(assistant.getContent()).isEqualTo("최근 7일 운동");
        assertThat(messages.countByConversationIdAndClientRequestId(
                conversationId, REQUEST_ID)).isOne();
    }

    @Test
    void duplicateStreamWhileFirstIsPendingDoesNotStartAnotherProvider() throws Exception {
        String requestId = "550e8400-e29b-41d4-a716-446655440143";
        Member member = members.save(new Member(
                "ai-chat-stream-concurrent@example.com", "encoded", "스트리밍동시회원"));
        CountDownLatch providerEntered = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        AtomicInteger providerCalls = new AtomicInteger();
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.create(sink -> {
            providerCalls.incrementAndGet();
            sink.next("부분");
            providerEntered.countDown();
            try {
                if (!releaseProvider.await(5, TimeUnit.SECONDS)) {
                    sink.error(new IllegalStateException("test provider timeout"));
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                sink.error(e);
                return;
            }
            sink.next(" 완료");
            sink.complete();
        }));

        MvcResult first = startStream(member.getId(), requestId, "같은 질문");
        assertThat(providerEntered.await(5, TimeUnit.SECONDS)).isTrue();
        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        var inFlightUser = messages.findAll().stream()
                .filter(message -> requestId.equals(message.getClientRequestId()))
                .findFirst().orElseThrow();
        assertThat(inFlightUser.getResponseStatus()).isEqualTo(ChatResponseStatus.PENDING);
        assertThat(messages.findByReplyToUserMessageId(inFlightUser.getId())).isEmpty();
        String duplicate = finish(startStream(member.getId(), requestId, "같은 질문"));

        assertThat(duplicate)
                .contains("event:accepted", "\"generationStarted\":false", "\"responseStatus\":\"PENDING\"")
                .doesNotContain("event:delta", "event:completed", "event:failed");
        releaseProvider.countDown();
        String firstBody = finish(first);
        assertThat(firstBody).contains("event:completed");
        assertThat(providerCalls).hasValue(1);
        verify(generator, times(1)).stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());

        var user = messages.findAll().stream()
                .filter(message -> requestId.equals(message.getClientRequestId()))
                .findFirst().orElseThrow();
        assertThat(messages.countByConversationIdAndClientRequestId(
                conversationId, requestId)).isOne();
        assertThat(messages.findByReplyToUserMessageId(user.getId())).isPresent();
    }

    @Test
    void succeededRequestStreamsExistingPairWithoutProviderReentry() throws Exception {
        String requestId = "550e8400-e29b-41d4-a716-446655440144";
        Member member = members.save(new Member(
                "ai-chat-stream-idempotent@example.com", "encoded", "스트리밍멱등회원"));
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.just("기존 답변"));

        stream(member.getId(), requestId, "멱등 질문");
        String repeated = stream(member.getId(), requestId, "멱등 질문");

        assertThat(repeated)
                .contains("event:accepted", "\"generationStarted\":false", "event:completed")
                .doesNotContain("event:delta", "event:failed");
        verify(generator, times(1)).stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());
    }

    @Test
    void failedUserRetriesThroughStreamingWithoutCreatingAnotherUser() throws Exception {
        String requestId = "550e8400-e29b-41d4-a716-446655440145";
        Member member = members.save(new Member(
                "ai-chat-stream-retry@example.com", "encoded", "스트리밍재시도회원"));
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.error(new AiChatProviderUnavailableException()))
                .thenReturn(Flux.just("재시도 성공"));

        String failed = stream(member.getId(), requestId, "재시도 질문");
        assertThat(failed).contains("event:failed", "\"responseStatus\":\"FAILED\"");
        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        var user = messages.findAll().stream()
                .filter(message -> requestId.equals(message.getClientRequestId()))
                .findFirst().orElseThrow();

        String retried = finish(startRetry(member.getId(), user.getId()));

        assertThat(retried)
                .contains("event:accepted", "\"generationStarted\":true")
                .contains("event:delta", "event:completed")
                .doesNotContain("event:failed");
        assertThat(messages.countByConversationIdAndClientRequestId(
                conversationId, requestId)).isOne();
        assertThat(messages.findByReplyToUserMessageId(user.getId())).isPresent();
        assertThat(messages.findById(user.getId()).orElseThrow().getResponseStatus())
                .isEqualTo(ChatResponseStatus.SUCCEEDED);
        verify(generator, times(2)).stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList());
    }

    @Test
    void disconnectedDeliveryStillCompletesProviderAndHistoryRecoversFinalPair() throws Exception {
        String requestId = "550e8400-e29b-41d4-a716-446655440146";
        Member member = members.save(new Member(
                "ai-chat-stream-disconnect@example.com", "encoded", "스트리밍단절회원"));
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.just("연결 종료", " 뒤 저장"));
        DisconnectingSink sink = new DisconnectingSink();

        streamingService.send(
                member.getId(),
                new ChatMessageRequest("연결 단절 질문", requestId),
                sink);

        assertThat(sink.finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(sink.disconnected).isTrue();
        assertThat(sink.completedDelivered).isFalse();
        long conversationId = conversations
                .findByMemberIdAndActiveTrue(member.getId()).orElseThrow().getId();
        var user = messages.findAll().stream()
                .filter(message -> requestId.equals(message.getClientRequestId()))
                .findFirst().orElseThrow();
        assertThat(user.getResponseStatus()).isEqualTo(ChatResponseStatus.SUCCEEDED);
        assertThat(messages.countByConversationId(conversationId)).isEqualTo(2L);
        assertThat(messages.findByReplyToUserMessageId(user.getId()).orElseThrow().getContent())
                .isEqualTo("연결 종료 뒤 저장");

        String history = mvc.perform(get(
                        "/api/members/{memberId}/chat/messages", member.getId())
                        .with(asMember(member.getId()))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(history)
                .contains("연결 단절 질문", "연결 종료 뒤 저장", "SUCCEEDED");
    }

    @Test
    void preStreamErrorsKeepTheirJsonHttpContractsWhenClientAcceptsJsonFallback()
            throws Exception {
        Member member = members.save(new Member(
                "ai-chat-stream-errors@example.com", "encoded", "스트리밍오류회원"));
        when(generator.stream(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyList()))
                .thenReturn(Flux.just("정상 답변"));

        mvc.perform(post("/api/members/{memberId}/chat/messages/stream", member.getId())
                        .with(asMember(member.getId()))
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "message", "질문",
                                "clientRequestId", "not-a-uuid"))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));

        mvc.perform(post("/api/members/{memberId}/chat/messages/stream", Long.MAX_VALUE)
                        .with(asMember(Long.MAX_VALUE))
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "message", "질문",
                                "clientRequestId", "550e8400-e29b-41d4-a716-446655440147"))))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));

        String conflictRequestId = "550e8400-e29b-41d4-a716-446655440148";
        stream(member.getId(), conflictRequestId, "원래 질문");
        mvc.perform(post("/api/members/{memberId}/chat/messages/stream", member.getId())
                        .with(asMember(member.getId()))
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_JSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "message", "다른 질문",
                                "clientRequestId", conflictRequestId))))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    private String stream(Long memberId, String requestId, String message) throws Exception {
        return finish(startStream(memberId, requestId, message));
    }

    private MvcResult startStream(Long memberId, String requestId, String message) throws Exception {
        return mvc.perform(post("/api/members/{memberId}/chat/messages/stream", memberId)
                        .with(asMember(memberId))
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "message", message,
                                "clientRequestId", requestId))))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    private MvcResult startRetry(Long memberId, Long userMessageId) throws Exception {
        return mvc.perform(post(
                        "/api/members/{memberId}/chat/messages/{userMessageId}/retry/stream",
                        memberId,
                        userMessageId)
                        .with(asMember(memberId))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    private String finish(MvcResult initial) throws Exception {
        initial.getAsyncResult(5_000L);
        MvcResult completed = mvc.perform(asyncDispatch(initial))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();
        return completed.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static class DisconnectingSink implements AiChatStreamEventSink {
        final CountDownLatch finished = new CountDownLatch(1);
        volatile boolean disconnected;
        volatile boolean completedDelivered;

        @Override
        public void accepted(ChatStreamAcceptedEvent event) {}

        @Override
        public void delta(ChatStreamDeltaEvent event) {
            disconnected = true;
            throw new IllegalStateException("client disconnected");
        }

        @Override
        public void completed(ChatStreamCompletedEvent event) {
            if (!disconnected) completedDelivered = true;
        }

        @Override
        public void failed(ChatStreamFailedEvent event) {}

        @Override
        public void complete() {
            finished.countDown();
        }
    }
}
