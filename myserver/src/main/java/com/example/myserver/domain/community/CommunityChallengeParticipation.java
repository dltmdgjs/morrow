package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity @Table(name="community_challenge_participations",uniqueConstraints=@UniqueConstraint(name="uk_community_challenge_member_week",columnNames={"member_id","challenge_code","week_start"}),indexes=@Index(name="idx_community_challenge_week",columnList="challenge_code,week_start,active"))
public class CommunityChallengeParticipation {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(name="challenge_code",nullable=false,length=40) private String code;
    @Column(name="week_start",nullable=false) private LocalDate weekStart;
    @Column(nullable=false) private boolean active;
    @Column(name="joined_at",nullable=false) private Instant joinedAt;
    protected CommunityChallengeParticipation(){}
    public CommunityChallengeParticipation(Member member,String code,LocalDate weekStart,Instant now){this.member=member;this.code=code;this.weekStart=weekStart;active=true;joinedAt=now;}
    public boolean isActive(){return active;}
    public void setActive(boolean value){active=value;}
}
