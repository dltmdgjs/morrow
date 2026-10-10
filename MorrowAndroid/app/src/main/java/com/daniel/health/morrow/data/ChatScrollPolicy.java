package com.daniel.health.morrow.data;

import java.util.Objects;

/** Message-identity decisions only; the view owns scroll geometry and reading anchors. */
public final class ChatScrollPolicy {
    public enum Action { BOTTOM, QUESTION, KEEP, PREPEND }

    private boolean roomBound, contentSeen, previousAwaitingReply;
    private Object activeRoom;
    private long newestMessageId, firstMessageId;

    /**
     * Use a stable key for one opened conversation, including its session when reopened.
     * Message IDs are increasing server IDs; zero means no message for that role.
     * Empty loading snapshots do not consume the initial history's bottom jump.
     */
    public Action update(Object roomKey, long newestUserId, long newestAssistantId, long firstId) {
        return update(roomKey, newestUserId, newestAssistantId, firstId, false);
    }

    /**
     * awaitingReply describes a local send in progress. Its prior snapshot distinguishes
     * a first reply in an empty conversation from initially loaded assistant history.
     */
    public Action update(Object roomKey, long newestUserId, long newestAssistantId,
                         long firstId, boolean awaitingReply) {
        if (!roomBound || !Objects.equals(activeRoom, roomKey)) {
            reset();
            roomBound = true;
            activeRoom = roomKey;
        }

        long newestId = Math.max(0, Math.max(firstId, Math.max(newestUserId, newestAssistantId)));
        if (newestId == 0) {
            // Response-side auxiliary empty emits must not disarm a first local send.
            previousAwaitingReply |= awaitingReply;
            return Action.KEEP;
        }

        Action action = Action.KEEP;
        // Initial history opens at the bottom. Thereafter a newly delivered answer
        // reveals its question, even when an outgoing user or prepend arrives with it.
        // Compare against both roles: an older assistant discovered in user-only
        // history is pagination, not a newly delivered reply.
        if (!contentSeen) action = previousAwaitingReply && newestAssistantId > newestMessageId
                ? Action.QUESTION : Action.BOTTOM;
        else if (newestAssistantId > newestMessageId) action = Action.QUESTION;
        else if (newestId > newestMessageId) action = Action.BOTTOM;
        else if (firstId > 0 && firstMessageId > 0 && firstId < firstMessageId)
            action = Action.PREPEND;

        contentSeen = true;
        previousAwaitingReply = awaitingReply;
        newestMessageId = Math.max(newestMessageId, newestId);
        if (firstId > 0) firstMessageId = firstId;
        return action;
    }

    /** Call when the conversation is no longer displayed. */
    public void reset() {
        roomBound = false;
        activeRoom = null;
        contentSeen = false;
        previousAwaitingReply = false;
        newestMessageId = 0;
        firstMessageId = 0;
    }
}
