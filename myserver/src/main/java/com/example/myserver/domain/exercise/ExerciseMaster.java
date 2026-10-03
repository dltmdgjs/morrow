package com.example.myserver.domain.exercise;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;

@Entity
@Table(
        name = "exercise_masters",
        indexes = @Index(name = "idx_exercise_master_search_name", columnList = "search_name"))
public class ExerciseMaster {
    @Id
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(name = "search_name", nullable = false, length = 100)
    private String searchName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ExerciseCategory category;

    @Column(nullable = false, precision = 5, scale = 2)
    private BigDecimal met;

    @Enumerated(EnumType.STRING)
    @Column(name = "input_type", nullable = false, length = 30)
    private ExerciseInputType inputType;

    @Column(nullable = false)
    private boolean active;

    protected ExerciseMaster() {}

    public ExerciseMaster(
            Long id,
            String name,
            String searchName,
            ExerciseCategory category,
            BigDecimal met,
            ExerciseInputType inputType,
            boolean active) {
        this.id = id;
        this.name = name;
        this.searchName = searchName;
        this.category = category;
        this.met = met;
        this.inputType = inputType;
        this.active = active;
    }

    public void reviseMet(BigDecimal met) {
        this.met = met;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getSearchName() { return searchName; }
    public ExerciseCategory getCategory() { return category; }
    public BigDecimal getMet() { return met; }
    public ExerciseInputType getInputType() { return inputType; }
    public boolean isActive() { return active; }
}
