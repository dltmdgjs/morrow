package com.example.myserver.domain.member;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "members", uniqueConstraints = @UniqueConstraint(name = "uk_member_email", columnNames = "email"))
public class Member {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, length = 255) private String email;
    @Column(nullable = false) private String password;
    @Column(nullable = false, length = 100) private String name;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private Gender gender;
    @Column(nullable = false) private Integer age;
    @Column(nullable = false, precision = 6, scale = 2) private BigDecimal height;
    @Column(name = "goal_weight", nullable = false, precision = 6, scale = 2) private BigDecimal goalWeight;
    @Column(name = "daily_calorie_goal", nullable = false) private Integer dailyCalorieGoal;
    @Enumerated(EnumType.STRING) @Column(name = "activity_level", nullable = false, length = 30) private ActivityLevel activityLevel;
    @Column(name = "profile_completed", nullable = false) private boolean profileCompleted;

    protected Member() {}
    public Member(String email, String password, String name, Gender gender, Integer age, BigDecimal height,
                  BigDecimal goalWeight, Integer dailyCalorieGoal, ActivityLevel activityLevel) {
        update(email, password, name, gender, age, height, goalWeight, dailyCalorieGoal, activityLevel);
    }
    public Member(String email, String password, String name) {
        this.email = email;
        this.password = password;
        this.name = name;
        // Temporary values keep compatibility with an existing NOT NULL schema until profile setup finishes.
        this.gender = Gender.OTHER;
        this.age = 1;
        this.height = BigDecimal.ONE;
        this.goalWeight = BigDecimal.ONE;
        this.dailyCalorieGoal = 1;
        this.activityLevel = ActivityLevel.SEDENTARY;
        this.profileCompleted = false;
    }
    public void update(String email, String password, String name, Gender gender, Integer age, BigDecimal height,
                       BigDecimal goalWeight, Integer dailyCalorieGoal, ActivityLevel activityLevel) {
        this.email=email; this.password=password; this.name=name; this.gender=gender; this.age=age;
        this.height=height; this.goalWeight=goalWeight; this.dailyCalorieGoal=dailyCalorieGoal; this.activityLevel=activityLevel;
        this.profileCompleted=true;
    }
    public void updateProfile(String name, Gender gender, Integer age, BigDecimal height,
                              BigDecimal goalWeight, Integer dailyCalorieGoal, ActivityLevel activityLevel) {
        this.name=name; this.gender=gender; this.age=age; this.height=height; this.goalWeight=goalWeight;
        this.dailyCalorieGoal=dailyCalorieGoal; this.activityLevel=activityLevel; this.profileCompleted=true;
    }
    public void changePasswordHash(String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("비밀번호 hash가 필요합니다.");
        }
        this.password = passwordHash;
    }
    public Long getId(){return id;} public String getEmail(){return email;} public String getName(){return name;}
    public Gender getGender(){return gender;} public Integer getAge(){return age;} public BigDecimal getHeight(){return height;}
    public BigDecimal getGoalWeight(){return goalWeight;} public Integer getDailyCalorieGoal(){return dailyCalorieGoal;}
    public ActivityLevel getActivityLevel(){return activityLevel;}
    public String getPassword(){return password;} public boolean isProfileCompleted(){return profileCompleted;}
}
