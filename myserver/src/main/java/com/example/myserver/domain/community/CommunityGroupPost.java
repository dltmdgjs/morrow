package com.example.myserver.domain.community;

import jakarta.persistence.*;

/** One public post belongs to at most one public group; original post remains authoritative. */
@Entity @Table(name="community_group_posts",uniqueConstraints=@UniqueConstraint(name="uk_community_group_post",columnNames="post_id"),indexes=@Index(name="idx_community_group_post_page",columnList="group_id,post_id"))
public class CommunityGroupPost {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="group_id",nullable=false) private CommunityGroup group;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="post_id",nullable=false) private CommunityPost post;
    protected CommunityGroupPost(){}
    public CommunityGroupPost(CommunityGroup group,CommunityPost post){this.group=group;this.post=post;}
    public CommunityGroup getGroup(){return group;}
}
