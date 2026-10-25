package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.util.Objects;

/** Deliberately separate from the private health profile and its real name. */
@Entity
@Table(name="community_profiles", uniqueConstraints={@UniqueConstraint(name="uk_community_profile_member",columnNames="member_id"),@UniqueConstraint(name="uk_community_profile_nickname",columnNames="nickname_key")})
public class CommunityProfile {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(nullable=false,length=24) private String nickname;
    @Column(name="nickname_key",nullable=false,length=48) private String nicknameKey;
    protected CommunityProfile() {}
    public CommunityProfile(Member member,String nickname,String key){this.member=Objects.requireNonNull(member);rename(nickname,key);}
    public void rename(String nickname,String key){this.nickname=nickname;this.nicknameKey=key;}
    public Long getId(){return id;} public Member getMember(){return member;} public String getNickname(){return nickname;}
}
