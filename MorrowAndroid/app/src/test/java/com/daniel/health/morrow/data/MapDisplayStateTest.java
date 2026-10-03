package com.daniel.health.morrow.data;

import org.junit.Test;
import static org.junit.Assert.*;

/** No Android SDK, network, API keys, device location or paid requests are required. */
public final class MapDisplayStateTest {
    @Test public void cameraReadinessNeedsBothDimensionsAndDoesNotConsumeRevision() {
        MapDisplayState state = new MapDisplayState(15000);
        assertFalse(state.canApplyCamera(4, 0, 300));
        assertFalse(state.cameraApplied(4, 300, 0));
        assertEquals(-1, state.appliedRevision());
        assertTrue(state.canApplyCamera(4, 300, 300));
        // Merely checking readiness (or an SDK operation failing) must not commit the revision.
        assertEquals(-1, state.appliedRevision());
        assertTrue(state.cameraApplied(4, 300, 300));
        assertFalse(state.canApplyCamera(4, 300, 300));
        assertTrue(state.canApplyCamera(5, 300, 300));
    }

    @Test public void backgroundOrListTabCancelsTimeoutAndReturningStartsFreshWindow() {
        MapDisplayState state = new MapDisplayState(15000);
        state.setVisible(true, 100);
        assertEquals(10000, state.delayUntilTimeout(5100));
        state.setVisible(false, 5100);
        assertEquals(-1, state.delayUntilTimeout(60000));
        assertFalse(state.timeout(60000));
        state.setVisible(true, 60000);
        assertEquals(15000, state.delayUntilTimeout(60000));
        assertFalse(state.timeout(74999));
        assertTrue(state.timeout(75000));
    }

    @Test public void repeatedRendersCannotKeepExtendingTheVisibleDeadline() {
        MapDisplayState state = new MapDisplayState(15000);
        state.setVisible(true, 0);
        state.setVisible(true, 10000);
        assertEquals(5000, state.delayUntilTimeout(10000));
        assertTrue(state.timeout(15000));
        state.setVisible(true, 16000);
        assertEquals(-1, state.delayUntilTimeout(16000));
        assertTrue(state.hasTimedOut());
    }

    @Test public void lateSuccessfulLoadRecoversFromTimeoutWithoutRecreatingMap() {
        MapDisplayState state = new MapDisplayState(15000);
        state.setVisible(true, 0);
        assertTrue(state.timeout(15000));
        state.loaded();
        assertTrue(state.isLoaded());
        assertFalse(state.hasTimedOut());
        assertEquals(-1, state.delayUntilTimeout(30000));
        state.setVisible(false, 30000);
        state.setVisible(true, 40000);
        assertEquals(-1, state.delayUntilTimeout(40000));
    }

    @Test public void newCameraLoadRestartsClockButHiddenCameraHasNoTimer() {
        MapDisplayState state = new MapDisplayState(15000);
        state.loaded(); state.setVisible(true, 0); state.cameraUpdateStarted(5000);
        assertFalse(state.isLoaded());
        assertEquals(15000, state.delayUntilTimeout(5000));
        state.setVisible(false, 6000); state.cameraUpdateStarted(7000);
        assertEquals(-1, state.delayUntilTimeout(7000));
        assertFalse(state.timeout(30000));
    }

    @Test public void resetClearsOnlyTransientDisplayBookkeeping() {
        MapDisplayState state = new MapDisplayState(15000);
        state.setVisible(true, 0); state.cameraApplied(4, 300, 300); state.timeout(15000);
        state.reset();
        assertFalse(state.isVisible()); assertFalse(state.isLoaded()); assertFalse(state.hasTimedOut());
        assertEquals(-1, state.appliedRevision()); assertEquals(-1, state.delayUntilTimeout(30000));
    }

    @Test public void missingAndUnvalidatedInternetAreDistinctFromValidatedConnection() {
        assertEquals(MapDisplayState.Connection.OFFLINE, MapDisplayState.connection(false, false, false));
        assertEquals(MapDisplayState.Connection.OFFLINE, MapDisplayState.connection(true, false, false));
        assertEquals(MapDisplayState.Connection.UNVALIDATED, MapDisplayState.connection(true, true, false));
        assertEquals(MapDisplayState.Connection.ONLINE, MapDisplayState.connection(true, true, true));
    }
}
