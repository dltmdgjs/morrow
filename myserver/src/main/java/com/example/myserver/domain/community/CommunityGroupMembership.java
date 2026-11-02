package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;

@Entity @Table(name="community_group_memberships",uniqueConstraints=@UniqueConstraint(name="uk_community_group_member",columnNames={"group_id","member_id"}),indexes=@Index(name="idx_community_group_member_active",columnList="member_id,active,id"))
public class CommunityGroupMembership {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="group_id",nullable=false) private CommunityGroup group;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(nullable=false) private boolean active=true;
    @Column(name="joined_at",nullable=false) private Instant joinedAt;
    protected CommunityGroupMembership(){}
    public CommunityGroupMembership(CommunityGroup group,Member member,Instant now){this.group=group;this.member=member;joinedAt=now;}
    public boolean isActive(){return active;}
    public void setActive(boolean value){active=value;}
}
