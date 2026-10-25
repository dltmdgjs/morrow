package com.example.myserver.domain.community;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity @Table(name="community_reports",uniqueConstraints=@UniqueConstraint(name="uk_community_report_target",columnNames={"reporter_id","target_key"}),indexes=@Index(name="idx_community_report_status",columnList="report_status,id"))
public class CommunityReport {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="reporter_id",nullable=false) private CommunityProfile reporter;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="post_id",nullable=false) private CommunityPost post;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="comment_id") private CommunityComment comment;
    @Column(name="target_key",nullable=false,length=32) private String targetKey;
    @Column(nullable=false,length=24) private String reason;
    @Column(nullable=false,length=500) private String detail;
    @Column(name="report_status",nullable=false,length=16) private String status="OPEN";
    @Column(name="resolution_action",length=24) private String resolutionAction;
    @Column(name="created_at",nullable=false) private Instant createdAt;
    @Column(name="resolved_at") private Instant resolvedAt;
    @Column(name="resolved_by_member_id") private Long resolvedByMemberId;
    protected CommunityReport(){}
    public CommunityReport(CommunityProfile reporter,CommunityPost post,CommunityComment comment,String reason,String detail,Instant now){this.reporter=reporter;this.post=post;this.comment=comment;targetKey=(comment==null?"P:"+post.getId():"C:"+comment.getId());this.reason=reason;this.detail=detail;createdAt=now.truncatedTo(ChronoUnit.MICROS);}
    public void resolve(String action,Long moderatorId,Instant now){status="RESOLVED";resolutionAction=action;resolvedByMemberId=moderatorId;resolvedAt=now.truncatedTo(ChronoUnit.MICROS);}
    public Long getId(){return id;} public CommunityProfile getReporter(){return reporter;} public CommunityPost getPost(){return post;} public CommunityComment getComment(){return comment;} public String getReason(){return reason;} public String getDetail(){return detail;} public String getStatus(){return status;} public String getResolutionAction(){return resolutionAction;} public Instant getCreatedAt(){return createdAt;}
}
