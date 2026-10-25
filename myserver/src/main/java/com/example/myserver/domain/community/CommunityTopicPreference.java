package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;

/** Explicit interests only. Never populated from private health records. */
@Entity @Table(name="community_topic_preferences",uniqueConstraints=@UniqueConstraint(name="uk_community_topics_member",columnNames="member_id"))
public class CommunityTopicPreference {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(name="selected_topics",nullable=false,length=100) private String topics;
    protected CommunityTopicPreference(){}
    public CommunityTopicPreference(Member member,String topics){this.member=member;this.topics=topics;}
    public String getTopics(){return topics;}
    public void replace(String value){topics=value;}
}
