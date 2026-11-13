package com.daniel.health.morrow.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import okhttp3.MultipartBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.DELETE;
import retrofit2.http.GET;
import retrofit2.http.Multipart;
import retrofit2.http.PATCH;
import retrofit2.http.POST;
import retrofit2.http.PUT;
import retrofit2.http.Part;
import retrofit2.http.Path;
import retrofit2.http.Query;
import retrofit2.http.Tag;

/** Paths deliberately include api/: the configured base URL is the server root. */
interface HealthApi {
    @POST("api/auth/login") Call<JsonObject> login(@Body JsonObject body);
    @POST("api/auth/signup") Call<JsonObject> signup(@Body JsonObject body);
    @POST("api/auth/google/challenge") Call<JsonObject> googleChallenge();
    @POST("api/auth/google") Call<JsonObject> googleLogin(@Body JsonObject body);
    @POST("api/auth/refresh") Call<JsonObject> refresh(@Body JsonObject body);
    @POST("api/auth/logout") Call<Void> logout(@Body JsonObject body);

    @GET("api/members/{member}") Call<JsonObject> member(@Path("member") long member, @Tag SessionSnapshot scope);
    @PATCH("api/members/{member}/profile") Call<JsonObject> profile(@Path("member") long member,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/profile/goal-preview") Call<JsonObject> goalPreview(@Path("member") long member,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/daily-records") Call<JsonObject> daily(@Path("member") long member,
            @Query("date") String date, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/{resource}") Call<JsonArray> records(@Path("member") long member,
            @Path("resource") String resource, @Query("startDate") String start,
            @Query("endDate") String end, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/{resource}") Call<JsonObject> range(@Path("member") long member,
            @Path(value = "resource", encoded = true) String resource, @Query("startDate") String start,
            @Query("endDate") String end, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/weights/latest") Call<JsonObject> latestWeight(@Path("member") long member,
            @Query("beforeDate") String beforeDate, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/{resource}") Call<JsonObject> create(@Path("member") long member,
            @Path(value = "resource", encoded = true) String resource, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/{resource}/{id}") Call<JsonObject> update(@Path("member") long member,
            @Path("resource") String resource, @Path("id") long id, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/{resource}/{id}/from-master") Call<JsonObject> updateFromMaster(
            @Path("member") long member, @Path("resource") String resource, @Path("id") long id,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @DELETE("api/members/{member}/{resource}/{id}") Call<Void> delete(@Path("member") long member,
            @Path("resource") String resource, @Path("id") long id, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/foods/from-master/batch") Call<JsonArray> foodBatch(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @Multipart
    @POST("api/members/{member}/food-vision/analyze") Call<JsonObject> analyzeFoodPhoto(
            @Path("member") long member, @Part MultipartBody.Part image, @Tag SessionSnapshot scope,
            @Tag HealthGateway.FoodPhotoConsentScope consentScope);
    @GET("api/{resource}/search") Call<JsonArray> search(@Path("resource") String resource,
            @Query("keyword") String keyword, @Tag SessionSnapshot scope);
    @GET("api/foods/{id}") Call<JsonObject> foodMaster(@Path("id") long id, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/daily-missions/today") Call<JsonObject> mission(
            @Path("member") long member, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/daily-missions/today") Call<JsonObject> ensureMission(
            @Path("member") long member, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/daily-missions/{id}/complete") Call<JsonObject> completeMission(
            @Path("member") long member, @Path("id") long id, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/daily-missions/today/collection") Call<JsonObject> missionCollection(
            @Path("member") long member, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/daily-missions/today/collection") Call<JsonObject> ensureMissionCollection(
            @Path("member") long member, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/daily-missions/items/{id}/complete") Call<JsonObject> completeMissionItem(
            @Path("member") long member, @Path("id") long id, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/gamification/progress") Call<JsonObject> progress(
            @Path("member") long member, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/workout-plans") Call<JsonObject> workoutPlans(
            @Path("member") long member, @Query("date") String date, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/workout-plans") Call<JsonObject> createWorkoutPlan(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/workout-plans/{plan}/items/{item}/complete") Call<JsonObject> completeWorkoutPlanItem(
            @Path("member") long member, @Path("plan") long plan, @Path("item") long item,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/messages") Call<JsonObject> history(@Path("member") long member,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/chat/messages") Call<JsonObject> chat(@Path("member") long member,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/messages/{id}/status") Call<JsonObject> chatStatus(
            @Path("member") long member, @Path("id") long id, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/messages/{id}/exercise-guides") Call<JsonObject> exerciseGuides(
            @Path("member") long member, @Path("id") long id, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/chat/messages/{id}/retry") Call<JsonObject> retryChat(
            @Path("member") long member, @Path("id") long id, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/rooms") Call<JsonObject> rooms(@Path("member") long member,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/chat/rooms") Call<JsonObject> createRoom(@Path("member") long member,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @DELETE("api/members/{member}/chat/rooms/{room}") Call<Void> deleteRoom(@Path("member") long member,
            @Path("room") long room, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/rooms/{room}/messages") Call<JsonObject> roomHistory(
            @Path("member") long member, @Path("room") long room,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/chat/rooms/{room}/messages") Call<JsonObject> roomChat(
            @Path("member") long member, @Path("room") long room,
            @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/chat/rooms/{room}/messages/{id}/status") Call<JsonObject> roomChatStatus(
            @Path("member") long member, @Path("room") long room, @Path("id") long id,
            @Tag SessionSnapshot scope);
    @POST("api/members/{member}/chat/rooms/{room}/messages/{id}/retry") Call<JsonObject> retryRoomChat(
            @Path("member") long member, @Path("room") long room, @Path("id") long id,
            @Tag SessionSnapshot scope);
    @POST("api/members/{member}/nearby-restaurants") Call<JsonObject> nearbyRestaurants(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/nearby-restaurants/recommendations") Call<JsonObject> nearbyRestaurantRecommendations(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/nearby-restaurants/recommendations") Call<JsonObject> guidedNearbyRestaurantRecommendations(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope,
            @Tag HealthGateway.MealGuidanceScope consentScope);
    @POST("api/members/{member}/nearby-restaurants/photo") Call<byte[]> nearbyRestaurantPhoto(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/dining/menu-comparisons") Call<JsonObject> compareMenus(
            @Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope,
            @Tag HealthGateway.MenuComparisonScope consentScope);
    @POST("api/members/{member}/ai-feedback") Call<JsonObject> feedback(
            @Path("member") long member, @Tag SessionSnapshot scope);
}
