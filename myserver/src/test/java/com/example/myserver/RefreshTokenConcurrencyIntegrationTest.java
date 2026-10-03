package com.example.myserver;

import com.example.myserver.domain.member.Member;
import com.example.myserver.exception.InvalidRefreshTokenException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RefreshTokenRepository;
import com.example.myserver.service.AuthTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class RefreshTokenConcurrencyIntegrationTest {
    @Autowired AuthTokenService tokens;
    @Autowired MemberRepository members;
    @Autowired RefreshTokenRepository refreshTokens;

    @Test
    void twoConcurrentRotationsAllowExactlyOneWinner() throws Exception {
        Member member = members.save(new Member(
                "refresh-race@example.com", "not-used-for-login", "동시성회원"));
        String raw = tokens.issue(member).refreshToken();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var task = (java.util.concurrent.Callable<Boolean>) () -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    tokens.rotate(raw);
                    return true;
                } catch (InvalidRefreshTokenException expected) {
                    return false;
                }
            };
            var first = executor.submit(task);
            var second = executor.submit(task);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        } finally {
            executor.shutdownNow();
            List<com.example.myserver.domain.auth.RefreshToken> stored = refreshTokens.findAll();
            assertThat(stored).hasSize(2);
            assertThat(stored.stream().filter(token -> token.isActiveAt(Instant.now())).count())
                    .isEqualTo(1);
            refreshTokens.deleteAll();
            members.delete(member);
        }
    }

    @Test
    void concurrentRotationAndLogoutLeaveNoActiveTokenInTheSessionFamily() throws Exception {
        Member member = members.save(new Member(
                "refresh-logout-race@example.com", "not-used-for-login", "로그아웃경합회원"));
        String first = tokens.issue(member).refreshToken();
        String current = tokens.rotate(first).refreshToken();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var rotate = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                try {
                    tokens.rotate(current);
                    return true;
                } catch (InvalidRefreshTokenException expected) {
                    return false;
                }
            });
            var logout = executor.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                // A stale client may still submit the ancestor while the current child rotates.
                tokens.logout(first);
                return true;
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            rotate.get(10, TimeUnit.SECONDS);
            assertThat(logout.get(10, TimeUnit.SECONDS)).isTrue();
            assertThat(refreshTokens.findAll().stream()
                    .filter(token -> token.isActiveAt(Instant.now())))
                    .isEmpty();
        } finally {
            executor.shutdownNow();
            refreshTokens.deleteAll();
            members.delete(member);
        }
    }
}
