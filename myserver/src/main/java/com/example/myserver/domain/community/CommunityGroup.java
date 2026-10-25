package com.example.myserver.domain.community;

import jakarta.persistence.*;
import java.time.Instant;

/** Public group; joining never publishes a private health record. */
@Entity @Table(name="community_groups",uniqueConstraints=@UniqueConstraint(name="uk_community_group_request",columnNames={"owner_id","client_request_id"}),indexes={@Index(name="idx_community_group_topic",columnList="closed,topic,id"),@Index(name="idx_community_group_owner",columnList="owner_id,closed,id")})
public class CommunityGroup {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="owner_id",nullable=false) private CommunityProfile owner;
    @Column(nullable=false,length=40) private String name;
    @Column(nullable=false,length=300) private String description;
    @Column(nullable=false,length=24) private String topic;
    @Column(nullable=false) private boolean closed;
    @Column(name="client_request_id",nullable=false,length=36) private String requestId;
    @Column(name="request_fingerprint",nullable=false,length=64) private String fingerprint;
    @Column(name="created_at",nullable=false) private Instant createdAt;
    protected CommunityGroup(){}
    public CommunityGroup(CommunityProfile owner,String name,String description,String topic,String requestId,String fingerprint,Instant now){this.owner=owner;this.name=name;this.description=description;this.topic=topic;this.requestId=requestId;this.fingerprint=fingerprint;createdAt=now;}
    public void edit(String name,String description,String topic){this.name=name;this.description=description;this.topic=topic;}
    public void close(){closed=true;}
    public Long getId(){return id;} public CommunityProfile getOwner(){return owner;} public String getName(){return name;} public String getDescription(){return description;} public String getTopic(){return topic;} public boolean isClosed(){return closed;} public String getFingerprint(){return fingerprint;} public Instant getCreatedAt(){return createdAt;}
}
