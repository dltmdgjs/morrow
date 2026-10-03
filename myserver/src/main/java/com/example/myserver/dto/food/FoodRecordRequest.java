package com.example.myserver.dto.food;
import com.example.myserver.domain.food.MealType;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
public record FoodRecordRequest(@NotNull LocalDate date,@NotNull MealType mealType,@NotBlank @Size(max=150) String foodName,
 @NotNull @DecimalMin(value="0.0",inclusive=false) BigDecimal amount,@NotNull @PositiveOrZero Integer calories,
 @NotNull @DecimalMin("0.0") BigDecimal carbohydrate,@NotNull @DecimalMin("0.0") BigDecimal protein,@NotNull @DecimalMin("0.0") BigDecimal fat) {}
