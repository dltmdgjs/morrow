package com.example.myserver.domain.community;

import jakarta.persistence.*;

@Entity @Table(name="community_comment_identities")
public class CommunityCommentIdentity {
    @Id @Column(name="comment_id") private Long commentId;
    @Column(name="anonymous",nullable=false) private boolean anonymous;
    protected CommunityCommentIdentity(){}
    public CommunityCommentIdentity(Long commentId,boolean anonymous){this.commentId=commentId;this.anonymous=anonymous;}
    public boolean isAnonymous(){return anonymous;}
}
