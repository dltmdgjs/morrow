package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;
import retrofit2.Call;
import retrofit2.http.*;

/** Authenticated community paths. No caller-supplied URL or private member identifier. */
interface CommunityApi {
    @GET("api/members/{member}/community/me") Call<JsonObject> me(@Path("member") long member, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/profile") Call<JsonObject> profile(@Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/posts") Call<JsonObject> feed(@Path("member") long member,
            @Query("category") String category, @Query("view") String view, @Query("beforeId") Long beforeId,
            @Query("size") int size, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/posts/{postId}") Call<JsonObject> detail(@Path("member") long member, @Path("postId") long postId, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/posts") Call<JsonObject> createPost(@Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @Multipart @POST("api/members/{member}/community/posts") Call<JsonObject> createPhotoPost(@Path("member") long member,
            @Part("data") RequestBody data, @Part MultipartBody.Part image, @Tag SessionSnapshot scope);
    @PATCH("api/members/{member}/community/posts/{postId}") Call<JsonObject> editPost(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @Multipart @PATCH("api/members/{member}/community/posts/{postId}") Call<JsonObject> editPhotoPost(@Path("member") long member,
            @Path("postId") long postId, @Part("data") RequestBody data, @Part MultipartBody.Part image, @Tag SessionSnapshot scope);
    @DELETE("api/members/{member}/community/posts/{postId}") Call<Void> deletePost(@Path("member") long member, @Path("postId") long postId, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/posts/{postId}/cheer") Call<JsonObject> cheer(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/posts/{postId}/bookmark") Call<JsonObject> bookmark(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/posts/{postId}/comments") Call<JsonObject> comments(@Path("member") long member, @Path("postId") long postId,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/posts/{postId}/comments") Call<JsonObject> addComment(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PATCH("api/members/{member}/community/comments/{commentId}") Call<JsonObject> editComment(@Path("member") long member, @Path("commentId") long commentId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @DELETE("api/members/{member}/community/comments/{commentId}") Call<Void> deleteComment(@Path("member") long member, @Path("commentId") long commentId, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/reports") Call<JsonObject> report(@Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/blocks") Call<JsonObject> blocks(@Path("member") long member, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/blocks/{authorId}") Call<JsonObject> setBlocked(@Path("member") long member, @Path("authorId") long authorId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/posts/{postId}/hidden") Call<JsonObject> hidePost(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/comments/{commentId}/anonymous-hidden") Call<JsonObject> hideAnonymousComments(@Path("member") long member, @Path("commentId") long commentId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/hidden") Call<JsonObject> hidden(@Path("member") long member, @Tag SessionSnapshot scope);
    @DELETE("api/members/{member}/community/hidden/{entryId}") Call<Void> unhide(@Path("member") long member, @Path("entryId") long entryId, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/posts/{postId}/image") Call<byte[]> image(@Path("member") long member, @Path("postId") long postId, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/plans") Call<JsonObject> plans(@Path("member") long member, @Query("date") String date, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/posts/{postId}/plan") Call<JsonObject> importPlan(@Path("member") long member, @Path("postId") long postId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/plans/{planId}/complete") Call<JsonObject> completePlan(@Path("member") long member, @Path("planId") long planId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/reports") Call<JsonObject> reports(@Path("member") long member, @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/reports/{reportId}/resolve") Call<JsonObject> resolveReport(@Path("member") long member, @Path("reportId") long reportId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/topics") Call<JsonObject> topics(@Path("member") long member, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/topics") Call<JsonObject> updateTopics(@Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/discover") Call<JsonObject> discover(@Path("member") long member,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/following") Call<JsonObject> following(@Path("member") long member,
            @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/following") Call<JsonObject> followingByCategory(@Path("member") long member,
            @Query("category") String category, @Query("beforeId") Long beforeId,
            @Query("size") int size, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/authors/{authorId}") Call<JsonObject> author(@Path("member") long member, @Path("authorId") long authorId, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/authors/{authorId}/follow") Call<JsonObject> follow(@Path("member") long member, @Path("authorId") long authorId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/challenges") Call<JsonObject> challenges(@Path("member") long member, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/challenges/{code}/participation") Call<JsonObject> participate(@Path("member") long member, @Path("code") String code, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/groups") Call<JsonObject> groups(@Path("member") long member,
            @Query("view") String view, @Query("topic") String topic, @Query("beforeId") Long beforeId,
            @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/groups") Call<JsonObject> createGroup(@Path("member") long member, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/groups/{groupId}") Call<JsonObject> group(@Path("member") long member, @Path("groupId") long groupId, @Tag SessionSnapshot scope);
    @PATCH("api/members/{member}/community/groups/{groupId}") Call<JsonObject> editGroup(@Path("member") long member, @Path("groupId") long groupId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @PUT("api/members/{member}/community/groups/{groupId}/membership") Call<JsonObject> groupMembership(@Path("member") long member, @Path("groupId") long groupId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/groups/{groupId}/close") Call<JsonObject> closeGroup(@Path("member") long member, @Path("groupId") long groupId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @GET("api/members/{member}/community/groups/{groupId}/posts") Call<JsonObject> groupPosts(@Path("member") long member,
            @Path("groupId") long groupId, @Query("beforeId") Long beforeId, @Query("size") int size, @Tag SessionSnapshot scope);
    @POST("api/members/{member}/community/groups/{groupId}/posts") Call<JsonObject> createGroupPost(@Path("member") long member, @Path("groupId") long groupId, @Body JsonObject body, @Tag SessionSnapshot scope);
    @Multipart @POST("api/members/{member}/community/groups/{groupId}/posts") Call<JsonObject> createGroupPhotoPost(@Path("member") long member,
            @Path("groupId") long groupId, @Part("data") RequestBody data, @Part MultipartBody.Part image, @Tag SessionSnapshot scope);
}
