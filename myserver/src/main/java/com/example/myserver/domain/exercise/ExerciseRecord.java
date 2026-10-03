package com.example.myserver.domain.exercise;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.LocalDate;

@Entity @Table(name="exercise_records", indexes=@Index(name="idx_exercise_member_date", columnList="member_id,record_date"))
public class ExerciseRecord {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="member_id", nullable=false) private Member member;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="exercise_master_id") private ExerciseMaster exerciseMaster;
    @Column(name="record_date", nullable=false) private LocalDate date;
    @Column(name="exercise_name", nullable=false, length=150) private String exerciseName;
    @Column(nullable=false) private Integer duration;
    @Column(name="met_snapshot", precision=5, scale=2) private java.math.BigDecimal metSnapshot;
    @Column(name="body_weight_used", precision=6, scale=2) private java.math.BigDecimal bodyWeightUsed;
    @Column(name="calories_burned", nullable=false) private Integer caloriesBurned;
    protected ExerciseRecord() {}
    public ExerciseRecord(Member m, LocalDate d, String n, Integer duration, Integer calories){member=m;update(d,n,duration,calories);}
    public ExerciseRecord(Member m, LocalDate d, ExerciseMaster master, Integer duration,
                          java.math.BigDecimal metSnapshot, java.math.BigDecimal bodyWeightUsed,
                          Integer calories) {
        member=m;updateFromMaster(d,master,duration,metSnapshot,bodyWeightUsed,calories);
    }
    public void update(LocalDate d,String n,Integer du,Integer c){exerciseMaster=null;metSnapshot=null;bodyWeightUsed=null;apply(d,n,du,c);}
    public void updateFromMaster(LocalDate d,ExerciseMaster master,Integer du,java.math.BigDecimal met,
                                 java.math.BigDecimal weight,Integer calories){
        if(master==null)throw new IllegalArgumentException("운동 기준 데이터가 필요합니다.");
        exerciseMaster=master;metSnapshot=met;bodyWeightUsed=weight;apply(d,master.getName(),du,calories);
    }
    private void apply(LocalDate d,String n,Integer du,Integer c){date=d;exerciseName=n;duration=du;caloriesBurned=c;}
    public Long getId(){return id;} public Member getMember(){return member;} public LocalDate getDate(){return date;}
    public String getExerciseName(){return exerciseName;} public Integer getDuration(){return duration;} public Integer getCaloriesBurned(){return caloriesBurned;}
    public ExerciseMaster getExerciseMaster(){return exerciseMaster;}
    public Long getExerciseMasterId(){return exerciseMaster==null?null:exerciseMaster.getId();}
    public java.math.BigDecimal getMetSnapshot(){return metSnapshot;}
    public java.math.BigDecimal getBodyWeightUsed(){return bodyWeightUsed;}
}
