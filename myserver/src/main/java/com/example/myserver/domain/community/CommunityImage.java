package com.example.myserver.domain.community;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Only re-encoded bounded JPEG bytes are retained. No EXIF, original path or location metadata. */
@Entity @Table(name="community_images",uniqueConstraints=@UniqueConstraint(name="uk_community_image_post",columnNames="post_id"))
public class CommunityImage {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="post_id",nullable=false) private CommunityPost post;
    @JdbcTypeCode(SqlTypes.LONGVARBINARY)
    @Column(name="image_bytes",nullable=false,columnDefinition="longblob") private byte[] bytes;
    protected CommunityImage(){}
    public CommunityImage(CommunityPost post,byte[] bytes){this.post=post;this.bytes=bytes.clone();}
    public void replace(byte[] bytes){this.bytes=bytes.clone();}
    public byte[] getBytes(){return bytes.clone();}
}
