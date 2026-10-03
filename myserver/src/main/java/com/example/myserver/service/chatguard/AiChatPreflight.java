package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatMessageContext;
import java.util.List;

/** Optional capability of guarded generators; ordinary generators remain side-effect free before Context. */
public interface AiChatPreflight {
    PreparedAiChat prepare(List<ChatMessageContext> history);
}
