package com.example.myserver.repository;

import com.example.myserver.domain.chat.ChatConversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;

public interface ChatConversationRepository extends JpaRepository<ChatConversation, Long> {
    Optional<ChatConversation> findByMemberIdAndActiveTrue(Long memberId);
    long countByMemberIdAndActiveTrue(Long memberId);
    Optional<ChatConversation> findFirstByMemberIdAndActiveTrueAndRoomTitleIsNullOrderByIdAsc(Long memberId);
    Optional<ChatConversation> findByIdAndMemberIdAndActiveTrueAndRoomTitleIsNotNull(Long id, Long memberId);
    long countByMemberIdAndActiveTrueAndRoomTitleIsNotNull(Long memberId);

    @Query("select c from ChatConversation c where c.member.id = :memberId and c.active = true "
            + "and c.roomTitle is not null and (:beforeId is null or c.id < :beforeId) order by c.id desc")
    List<ChatConversation> findRooms(@Param("memberId") Long memberId,
                                   @Param("beforeId") Long beforeId, Pageable page);
}
