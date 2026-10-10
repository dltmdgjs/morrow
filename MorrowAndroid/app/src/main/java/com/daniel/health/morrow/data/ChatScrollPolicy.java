package com.daniel.health.morrow.data;

import java.util.Objects;

/** Message-identity decisions only; the view owns scroll geometry and reading anchors. */
public final class ChatScrollPolicy {
    public enum Action { BOTTOM, KEEP, PREPEND }

    private boolean roomBound, contentSeen;
    private Object activeRoom;
    private long newestMessageId, firstMessageId;

    /**
     * Use a stable key for one opened conversation, including its session when reopened.
     * Message IDs are increasing server IDs; zero means no message for that role.
     * Empty loading snapshots do not consume the initial history's bottom jump.
     */
    public Action update(Object roomKey, long newestUserId, long newestAssistantId, long firstId) {
        if (!roomBound || !Objects.equals(activeRoom, roomKey)) {
            reset();
            roomBound = true;
            activeRoom = roomKey;
        }

        long newestId = Math.max(0, Math.max(firstId, Math.max(newestUserId, newestAssistantId)));
        if (newestId == 0) return Action.KEEP;

        Action action = Action.KEEP;
        // Compare against both roles: adding an older assistant to user-only history is
        // pagination, not a newly delivered reply. A new reply still wins over a prepend.
        if (!contentSeen || newestId > newestMessageId) action = Action.BOTTOM;
        else if (firstId > 0 && firstMessageId > 0 && firstId < firstMessageId)
            action = Action.PREPEND;

        contentSeen = true;
        newestMessageId = Math.max(newestMessageId, newestId);
        if (firstId > 0) firstMessageId = firstId;
        return action;
    }

    /** Call when the conversation is no longer displayed. */
    public void reset() {
        roomBound = false;
        activeRoom = null;
        contentSeen = false;
        newestMessageId = 0;
        firstMessageId = 0;
    }
}
