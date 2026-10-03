package com.example.myserver.domain.weight;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name="weight_records", uniqueConstraints=@UniqueConstraint(name="uk_weight_member_date", columnNames={"member_id","record_date"}),
       indexes=@Index(name="idx_weight_member_date", columnList="member_id,record_date"))
public class WeightRecord {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="member_id", nullable=false) private Member member;
    @Column(name="record_date", nullable=false) private LocalDate date;
    @Column(nullable=false, precision=6, scale=2) private BigDecimal weight;
    protected WeightRecord() {}
    public WeightRecord(Member member, LocalDate date, BigDecimal weight){this.member=member; this.date=date; this.weight=weight;}
    public void update(LocalDate date, BigDecimal weight){this.date=date; this.weight=weight;}
    public Long getId(){return id;} public Member getMember(){return member;} public LocalDate getDate(){return date;} public BigDecimal getWeight(){return weight;}
}
