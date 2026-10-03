package com.example.myserver.domain.chat;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "chat_conversations",
        indexes = @Index(
                name = "idx_chat_conversation_member_active",
                columnList = "member_id,active"))
public class ChatConversation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    private Member member;

    @Column(nullable = false)
    private boolean active;

    /** Null identifies the pre-room/default conversation, preserving the legacy API. */
    @Column(name = "room_title", length = 80)
    private String roomTitle;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    protected ChatConversation() {}

    public ChatConversation(Member member, LocalDateTime now) {
        if (member == null) throw new IllegalArgumentException("회원이 필요합니다.");
        if (now == null) throw new IllegalArgumentException("대화 생성 시간이 필요합니다.");
        this.member = member;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void touch(LocalDateTime now) {
        if (now == null) throw new IllegalArgumentException("대화 수정 시간이 필요합니다.");
        this.updatedAt = now;
    }

    public static ChatConversation room(Member member, String title, LocalDateTime now) {
        ChatConversation room = new ChatConversation(member, now);
        room.roomTitle = title;
        return room;
    }

    public void titleFromFirstMessage(String content) {
        if ("새 채팅".equals(roomTitle)) {
            String singleLine = content.replaceAll("\\s+", " ").strip();
            roomTitle = singleLine.substring(0, singleLine.offsetByCodePoints(0,
                    Math.min(80, singleLine.codePointCount(0, singleLine.length()))));
            // SQL/Jakarta length is UTF-16 in this application; never split a surrogate pair.
            if (roomTitle.length() > 80) {
                int end = Character.isHighSurrogate(roomTitle.charAt(79)) ? 79 : 80;
                roomTitle = roomTitle.substring(0, end);
            }
        }
    }

    public void deactivate(LocalDateTime now) {
        this.active = false;
        touch(now);
    }

    public Long getId() { return id; }
    public Member getMember() { return member; }
    public boolean isActive() { return active; }
    public String getRoomTitle() { return roomTitle; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
