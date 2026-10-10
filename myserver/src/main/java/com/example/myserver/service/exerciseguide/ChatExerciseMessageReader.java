package com.example.myserver.service.exerciseguide;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.exception.ChatMessageNotFoundException;
import com.example.myserver.repository.ChatMessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChatExerciseMessageReader {
    private final ChatMessageRepository messages;

    public ChatExerciseMessageReader(ChatMessageRepository messages) {
        this.messages = messages;
    }

    /** Copy only text in a short transaction; no remote request holds a DB connection. */
    @Transactional(readOnly = true)
    public String read(Long memberId, Long messageId) {
        var message = messages.findOwnedById(messageId, memberId)
                .orElseThrow(ChatMessageNotFoundException::new);
        if (message.getRole() != ChatMessageRole.ASSISTANT || !message.getConversation().isActive()) {
            throw new ChatMessageNotFoundException();
        }
        return message.getContent();
    }
}
