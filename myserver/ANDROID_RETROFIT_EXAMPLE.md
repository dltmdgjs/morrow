# Android Retrofit 연결 예시

`LocalDate`는 Android DTO에서 우선 `String`(`yyyy-MM-dd`)으로 두면 별도 Gson 어댑터 없이 연결하기 쉽습니다. enum 이름은 서버와 동일해야 합니다.

```java
public interface HealthApi {
    @POST("api/members")
    Call<MemberResponse> createMember(@Body MemberRequest request);

    @GET("api/members/{memberId}")
    Call<MemberResponse> getMember(@Path("memberId") long memberId);

    @POST("api/members/{memberId}/weights")
    Call<WeightRecordResponse> saveWeight(@Path("memberId") long memberId,
                                           @Body WeightRecordRequest request);

    @GET("api/members/{memberId}/foods")
    Call<List<FoodRecordResponse>> getFoods(@Path("memberId") long memberId,
                                             @Query("date") String date,
                                             @Query("mealType") MealType mealType);

    @POST("api/members/{memberId}/foods")
    Call<FoodRecordResponse> createFood(@Path("memberId") long memberId,
                                         @Body FoodRecordRequest request);

    @PUT("api/members/{memberId}/foods/{foodId}")
    Call<FoodRecordResponse> updateFood(@Path("memberId") long memberId,
                                         @Path("foodId") long foodId,
                                         @Body FoodRecordRequest request);

    @DELETE("api/members/{memberId}/foods/{foodId}")
    Call<Void> deleteFood(@Path("memberId") long memberId, @Path("foodId") long foodId);

    @GET("api/members/{memberId}/daily-records")
    Call<DailyRecordResponse> getDailyRecord(@Path("memberId") long memberId,
                                              @Query("date") String date);

    @GET("api/members/{memberId}/statistics")
    Call<StatisticsResponse> getStatistics(@Path("memberId") long memberId,
                                            @Query("startDate") String startDate,
                                            @Query("endDate") String endDate);
}
```

Android DTO 필드는 서버 응답 record의 이름과 일치시키며, `DailyRecordResponse.weight`는 nullable이어야 합니다. `MealType`은 `BREAKFAST`, `LUNCH`, `DINNER`, `SNACK`, 회원 enum도 서버 이름 그대로 선언합니다. 개발 PC의 서버에 에뮬레이터가 접근할 때 Retrofit base URL은 보통 `http://10.0.2.2:8080/`이고 AndroidManifest에 `INTERNET` 권한이 필요합니다.
