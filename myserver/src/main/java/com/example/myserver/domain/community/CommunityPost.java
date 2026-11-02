package com.example.myserver.domain.community;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Public data is an explicitly selected snapshot, never a live link to private health rows. */
@Entity
@Table(name="community_posts",uniqueConstraints=@UniqueConstraint(name="uk_community_post_request",columnNames={"author_id","client_request_id"}),indexes={@Index(name="idx_community_post_feed",columnList="post_status,id"),@Index(name="idx_community_post_author",columnList="author_id,id")})
public class CommunityPost {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="author_id",nullable=false) private CommunityProfile author;
    @Column(nullable=false,length=20) private String category;
    @Column(name="post_text",nullable=false,length=2000) private String text;
    @Column(name="record_snapshot",columnDefinition="text") private String recordSnapshot;
    @Column(name="image_available",nullable=false) private boolean imageAvailable;
    @Column(name="post_status",nullable=false,length=16) private String status="ACTIVE";
    @Column(name="client_request_id",nullable=false,length=36) private String clientRequestId;
    @Column(name="request_fingerprint",nullable=false,length=64) private String fingerprint;
    @Column(name="created_at",nullable=false) private Instant createdAt;
    @Column(name="updated_at",nullable=false) private Instant updatedAt;
    protected CommunityPost(){}
    public CommunityPost(CommunityProfile author,String category,String text,String snapshot,boolean image,String key,String fingerprint,Instant now){this.author=author;this.category=category;this.text=text;recordSnapshot=snapshot;imageAvailable=image;clientRequestId=key;this.fingerprint=fingerprint;createdAt=now.truncatedTo(ChronoUnit.MICROS);updatedAt=createdAt;}
    public void edit(String category,String text,String snapshot,boolean image,Instant now){
        this.category=category;this.text=text;recordSnapshot=snapshot;imageAvailable=image;
        Instant next=now.truncatedTo(ChronoUnit.MICROS);
        // Give every accepted edit a distinct client-visible version even with a fixed/coarse clock.
        updatedAt=next.isAfter(updatedAt)?next:updatedAt.plus(1,ChronoUnit.MICROS);
    }
    public void hide(Instant now){status="HIDDEN";updatedAt=now.truncatedTo(ChronoUnit.MICROS);}
    public void delete(Instant now){status="DELETED";updatedAt=now.truncatedTo(ChronoUnit.MICROS);}
    public Long getId(){return id;} public CommunityProfile getAuthor(){return author;} public String getCategory(){return category;} public String getText(){return text;} public String getRecordSnapshot(){return recordSnapshot;} public boolean isImageAvailable(){return imageAvailable;} public String getStatus(){return status;} public String getFingerprint(){return fingerprint;} public Instant getCreatedAt(){return createdAt;} public Instant getUpdatedAt(){return updatedAt;}
}
