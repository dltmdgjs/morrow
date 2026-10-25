package com.example.myserver.domain.community;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.LocalDate;

/** Separate plan snapshot; saving a plan never creates a completed health record. */
@Entity @Table(name="community_workout_plans",indexes=@Index(name="idx_community_plan_member_date",columnList="member_id,plan_date,id"),uniqueConstraints=@UniqueConstraint(name="uk_community_plan_record",columnNames="exercise_record_id"))
public class CommunityWorkoutPlan {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="member_id",nullable=false) private Member member;
    @Column(name="source_post_id",nullable=false) private Long sourcePostId;
    @Column(name="plan_date",nullable=false) private LocalDate date;
    @Column(name="exercise_master_id",nullable=false) private Long exerciseMasterId;
    @Column(nullable=false,length=150) private String name;
    @Column(name="duration_minutes",nullable=false) private Integer durationMinutes;
    @Column(nullable=false) private boolean completed;
    @Column(name="exercise_record_id") private Long exerciseRecordId;
    @Column(name="calories_burned") private Integer caloriesBurned;
    protected CommunityWorkoutPlan(){}
    public CommunityWorkoutPlan(Member member,Long postId,LocalDate date,Long master,String name,Integer duration){this.member=member;sourcePostId=postId;this.date=date;exerciseMasterId=master;this.name=name;durationMinutes=duration;}
    public void complete(Long recordId,Integer calories){if(!completed){completed=true;exerciseRecordId=recordId;caloriesBurned=calories;}}
    public Long getId(){return id;} public Member getMember(){return member;} public LocalDate getDate(){return date;} public Long getExerciseMasterId(){return exerciseMasterId;} public String getName(){return name;} public Integer getDurationMinutes(){return durationMinutes;} public boolean isCompleted(){return completed;} public Long getExerciseRecordId(){return exerciseRecordId;} public Integer getCaloriesBurned(){return caloriesBurned;}
}
