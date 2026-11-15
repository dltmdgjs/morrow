package com.daniel.health.morrow.remote;

import org.junit.Test;
import static org.junit.Assert.*;

/** Pure error presentation checks: no gateway, account or network request. */
public final class ApiErrorCopyTest {
    @Test public void networkFailureSuggestsUserRecoveryWithoutServerConfigurationAdvice() {
        ApiError error = ApiError.network(false);
        assertEquals("인터넷 연결을 확인하고 다시 시도해주세요.", error.message);
        assertEquals(0, error.status); assertEquals("NETWORK_ERROR", error.code);
        assertFalse(error.isUnauthorized()); assertTrue(error.fieldErrors.isEmpty());
    }

    @Test public void cancellationKeepsItsDistinctMessageAndRecoveryCode() {
        ApiError error = ApiError.network(true);
        assertEquals("요청을 취소했어요.", error.message);
        assertEquals(0, error.status); assertEquals("CANCELLED", error.code);
        assertFalse(error.isUnauthorized()); assertNull(error.userMessage);
    }
}
