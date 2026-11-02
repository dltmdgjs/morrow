package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;

/** CHEER/SAVE target a post; BLOCK targets a public CommunityProfile, never a health member ID. */
@Entity @Table(name="community_relations",uniqueConstraints=@UniqueConstraint(name="uk_community_relation",columnNames={"member_id","relation_kind","target_id"}),indexes=@Index(name="idx_community_relation_target",columnList="relation_kind,target_id"))
public class CommunityRelation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(name="relation_kind",nullable=false,length=12) private String kind;
    @Column(name="target_id",nullable=false) private Long targetId;
    protected CommunityRelation(){}
    public CommunityRelation(Member member,String kind,Long targetId){this.member=member;this.kind=kind;this.targetId=targetId;}
    public Long getTargetId(){return targetId;}
    public Long getId(){return id;}
    public String getKind(){return kind;}
}
