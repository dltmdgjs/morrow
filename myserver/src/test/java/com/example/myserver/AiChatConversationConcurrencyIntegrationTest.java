package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.AiChatPersistenceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class AiChatConversationConcurrencyIntegrationTest {
    @Autowired AiChatPersistenceService persistence;
    @Autowired MemberRepository members;
    @Autowired ChatConversationRepository conversations;

    @Test
    void concurrentFirstEntriesAreSerializedByMemberLockIntoOneActiveConversation()
            throws Exception {
        Member member = members.save(new Member(
                "ai-chat-concurrent@example.com", "encoded", "동시성회원"));
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return persistence.getOrCreateHistory(member.getId(), null, null).conversationId();
            });
            var second = executor.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return persistence.getOrCreateHistory(member.getId(), null, null).conversationId();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(first.get(10, TimeUnit.SECONDS))
                    .isEqualTo(second.get(10, TimeUnit.SECONDS));
            assertThat(conversations.countByMemberIdAndActiveTrue(member.getId())).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }
}
