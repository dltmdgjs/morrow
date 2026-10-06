package com.example.myserver.domain.food;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

@Entity @Table(name="food_records", indexes=@Index(name="idx_food_member_date", columnList="member_id,record_date"))
public class FoodRecord {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch=FetchType.LAZY, optional=false) @JoinColumn(name="member_id", nullable=false) private Member member;
    @ManyToOne(fetch=FetchType.LAZY) @JoinColumn(name="food_master_id") private FoodMaster foodMaster;
    @Column(name="record_date", nullable=false) private LocalDate date;
    @Enumerated(EnumType.STRING) @Column(name="meal_type", nullable=false, length=20) private MealType mealType;
    @Column(name="food_name", nullable=false, length=150) private String foodName;
    @Column(nullable=false, precision=8, scale=2) private BigDecimal amount;
    @Enumerated(EnumType.STRING) @Column(name="amount_unit", length=5) private FoodUnit amountUnit;
    @Column(nullable=false) private Integer calories;
    @Column(nullable=false, precision=8, scale=2) private BigDecimal carbohydrate;
    @Column(nullable=false, precision=8, scale=2) private BigDecimal protein;
    @Column(nullable=false, precision=8, scale=2) private BigDecimal fat;
    protected FoodRecord() {}
    public FoodRecord(Member m, LocalDate d, MealType mt, String n, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){member=m; update(d,mt,n,a,c,carb,p,f);}
    public FoodRecord(Member m, LocalDate d, MealType mt, FoodMaster master, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        this(m,d,mt,master,master==null?null:master.getBaseUnit(),a,c,carb,p,f);
    }
    public FoodRecord(Member m, LocalDate d, MealType mt, FoodMaster master, FoodUnit unit, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        member=m; updateFromMaster(d,mt,master,unit,a,c,carb,p,f);
    }
    public void update(LocalDate d, MealType mt, String n, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        foodMaster=null;amountUnit=null;apply(d,mt,n,a,c,carb,p,f);
    }
    public void updateFromMaster(LocalDate d, MealType mt, FoodMaster master, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        updateFromMaster(d,mt,master,master==null?null:master.getBaseUnit(),a,c,carb,p,f);
    }
    public void updateFromMaster(LocalDate d, MealType mt, FoodMaster master, FoodUnit unit, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        if(master==null)throw new IllegalArgumentException("음식 기준 데이터가 필요합니다.");
        if(unit==null)throw new IllegalArgumentException("음식 기록 단위가 필요합니다.");
        foodMaster=master;amountUnit=unit;apply(d,mt,master.getName(),a,c,carb,p,f);
    }
    /** Keep the historical snapshot, including its original unit, for the same food. */
    public void updateSnapshot(LocalDate newDate, MealType newMealType, BigDecimal newAmount) {
        if (newAmount == null || newAmount.signum() <= 0) {
            throw new IllegalArgumentException("섭취량은 0보다 커야 합니다.");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("기존 기록의 섭취량이 올바르지 않아 양을 변경할 수 없습니다.");
        }
        if (amount.compareTo(newAmount) == 0) {
            // Metadata edits do not refill missing nutrition or refresh the catalog snapshot.
            date = newDate;
            mealType = newMealType;
            return;
        }
        if (calories == null || calories < 0 || !validNutrient(carbohydrate)
                || !validNutrient(protein) || !validNutrient(fat)) {
            throw new IllegalArgumentException("기존 기록의 영양 정보가 불완전하여 양을 변경할 수 없습니다.");
        }
        final int newCalories;
        try {
            newCalories = BigDecimal.valueOf(calories).multiply(newAmount)
                    .divide(amount, 0, RoundingMode.HALF_UP).intValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("변경한 섭취량의 열량을 저장할 수 없습니다.", exception);
        }
        BigDecimal newCarbohydrate = scaleSnapshot(carbohydrate, newAmount);
        BigDecimal newProtein = scaleSnapshot(protein, newAmount);
        BigDecimal newFat = scaleSnapshot(fat, newAmount);
        // Calculate every field before applying anything so failures leave the snapshot intact.
        apply(newDate, newMealType, foodName, newAmount, newCalories, newCarbohydrate, newProtein, newFat);
    }
    private static boolean validNutrient(BigDecimal value) {
        return value != null && value.signum() >= 0;
    }
    private BigDecimal scaleSnapshot(BigDecimal value, BigDecimal newAmount) {
        return value.multiply(newAmount).divide(amount, 2, RoundingMode.HALF_UP);
    }
    private void apply(LocalDate d, MealType mt, String n, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){date=d;mealType=mt;foodName=n;amount=a;calories=c;carbohydrate=carb;protein=p;fat=f;}
    public Long getId(){return id;} public Member getMember(){return member;} public LocalDate getDate(){return date;} public MealType getMealType(){return mealType;}
    public String getFoodName(){return foodName;} public BigDecimal getAmount(){return amount;} public Integer getCalories(){return calories;}
    public FoodMaster getFoodMaster(){return foodMaster;} public FoodUnit getAmountUnit(){return amountUnit;}
    public BigDecimal getCarbohydrate(){return carbohydrate;} public BigDecimal getProtein(){return protein;} public BigDecimal getFat(){return fat;}
}
