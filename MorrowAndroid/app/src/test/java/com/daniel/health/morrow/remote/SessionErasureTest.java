package com.daniel.health.morrow.remote;

import java.security.KeyStoreException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SessionErasureTest {
    @Test public void successfulPreferenceRemovalNeedsNoKeyDeletion() {
        AtomicBoolean invalidated = new AtomicBoolean();
        assertTrue(SessionErasure.erase(() -> true, () -> invalidated.set(true)));
        assertFalse(invalidated.get());
    }

    @Test public void failedCommitInvalidatesKeySoResidualCiphertextCannotRestoreSession() {
        AtomicBoolean invalidated = new AtomicBoolean();
        assertTrue(SessionErasure.erase(() -> false, () -> invalidated.set(true)));
        assertTrue(invalidated.get());
    }

    @Test public void preferenceExceptionAlsoFallsBackToKeyInvalidation() {
        AtomicBoolean invalidated = new AtomicBoolean();
        assertTrue(SessionErasure.erase(() -> { throw new IllegalStateException("Synthetic storage failure"); },
                () -> invalidated.set(true)));
        assertTrue(invalidated.get());
    }

    @Test public void failureOfBothPersistentBoundariesIsReportedWithoutThrowing() {
        assertFalse(SessionErasure.erase(() -> false,
                () -> { throw new KeyStoreException("Synthetic keystore failure"); }));
        assertFalse(SessionErasure.erase(() -> { throw new IllegalStateException("Synthetic storage failure"); },
                () -> { throw new KeyStoreException("Synthetic keystore failure"); }));
    }
}
