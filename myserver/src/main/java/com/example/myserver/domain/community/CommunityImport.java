package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;

/** Replay tombstone: deleting the resulting record never authorizes recreating it on a retry. */
@Entity @Table(name="community_imports",uniqueConstraints=@UniqueConstraint(name="uk_community_import_request",columnNames={"member_id","client_request_id"}))
public class CommunityImport {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(name="client_request_id",nullable=false,length=36) private String clientRequestId;
    @Column(name="request_fingerprint",nullable=false,length=64) private String fingerprint;
    @Column(name="import_kind",nullable=false,length=12) private String kind;
    @Column(name="result_id",nullable=false) private Long resultId;
    protected CommunityImport(){}
    public CommunityImport(Member member,String key,String fingerprint,String kind,Long resultId){this.member=member;clientRequestId=key;this.fingerprint=fingerprint;this.kind=kind;this.resultId=resultId;}
    public String getFingerprint(){return fingerprint;} public String getKind(){return kind;} public Long getResultId(){return resultId;}
}
