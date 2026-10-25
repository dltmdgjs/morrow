package com.example.myserver.domain.community;

import jakarta.persistence.*;

/** No row means anonymous, so legacy content is protected without rewriting it. */
@Entity @Table(name="community_post_identities")
public class CommunityPostIdentity {
    @Id @Column(name="post_id") private Long postId;
    @Column(name="anonymous",nullable=false) private boolean anonymous;
    protected CommunityPostIdentity(){}
    public CommunityPostIdentity(Long postId,boolean anonymous){this.postId=postId;this.anonymous=anonymous;}
    public boolean isAnonymous(){return anonymous;}
}
