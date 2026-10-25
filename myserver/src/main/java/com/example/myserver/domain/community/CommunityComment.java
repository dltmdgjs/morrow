package com.example.myserver.domain.community;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity @Table(name="community_comments",uniqueConstraints=@UniqueConstraint(name="uk_community_comment_request",columnNames={"author_id","client_request_id"}),indexes=@Index(name="idx_community_comment_post",columnList="post_id,comment_status,id"))
public class CommunityComment {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="post_id",nullable=false) private CommunityPost post;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="author_id",nullable=false) private CommunityProfile author;
    @Column(name="comment_text",nullable=false,length=1000) private String text;
    @Column(name="comment_status",nullable=false,length=16) private String status="ACTIVE";
    @Column(name="client_request_id",nullable=false,length=36) private String clientRequestId;
    @Column(name="request_fingerprint",nullable=false,length=64) private String fingerprint;
    @Column(name="created_at",nullable=false) private Instant createdAt;
    protected CommunityComment(){}
    public CommunityComment(CommunityPost post,CommunityProfile author,String text,String key,String fingerprint,Instant now){this.post=post;this.author=author;this.text=text;clientRequestId=key;this.fingerprint=fingerprint;createdAt=now.truncatedTo(ChronoUnit.MICROS);}
    public void edit(String text){this.text=text;} public void hide(){status="HIDDEN";} public void delete(){status="DELETED";}
    public Long getId(){return id;} public CommunityPost getPost(){return post;} public CommunityProfile getAuthor(){return author;} public String getText(){return text;} public String getStatus(){return status;} public String getFingerprint(){return fingerprint;} public Instant getCreatedAt(){return createdAt;}
}
