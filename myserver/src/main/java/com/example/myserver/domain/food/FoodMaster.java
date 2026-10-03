package com.example.myserver.domain.food;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;

@Entity
@Table(
        name = "food_masters",
        indexes = @Index(name = "idx_food_master_search_name", columnList = "search_name"),
        uniqueConstraints = @UniqueConstraint(
                name = "uk_food_master_source_row",
                columnNames = {"source_dataset", "source_row_number"}))
public class FoodMaster {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "source_dataset", nullable = false, length = 50)
    private String sourceDataset;

    @Column(name = "source_row_number", nullable = false)
    private Long sourceRowNumber;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(name = "search_name", nullable = false, length = 150)
    private String searchName;

    @Column(name = "base_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal baseAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "base_unit", nullable = false, length = 5)
    private FoodUnit baseUnit;

    @Column(name = "serving_weight", precision = 10, scale = 2)
    private BigDecimal servingWeight;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal calories;

    @Column(precision = 10, scale = 2)
    private BigDecimal carbohydrate;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal protein;

    @Column(precision = 10, scale = 2)
    private BigDecimal fat;

    @Column(precision = 10, scale = 2)
    private BigDecimal sugar;

    @Column(precision = 10, scale = 2)
    private BigDecimal fiber;

    @Column(precision = 10, scale = 2)
    private BigDecimal sodium;

    protected FoodMaster() {}

    public FoodMaster(
            String sourceDataset,
            long sourceRowNumber,
            String name,
            String searchName,
            BigDecimal baseAmount,
            FoodUnit baseUnit,
            BigDecimal servingWeight,
            BigDecimal calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            BigDecimal sugar,
            BigDecimal fiber,
            BigDecimal sodium) {
        this.sourceDataset = sourceDataset;
        this.sourceRowNumber = sourceRowNumber;
        this.name = name;
        this.searchName = searchName;
        this.baseAmount = baseAmount;
        this.baseUnit = baseUnit;
        this.servingWeight = servingWeight;
        this.calories = calories;
        this.carbohydrate = carbohydrate;
        this.protein = protein;
        this.fat = fat;
        this.sugar = sugar;
        this.fiber = fiber;
        this.sodium = sodium;
    }

    public boolean isNutritionComplete() {
        return calories != null && carbohydrate != null && protein != null && fat != null;
    }

    public void reviseNutrition(
            BigDecimal calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            BigDecimal sugar,
            BigDecimal fiber,
            BigDecimal sodium) {
        this.calories = calories;
        this.carbohydrate = carbohydrate;
        this.protein = protein;
        this.fat = fat;
        this.sugar = sugar;
        this.fiber = fiber;
        this.sodium = sodium;
    }

    public Long getId() { return id; }
    public String getSourceDataset() { return sourceDataset; }
    public Long getSourceRowNumber() { return sourceRowNumber; }
    public String getName() { return name; }
    public String getSearchName() { return searchName; }
    public BigDecimal getBaseAmount() { return baseAmount; }
    public FoodUnit getBaseUnit() { return baseUnit; }
    public BigDecimal getServingWeight() { return servingWeight; }
    public BigDecimal getCalories() { return calories; }
    public BigDecimal getCarbohydrate() { return carbohydrate; }
    public BigDecimal getProtein() { return protein; }
    public BigDecimal getFat() { return fat; }
    public BigDecimal getSugar() { return sugar; }
    public BigDecimal getFiber() { return fiber; }
    public BigDecimal getSodium() { return sodium; }
}
