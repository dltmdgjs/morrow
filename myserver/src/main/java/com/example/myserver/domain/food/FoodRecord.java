package com.example.myserver.domain.food;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.math.BigDecimal;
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
        member=m; updateFromMaster(d,mt,master,a,c,carb,p,f);
    }
    public void update(LocalDate d, MealType mt, String n, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        foodMaster=null;amountUnit=null;apply(d,mt,n,a,c,carb,p,f);
    }
    public void updateFromMaster(LocalDate d, MealType mt, FoodMaster master, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){
        if(master==null)throw new IllegalArgumentException("음식 기준 데이터가 필요합니다.");
        foodMaster=master;amountUnit=master.getBaseUnit();apply(d,mt,master.getName(),a,c,carb,p,f);
    }
    private void apply(LocalDate d, MealType mt, String n, BigDecimal a, Integer c, BigDecimal carb, BigDecimal p, BigDecimal f){date=d;mealType=mt;foodName=n;amount=a;calories=c;carbohydrate=carb;protein=p;fat=f;}
    public Long getId(){return id;} public Member getMember(){return member;} public LocalDate getDate(){return date;} public MealType getMealType(){return mealType;}
    public String getFoodName(){return foodName;} public BigDecimal getAmount(){return amount;} public Integer getCalories(){return calories;}
    public FoodMaster getFoodMaster(){return foodMaster;} public FoodUnit getAmountUnit(){return amountUnit;}
    public BigDecimal getCarbohydrate(){return carbohydrate;} public BigDecimal getProtein(){return protein;} public BigDecimal getFat(){return fat;}
}
