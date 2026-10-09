package com.daniel.health.morrow.data;

import org.junit.Test;
import static com.daniel.health.morrow.data.ChatScrollPolicy.Action.*;
import static org.junit.Assert.*;

public final class ChatScrollPolicyTest {
    @Test public void initialLoadedHistoryGoesToBottomOnlyOnce() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1));
        assertEquals(KEEP, policy.update(1, 21, 22, 1));
    }

    @Test public void emptyLoadingSnapshotsWaitForInitialHistory() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0));
        assertEquals(KEEP, policy.update(1, 0, 0, 0));
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1));
        assertEquals(KEEP, policy.update(1, 21, 22, 1));
    }

    @Test public void newAssistantIdentityRequestsQuestionWithoutMessageCount() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(QUESTION, policy.update(1, 21, 23, 1));
        assertEquals(KEEP, policy.update(1, 21, 23, 1));
    }

    @Test public void newOutgoingUserMessageRequestsBottom() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(BOTTOM, policy.update(1, 23, 22, 1));
        assertEquals(QUESTION, policy.update(1, 23, 24, 1));
    }

    @Test public void loadingOlderHistoryPreservesReadingAnchor() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 99, 100, 71);
        assertEquals(KEEP, policy.update(1, 99, 100, 71));
        assertEquals(PREPEND, policy.update(1, 99, 100, 41));
        assertEquals(KEEP, policy.update(1, 99, 100, 41));
    }

    @Test public void olderAssistantAddedToUserOnlyHistoryIsNotANewReply() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 100, 0, 100);
        assertEquals(PREPEND, policy.update(1, 100, 99, 71));
        assertEquals(KEEP, policy.update(1, 100, 99, 71));
        assertEquals(QUESTION, policy.update(1, 100, 101, 71));
    }

    @Test public void olderUserAddedToAssistantOnlyHistoryIsNotAnOutgoingMessage() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 0, 100, 100);
        assertEquals(PREPEND, policy.update(1, 99, 100, 71));
        assertEquals(KEEP, policy.update(1, 99, 100, 71));
    }

    @Test public void newReplyWinsWhenOlderHistoryIsAlsoPrepended() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 99, 100, 71);
        assertEquals(QUESTION, policy.update(1, 99, 101, 41));
        assertEquals(KEEP, policy.update(1, 99, 101, 41));
    }

    @Test public void ordinaryStateEmitsAndTemporaryEmptySnapshotsKeepPosition() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        for (int i = 0; i < 10; i++) assertEquals(KEEP, policy.update(1, 21, 22, 1));
        assertEquals(KEEP, policy.update(1, 0, 0, 0));
        assertEquals(KEEP, policy.update(1, 21, 22, 1));
    }

    @Test public void switchingRoomWithSameIdsStillStartsAtBottom() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(BOTTOM, policy.update(2, 21, 22, 1));
        assertEquals(KEEP, policy.update(2, 21, 22, 1));
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1));
    }

    @Test public void roomKeysUseValueEquality() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(new String("room"), 21, 22, 1);
        assertEquals(KEEP, policy.update(new String("room"), 21, 22, 1));
    }

    @Test public void resetAllowsReopenedConversationToStartAtBottom() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        policy.reset();
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1));
        assertEquals(KEEP, policy.update(1, 21, 22, 1));
    }

    @Test public void olderSnapshotsDoNotLowerNewestMessageHighWaterMark() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 99, 100, 71);
        assertEquals(KEEP, policy.update(1, 79, 80, 71));
        assertEquals(KEEP, policy.update(1, 99, 100, 71));
        assertEquals(BOTTOM, policy.update(1, 101, 100, 71));
    }

    @Test public void nullRoomKeyIsAValidNewConversationKey() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(null, 0, 0, 0));
        assertEquals(BOTTOM, policy.update(null, 1, 2, 1));
        assertEquals(KEEP, policy.update(null, 1, 2, 1));
    }

    @Test public void synchronousOutgoingUserAndAssistantCallbackRequestsQuestion() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(QUESTION, policy.update(1, 23, 24, 1));
        assertEquals(KEEP, policy.update(1, 23, 24, 1));
    }

    @Test public void newlyDeliveredAnswerWinsEvenWhenAStillNewerUserIsPresent() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(QUESTION, policy.update(1, 25, 24, 1));
        assertEquals(KEEP, policy.update(1, 25, 24, 1));
    }

    @Test public void newAnswerWinsOverSimultaneousOutgoingUserAndPrepend() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 99, 100, 71);
        assertEquals(QUESTION, policy.update(1, 101, 102, 41));
        assertEquals(KEEP, policy.update(1, 101, 102, 41));
    }

    @Test public void initialSnapshotWithOnlyAnAnswerStillGoesToBottom() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0));
        assertEquals(BOTTOM, policy.update(1, 0, 22, 22));
        assertEquals(KEEP, policy.update(1, 0, 22, 22));
        assertEquals(QUESTION, policy.update(1, 0, 23, 22));
    }

    @Test public void olderAssistantWithoutPrependDoesNotRequestQuestion() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 100, 0, 71);
        assertEquals(KEEP, policy.update(1, 100, 99, 71));
    }

    @Test public void oldAnswerAfterANewerUserDoesNotLowerHighWaterMark() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        policy.update(1, 21, 22, 1);
        assertEquals(BOTTOM, policy.update(1, 25, 22, 1));
        assertEquals(KEEP, policy.update(1, 25, 24, 1));
        assertEquals(QUESTION, policy.update(1, 25, 26, 1));
        assertEquals(KEEP, policy.update(1, 23, 24, 1));
        assertEquals(KEEP, policy.update(1, 25, 26, 1));
    }

    @Test public void firstSendInEmptyChatRequestsQuestionForSynchronousResponse() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0, false));
        assertEquals(KEEP, policy.update(1, 0, 0, 0, true));
        assertEquals(QUESTION, policy.update(1, 1, 2, 1, false));
        assertEquals(KEEP, policy.update(1, 1, 2, 1, false));
    }

    @Test public void emptyResponseAuxiliaryEmitDoesNotDisarmFirstSend() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0, true));
        assertEquals(KEEP, policy.update(1, 0, 0, 0, false));
        assertEquals(QUESTION, policy.update(1, 1, 2, 1, false));
    }

    @Test public void initialExistingHistoryWhileAwaitingStillGoesToBottom() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1, true));
        assertEquals(QUESTION, policy.update(1, 23, 24, 1, false));
        assertEquals(KEEP, policy.update(1, 23, 24, 1, false));
    }

    @Test public void awaitingFirstSendWithUserOnlySnapshotStillUsesBottomUntilAnswer() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0, true));
        assertEquals(BOTTOM, policy.update(1, 1, 0, 1, true));
        assertEquals(QUESTION, policy.update(1, 1, 2, 1, false));
    }

    @Test public void switchingRoomsDoesNotCarryPendingFirstReplyIntoHistory() {
        ChatScrollPolicy policy = new ChatScrollPolicy();
        assertEquals(KEEP, policy.update(1, 0, 0, 0, true));
        assertEquals(BOTTOM, policy.update(2, 21, 22, 1, false));
        policy.reset();
        assertEquals(BOTTOM, policy.update(1, 21, 22, 1, false));
    }
}
