package com.example.myserver.repository;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    long countByConversationId(Long conversationId);

    @Modifying(flushAutomatically = true)
    @Query("delete from ChatMessage m where m.conversation.id = :conversationId and m.role = :role")
    int deleteRoomMessagesByRole(@Param("conversationId") Long conversationId,
                                 @Param("role") ChatMessageRole role);

    List<ChatMessage> findByConversationIdOrderByIdDesc(
            Long conversationId, Pageable pageable);

    List<ChatMessage> findByConversationIdAndIdLessThanOrderByIdDesc(
            Long conversationId, Long beforeId, Pageable pageable);

    /** Only completed earlier exchanges and this attempt's USER belong in model context.
     * Filter before limiting so failed/pending requests cannot displace usable room history.
     * The id bound also excludes later messages (and late replies) when retrying an old turn. */
    @Query("""
            select message
            from ChatMessage message
            where message.conversation.id = :conversationId
              and message.id <= :currentUserId
              and (message.id = :currentUserId
                   or (message.role = :userRole and exists (
                       select reply.id from ChatMessage reply
                       where reply.conversation.id = :conversationId
                         and reply.role = :assistantRole
                         and reply.replyToUserMessage.id = message.id
                         and reply.id < :currentUserId))
                   or (message.role = :assistantRole
                       and message.replyToUserMessage.id < :currentUserId))
            order by message.id desc
            """)
    List<ChatMessage> findGenerationHistory(
            @Param("conversationId") Long conversationId,
            @Param("currentUserId") Long currentUserId,
            @Param("userRole") ChatMessageRole userRole,
            @Param("assistantRole") ChatMessageRole assistantRole,
            Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select message
            from ChatMessage message
            join fetch message.conversation conversation
            where message.id = :id and conversation.member.id = :memberId
            """)
    Optional<ChatMessage> findOwnedByIdForUpdate(
            @Param("id") Long id, @Param("memberId") Long memberId);

    @Query("""
            select message
            from ChatMessage message
            join fetch message.conversation conversation
            where message.id = :id and conversation.member.id = :memberId
            """)
    Optional<ChatMessage> findOwnedById(
            @Param("id") Long id, @Param("memberId") Long memberId);

    Optional<ChatMessage> findByReplyToUserMessageId(Long userMessageId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select message
            from ChatMessage message
            where message.conversation.id = :conversationId
              and message.clientRequestId = :clientRequestId
            """)
    Optional<ChatMessage> findByConversationIdAndClientRequestIdForUpdate(
            @Param("conversationId") Long conversationId,
            @Param("clientRequestId") String clientRequestId);

    long countByConversationIdAndClientRequestId(
            Long conversationId, String clientRequestId);

    @Query("""
            select assistant.replyToUserMessage.id
            from ChatMessage assistant
            where assistant.role = :assistantRole
              and assistant.replyToUserMessage.id in :userMessageIds
            """)
    Set<Long> findAnsweredUserMessageIds(
            @Param("userMessageIds") Set<Long> userMessageIds,
            @Param("assistantRole") ChatMessageRole assistantRole);

    @Modifying(flushAutomatically = true)
    @Query("""
            update ChatMessage message
               set message.responseStatus = :failed,
                   message.processingToken = null,
                   message.processingStartedAt = null
             where message.conversation.id = :conversationId
               and message.role = :userRole
               and message.responseStatus = :pending
               and (message.processingStartedAt is null
                    or message.processingStartedAt < :staleBefore)
            """)
    int expireStalePending(
            @Param("conversationId") Long conversationId,
            @Param("staleBefore") LocalDateTime staleBefore,
            @Param("userRole") ChatMessageRole userRole,
            @Param("pending") ChatResponseStatus pending,
            @Param("failed") ChatResponseStatus failed);
}
