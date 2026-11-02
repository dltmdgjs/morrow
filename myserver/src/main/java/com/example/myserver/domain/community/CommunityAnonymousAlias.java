package com.example.myserver.domain.community;

import jakarta.persistence.*;

/** Thread-scoped participant identity. Never returned as a public profile identifier. */
@Entity @Table(name="community_anonymous_aliases",uniqueConstraints={
    @UniqueConstraint(name="uk_community_alias_author",columnNames={"post_id","author_id"}),
    @UniqueConstraint(name="uk_community_alias_number",columnNames={"post_id","anonymous_number"})})
public class CommunityAnonymousAlias {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="post_id",nullable=false) private CommunityPost post;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="author_id",nullable=false) private CommunityProfile author;
    @Column(name="anonymous_number",nullable=false) private int anonymousNumber;
    protected CommunityAnonymousAlias(){}
    public CommunityAnonymousAlias(CommunityPost post,CommunityProfile author,int anonymousNumber){this.post=post;this.author=author;this.anonymousNumber=anonymousNumber;}
    public Long getId(){return id;}
    public CommunityPost getPost(){return post;}
    public CommunityProfile getAuthor(){return author;}
    public int getAnonymousNumber(){return anonymousNumber;}
}
