package com.example.myserver.dto.places;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Source-reported menu facts and local planning comparisons, never a health score. */
public record NearbyRecommendationsResponse(
        String provider, String attribution, String ranking, Personalization personalization,
        List<RestaurantRecommendation> restaurants, RecommendationPolicy policy,
        @JsonInclude(JsonInclude.Include.NON_NULL) MealGuidance mealGuidance,
        @JsonInclude(JsonInclude.Include.NON_NULL) MenuComparisonResponse menuPersonalization) {
    public NearbyRecommendationsResponse(String provider, String attribution, String ranking, Personalization personalization,
            List<RestaurantRecommendation> restaurants, RecommendationPolicy policy, MealGuidance mealGuidance) {
        this(provider, attribution, ranking, personalization, restaurants, policy, mealGuidance, null);
    }
    public NearbyRecommendationsResponse(String provider, String attribution, String ranking, Personalization personalization,
            List<RestaurantRecommendation> restaurants, RecommendationPolicy policy) {
        this(provider, attribution, ranking, personalization, restaurants, policy, null);
    }
    /** Compatibility constructor for callers that only need the original contract. */
    public NearbyRecommendationsResponse(String provider, String attribution, String ranking, Personalization personalization,
            List<RestaurantRecommendation> restaurants) {
        this(provider, attribution, ranking, personalization, restaurants, null);
    }
    public record RecommendationPolicy(String version, List<String> criteria,
                                       int verifiedMenuRestaurantCount, int comparedMenuRestaurantCount) {}
    /** Own-data meal direction, not a claim about a restaurant's actual menu or nutritional safety. */
    public record MealGuidance(String status, String title, String summary,
                               List<MealDirection> directions, List<String> limitations) {}
    public record MealDirection(String id, String title, String reason) {}
    public record Personalization(
            String status, LocalDate asOfDate, Integer dailyCalorieGoal,
            BigDecimal latestWeight, LocalDate latestWeightDate, BigDecimal goalWeight,
            Today today, Recent recent, String proteinComparisonBasis,
            List<String> guidance, List<String> limitations,
            @JsonInclude(JsonInclude.Include.NON_NULL) DiningRecordContext diningRecordContext) {
        public Personalization(String status, LocalDate asOfDate, Integer dailyCalorieGoal,
                BigDecimal latestWeight, LocalDate latestWeightDate, BigDecimal goalWeight,
                Today today, Recent recent, String proteinComparisonBasis,
                List<String> guidance, List<String> limitations) {
            this(status, asOfDate, dailyCalorieGoal, latestWeight, latestWeightDate, goalWeight,
                    today, recent, proteinComparisonBasis, guidance, limitations, null);
        }
    }
    /** Bounded observations of this member's stored records, not a complete diet or inferred restaurant facts. */
    public record DiningRecordContext(DailyTargets targets, List<FoodObservation> foodRecords,
            long foodRecordCount, boolean foodDetailsTruncated, List<ExerciseObservation> exerciseRecords,
            long exerciseRecordCount, boolean exerciseDetailsTruncated, List<MealTotals> todayMealTotals,
            @JsonInclude(JsonInclude.Include.NON_NULL) PreviousDayContext previousDay) {
        public DiningRecordContext(DailyTargets targets, List<FoodObservation> foodRecords,
                long foodRecordCount, boolean foodDetailsTruncated, List<ExerciseObservation> exerciseRecords,
                long exerciseRecordCount, boolean exerciseDetailsTruncated, List<MealTotals> todayMealTotals) {
            this(targets, foodRecords, foodRecordCount, foodDetailsTruncated, exerciseRecords,
                    exerciseRecordCount, exerciseDetailsTruncated, todayMealTotals, null);
        }
    }
    /** A separate Seoul-calendar-day snapshot, never added to today's intake or treated as a food allowance. */
    public record PreviousDayContext(boolean foodRecorded, long foodRecordCount, Long calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
            boolean exerciseRecorded, long exerciseRecordCount, Long exerciseMinutes, Long caloriesBurned,
            List<FoodObservation> foodRecords, boolean foodDetailsTruncated,
            List<ExerciseObservation> exerciseRecords, boolean exerciseDetailsTruncated) {}
    /** Same saved-calorie 50:20:30 planning split used by goal setup; not an individual nutrient prescription. */
    public record DailyTargets(String basis, Integer calories, BigDecimal carbohydrateGrams,
                               BigDecimal proteinGrams, BigDecimal fatGrams) {}
    public record FoodObservation(int daysAgo, String mealType, String foodName) {}
    public record ExerciseObservation(int daysAgo, String exerciseName, Integer durationMinutes,
                                      Integer caloriesBurned, String category) {}
    /** An absent meal is omitted. An incomplete nutrient aggregate remains null rather than zero. */
    public record MealTotals(String mealType, long recordCount, Long calories, BigDecimal carbohydrate,
                             BigDecimal protein, BigDecimal fat) {}
    public record Today(boolean foodRecorded, int foodRecordCount, Long calories,
                        BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
                        boolean exerciseRecorded, Long exerciseMinutes) {}
    public record Recent(LocalDate startDate, LocalDate endDate, int days, int foodRecordedDays,
                         BigDecimal averageCaloriesPerRecordedDay, BigDecimal averageCarbohydratePerRecordedDay,
                         BigDecimal averageProteinPerRecordedDay, BigDecimal averageFatPerRecordedDay,
                         int exerciseRecordedDays, long exerciseMinutes) {}
    public record RestaurantRecommendation(
            String placeId, String name, String address, double latitude, double longitude,
            long distanceMeters, String googleMapsUri, List<NearbyRestaurantsResponse.Attribution> attributions,
            List<String> types, List<String> typeHints, String menuAvailability, String menuGuide,
            List<MenuRecommendation> recommendedMenus, Double rating, Integer userRatingCount,
            List<NearbyRestaurantsResponse.Photo> photos, String recommendationTier,
            List<String> recommendationReasons, String recommendationBasis, List<String> orderingTips) {
        public RestaurantRecommendation(String placeId, String name, String address, double latitude, double longitude,
                long distanceMeters, String googleMapsUri, List<NearbyRestaurantsResponse.Attribution> attributions,
                List<String> types, List<String> typeHints, String menuAvailability, String menuGuide,
                List<MenuRecommendation> recommendedMenus, Double rating, Integer userRatingCount,
                List<NearbyRestaurantsResponse.Photo> photos, String recommendationTier, List<String> recommendationReasons) {
            this(placeId, name, address, latitude, longitude, distanceMeters, googleMapsUri, attributions, types, typeHints,
                    menuAvailability, menuGuide, recommendedMenus, rating, userRatingCount, photos, recommendationTier,
                    recommendationReasons, recommendedMenus != null && recommendedMenus.stream().anyMatch(menu -> !menu.developmentPreview())
                            ? "VERIFIED_MENU" : "GENERAL_DISCOVERY", List.of());
        }
        public RestaurantRecommendation(String placeId, String name, String address, double latitude, double longitude,
                long distanceMeters, String googleMapsUri, List<NearbyRestaurantsResponse.Attribution> attributions,
                List<String> types, List<String> typeHints, String menuAvailability, String menuGuide,
                List<MenuRecommendation> recommendedMenus) {
            this(placeId, name, address, latitude, longitude, distanceMeters, googleMapsUri, attributions, types, typeHints,
                    menuAvailability, menuGuide, recommendedMenus, null, null, List.of(),
                    recommendedMenus == null || recommendedMenus.isEmpty() ? "DISCOVERY_ONLY" : "VERIFIED_MENU_AVAILABLE", List.of());
        }
    }
    public record MenuRecommendation(
            String menuId, String name, String portion, BigDecimal calories,
            BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat,
            String nutritionStatus, String sourceUrl, LocalDate checkedAt, LocalDate expiresAt,
            List<String> reasons, String portionStatus, @JsonInclude(JsonInclude.Include.NON_NULL) String nutritionSourceUrl,
            boolean developmentPreview, @JsonInclude(JsonInclude.Include.NON_NULL) String comparisonRef,
            String useBasis, String menuScope, @JsonInclude(JsonInclude.Include.NON_NULL) String brandId) {
        public MenuRecommendation {
            if (useBasis == null) useBasis = developmentPreview ? "DEVELOPMENT_PREVIEW" : "APPROVED_SOURCE";
            if (menuScope == null) menuScope = "BRANCH_REVIEWED";
        }
        public MenuRecommendation(String menuId, String name, String portion, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String nutritionStatus,
                String sourceUrl, LocalDate checkedAt, LocalDate expiresAt, List<String> reasons,
                String portionStatus, String nutritionSourceUrl, boolean developmentPreview, String comparisonRef, String useBasis) {
            this(menuId, name, portion, calories, carbohydrate, protein, fat, nutritionStatus, sourceUrl,
                    checkedAt, expiresAt, reasons, portionStatus, nutritionSourceUrl, developmentPreview, comparisonRef, useBasis, null, null);
        }
        public MenuRecommendation(String menuId, String name, String portion, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String nutritionStatus,
                String sourceUrl, LocalDate checkedAt, LocalDate expiresAt, List<String> reasons,
                String portionStatus, String nutritionSourceUrl, boolean developmentPreview, String comparisonRef) {
            this(menuId, name, portion, calories, carbohydrate, protein, fat, nutritionStatus, sourceUrl,
                    checkedAt, expiresAt, reasons, portionStatus, nutritionSourceUrl, developmentPreview, comparisonRef, null);
        }
        public MenuRecommendation(String menuId, String name, String portion, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String nutritionStatus,
                String sourceUrl, LocalDate checkedAt, LocalDate expiresAt, List<String> reasons,
                String portionStatus, String nutritionSourceUrl, boolean developmentPreview) {
            this(menuId, name, portion, calories, carbohydrate, protein, fat, nutritionStatus, sourceUrl,
                    checkedAt, expiresAt, reasons, portionStatus, nutritionSourceUrl, developmentPreview, null);
        }
        public MenuRecommendation(String menuId, String name, String portion, BigDecimal calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String nutritionStatus,
                String sourceUrl, LocalDate checkedAt, LocalDate expiresAt, List<String> reasons,
                String portionStatus, String nutritionSourceUrl) {
            this(menuId, name, portion, calories, carbohydrate, protein, fat, nutritionStatus, sourceUrl,
                    checkedAt, expiresAt, reasons, portionStatus, nutritionSourceUrl, false);
        }
        public MenuRecommendation(String menuId, String name, String portion, Integer calories,
                BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat, String nutritionStatus,
                String sourceUrl, LocalDate checkedAt, LocalDate expiresAt, List<String> reasons) {
            this(menuId, name, portion, calories == null ? null : BigDecimal.valueOf(calories), carbohydrate, protein, fat, nutritionStatus, sourceUrl,
                    checkedAt, expiresAt, reasons, "KNOWN",
                    calories != null || carbohydrate != null || protein != null || fat != null ? sourceUrl : null, false);
        }
    }
}
