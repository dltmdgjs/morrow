package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Type;
import java.time.LocalDate;
import java.time.DayOfWeek;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Converter;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/** Uses the existing authenticated transport and a fresh account scope for every operation. */
public final class CommunityGateway {
    public static final int MAX_PHOTO_BYTES = 5 * 1024 * 1024;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final Set<String> CATEGORIES = Set.of("ALL", "MEAL", "EXERCISE", "QUESTION");
    private static final Set<String> VIEWS = Set.of("ALL", "SAVED", "MINE");
    private static final Set<String> TOPICS = Set.of("MEAL", "CARDIO", "STRENGTH", "FLEXIBILITY", "RECOVERY");
    private static final Set<String> GROUP_VIEWS = Set.of("ALL", "MINE", "RECOMMENDED");
    private static final Set<String> CHALLENGES = Set.of("ACTIVE_THREE_DAYS", "STRENGTH_TWO_DAYS");
    private final CommunityApi api;
    private final SessionStore sessions;
    private final Executor callbacks;

    CommunityGateway(HttpUrl base, OkHttpClient authenticated, SessionStore sessions, Executor callbacks) {
        this.sessions = Objects.requireNonNull(sessions); this.callbacks = Objects.requireNonNull(callbacks);
        api = new Retrofit.Builder().baseUrl(base).client(authenticated).callbackExecutor(callbacks)
                .addConverterFactory(new ImageConverter()).addConverterFactory(GsonConverterFactory.create())
                .build().create(CommunityApi.class);
    }

    public boolean hasSession() { SessionSnapshot value = sessions.current(); return value != null && value.refreshExpiresAt > System.currentTimeMillis(); }
    public BooleanSupplier sessionValidity() {
        SessionSnapshot scope = sessions.current();
        return () -> valid(scope);
    }
    public Call<?> me(HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.me(s.memberId, s)); }
    public Call<?> profile(JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.profile(s.memberId, copy(body), s)); }
    public Call<?> feed(String category, String view, Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            if (!CATEGORIES.contains(category) || !VIEWS.contains(view)) throw invalid();
            page(beforeId, size); return api.feed(s.memberId, category, view, beforeId, size, s);
        });
    }
    public Call<?> detail(long postId, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.detail(s.memberId, id(postId), s)); }
    public Call<?> createPost(JsonObject body, byte[] jpeg, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            JsonObject snapshot = anonymity(idempotent(body));
            recordSelection(snapshot);
            if (jpeg == null) return api.createPost(s.memberId, snapshot, s);
            return api.createPhotoPost(s.memberId, RequestBody.create(snapshot.toString(), JSON),
                    photo(jpeg), s);
        });
    }
    public Call<?> editPost(long postId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return editPost(postId, body, null, cb); }
    public Call<?> editPost(long postId, JsonObject body, byte[] jpeg, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            long target = id(postId); JsonObject snapshot = anonymity(copy(body)); recordSelection(snapshot);
            if (jpeg == null) return api.editPost(s.memberId, target, snapshot, s);
            return api.editPhotoPost(s.memberId, target, RequestBody.create(snapshot.toString(), JSON), photo(jpeg), s);
        });
    }
    public Call<?> deletePost(long postId, HealthGateway.Callback<Void> cb) { return send(cb, s -> api.deletePost(s.memberId, id(postId), s), true); }
    public Call<?> cheer(long postId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.cheer(s.memberId, id(postId), flag("active", active), s)); }
    public Call<?> bookmark(long postId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.bookmark(s.memberId, id(postId), flag("active", active), s)); }
    public Call<?> comments(long postId, Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> { page(beforeId, size); return api.comments(s.memberId, id(postId), beforeId, size, s); });
    }
    public Call<?> addComment(long postId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.addComment(s.memberId, id(postId), anonymity(idempotent(body)), s)); }
    public Call<?> editComment(long commentId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.editComment(s.memberId, id(commentId), anonymity(copy(body)), s)); }
    public Call<?> deleteComment(long commentId, HealthGateway.Callback<Void> cb) { return send(cb, s -> api.deleteComment(s.memberId, id(commentId), s), true); }
    public Call<?> report(JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.report(s.memberId, copy(body), s)); }
    public Call<?> blocks(HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.blocks(s.memberId, s)); }
    public Call<?> setBlocked(long authorId, boolean blocked, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.setBlocked(s.memberId, id(authorId), flag("blocked", blocked), s)); }
    public Call<?> hidePost(long postId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.hidePost(s.memberId, id(postId), flag("active", active), s)); }
    public Call<?> hideAnonymousComments(long commentId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.hideAnonymousComments(s.memberId, id(commentId), flag("active", active), s)); }
    public Call<?> hidden(HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.hidden(s.memberId, s)); }
    public Call<?> unhide(long entryId, HealthGateway.Callback<Void> cb) { return send(cb, s -> api.unhide(s.memberId, id(entryId), s), true); }
    public Call<?> image(long postId, HealthGateway.Callback<byte[]> cb) { return send(cb, s -> api.image(s.memberId, id(postId), s)); }
    public Call<?> plans(LocalDate date, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.plans(s.memberId, Objects.requireNonNull(date).toString(), s)); }
    public Call<?> importPlan(long postId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.importPlan(s.memberId, id(postId), idempotent(body), s)); }
    public Call<?> completePlan(long planId, LocalDate date, HealthGateway.Callback<JsonObject> cb) {
        JsonObject body = new JsonObject(); if (date != null) body.addProperty("date", date.toString());
        return completePlan(planId, body, cb);
    }
    public Call<?> completePlan(long planId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.completePlan(s.memberId, id(planId), copy(body), s)); }
    public Call<?> reports(Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> { page(beforeId, size); return api.reports(s.memberId, beforeId, size, s); });
    }
    public Call<?> resolveReport(long reportId, String action, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            if (!Set.of("DISMISS", "HIDE_POST", "HIDE_COMMENT").contains(action)) throw invalid();
            JsonObject body = new JsonObject(); body.addProperty("action", action);
            return api.resolveReport(s.memberId, id(reportId), body, s);
        });
    }
    public Call<?> topics(HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.topics(s.memberId, s)); }
    public Call<?> updateTopics(JsonObject body, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            JsonObject selected = copy(body);
            if (!selected.has("topics") || !selected.get("topics").isJsonArray() || selected.getAsJsonArray("topics").size() > 3) throw invalid();
            Set<String> distinct = new java.util.HashSet<>();
            for (var value : selected.getAsJsonArray("topics")) {
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                        || !TOPICS.contains(value.getAsString()) || !distinct.add(value.getAsString())) throw invalid();
            }
            return api.updateTopics(s.memberId, selected, s);
        });
    }
    public Call<?> discover(Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> { page(beforeId, size); return api.discover(s.memberId, beforeId, size, s); });
    }
    public Call<?> following(Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> { page(beforeId, size); return api.following(s.memberId, beforeId, size, s); });
    }
    public Call<?> following(String category, Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            if (!CATEGORIES.contains(category)) throw invalid();
            page(beforeId, size);
            return api.followingByCategory(s.memberId, "ALL".equals(category) ? null : category, beforeId, size, s);
        });
    }
    public Call<?> author(long authorId, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.author(s.memberId, id(authorId), s)); }
    public Call<?> follow(long authorId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.follow(s.memberId, id(authorId), flag("active", active), s)); }
    public Call<?> challenges(HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.challenges(s.memberId, s)); }
    public Call<?> participate(String code, LocalDate weekStart, boolean active, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            if (!CHALLENGES.contains(code) || weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) throw invalid();
            JsonObject body = flag("active", active); body.addProperty("weekStart", weekStart.toString());
            return api.participate(s.memberId, code, body, s);
        });
    }
    public Call<?> groups(String view, String topic, Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            if (!GROUP_VIEWS.contains(view) || topic != null && !TOPICS.contains(topic)) throw invalid();
            page(beforeId, size); return api.groups(s.memberId, view, topic, beforeId, size, s);
        });
    }
    public Call<?> createGroup(JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.createGroup(s.memberId, groupBody(idempotent(body)), s)); }
    public Call<?> group(long groupId, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.group(s.memberId, id(groupId), s)); }
    public Call<?> editGroup(long groupId, JsonObject body, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.editGroup(s.memberId, id(groupId), groupBody(copy(body)), s)); }
    public Call<?> groupMembership(long groupId, boolean active, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.groupMembership(s.memberId, id(groupId), flag("active", active), s)); }
    public Call<?> closeGroup(long groupId, HealthGateway.Callback<JsonObject> cb) { return send(cb, s -> api.closeGroup(s.memberId, id(groupId), new JsonObject(), s)); }
    public Call<?> groupPosts(long groupId, Long beforeId, int size, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> { page(beforeId, size); return api.groupPosts(s.memberId, id(groupId), beforeId, size, s); });
    }
    public Call<?> createGroupPost(long groupId, JsonObject body, byte[] jpeg, HealthGateway.Callback<JsonObject> cb) {
        return send(cb, s -> {
            long target = id(groupId); JsonObject snapshot = anonymity(idempotent(body)); recordSelection(snapshot);
            if (jpeg == null) return api.createGroupPost(s.memberId, target, snapshot, s);
            return api.createGroupPhotoPost(s.memberId, target, RequestBody.create(snapshot.toString(), JSON), photo(jpeg), s);
        });
    }

    private <T> Call<?> send(HealthGateway.Callback<T> callback, Factory<T> factory) { return send(callback, factory, false); }
    private <T> Call<?> send(HealthGateway.Callback<T> callback, Factory<T> factory, boolean emptyAllowed) {
        Objects.requireNonNull(callback);
        SessionSnapshot scope = sessions.current();
        if (!valid(scope)) {
            callbacks.execute(() -> { if (sessions.current() == scope && !hasSession()) callback.onError(ApiError.unauthorized()); });
            return null;
        }
        final Call<T> call;
        try { call = factory.create(scope); }
        catch (RuntimeException badInput) {
            callbacks.execute(() -> { if (valid(scope)) callback.onError(new ApiError(400, "INVALID_INPUT", "입력 내용을 확인해 주세요.")); });
            return null;
        }
        call.enqueue(new retrofit2.Callback<T>() {
            @Override public void onResponse(Call<T> request, Response<T> response) {
                if (request.isCanceled() || !valid(scope)) {
                    // A terminal rejected refresh clears the old session. Surface only a fixed
                    // auth failure, never that response's contents or a callback to a newer login.
                    if (!request.isCanceled() && response.code() == 401 && sessions.current() == null)
                        callback.onError(ApiError.unauthorized());
                    if (response.errorBody() != null) response.errorBody().close(); return;
                }
                if (!response.isSuccessful()) { callback.onError(ApiError.from(response)); return; }
                if (!emptyAllowed && response.body() == null) {
                    callback.onError(new ApiError(0, "INVALID_RESPONSE", "서버 응답을 확인하지 못했어요.")); return;
                }
                callback.onSuccess(response.body());
            }
            @Override public void onFailure(Call<T> request, Throwable failure) {
                if (!request.isCanceled() && valid(scope)) callback.onError(ApiError.network(false));
            }
        });
        return call;
    }
    private boolean valid(SessionSnapshot scope) {
        SessionSnapshot current = sessions.current();
        return scope != null && scope.sameSession(current) && current.refreshExpiresAt > System.currentTimeMillis();
    }
    private interface Factory<T> { Call<T> create(SessionSnapshot scope); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid community input"); }
    private static long id(long value) { if (value <= 0) throw invalid(); return value; }
    private static void page(Long beforeId, int size) { if (beforeId != null) id(beforeId); if (size < 1 || size > 50) throw invalid(); }
    private static JsonObject copy(JsonObject value) { if (value == null) throw invalid(); return value.deepCopy(); }
    private static JsonObject flag(String name, boolean value) { JsonObject body = new JsonObject(); body.addProperty(name, value); return body; }
    /** Omission keeps the server's safe default; an explicit choice must remain an actual boolean. */
    private static JsonObject anonymity(JsonObject body) {
        if (body.has("anonymous") && (!body.get("anonymous").isJsonPrimitive()
                || !body.getAsJsonPrimitive("anonymous").isBoolean())) throw invalid();
        return body;
    }
    private static JsonObject groupBody(JsonObject body) {
        String name = text(body, "name"), topic = text(body, "topic");
        if (name.length() < 2 || name.length() > 40 || name.trim().isEmpty() || !TOPICS.contains(topic)) throw invalid();
        if (body.has("description") && !body.get("description").isJsonNull() && text(body, "description").length() > 300) throw invalid();
        return body;
    }
    private static String text(JsonObject body, String field) {
        if (!body.has(field) || !body.get(field).isJsonPrimitive() || !body.getAsJsonPrimitive(field).isString()) throw invalid();
        return body.get(field).getAsString();
    }
    private static MultipartBody.Part photo(byte[] jpeg) {
        if (jpeg == null || jpeg.length < 3 || jpeg.length > MAX_PHOTO_BYTES || (jpeg[0] & 255) != 255
                || (jpeg[1] & 255) != 216 || (jpeg[2] & 255) != 255) throw invalid();
        return MultipartBody.Part.createFormData("image", "community.jpg",
                RequestBody.create(jpeg.clone(), MediaType.get("image/jpeg")));
    }
    private static void recordSelection(JsonObject body) {
        boolean legacy = body.has("recordId") && !body.get("recordId").isJsonNull();
        boolean multiple = body.has("recordIds") && !body.get("recordIds").isJsonNull();
        if (!multiple) return;
        if (legacy || !body.get("recordIds").isJsonArray()) throw invalid();
        var selected = body.getAsJsonArray("recordIds");
        int maximum = body.has("recordType") && "FOOD".equals(body.get("recordType").getAsString()) ? 1 : 10;
        if (selected.isEmpty() || selected.size() > maximum) throw invalid();
        java.util.HashSet<Long> distinct = new java.util.HashSet<>();
        for (var value : selected) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw invalid();
            long selectedId = value.getAsBigDecimal().longValueExact();
            if (selectedId <= 0 || !distinct.add(selectedId)) throw invalid();
        }
    }
    private static JsonObject idempotent(JsonObject body) {
        JsonObject value = copy(body);
        if (!value.has("clientRequestId") || !value.get("clientRequestId").isJsonPrimitive()
                || !value.getAsJsonPrimitive("clientRequestId").isString()) throw invalid();
        String key = value.get("clientRequestId").getAsString();
        if (!UUID.fromString(key).toString().equals(key)) throw invalid();
        return value;
    }

    /** Community photos have a separate bounded JPEG transport, not an arbitrary image loader. */
    static final class ImageConverter extends Converter.Factory {
        @Override public Converter<ResponseBody, ?> responseBodyConverter(Type type, Annotation[] annotations, Retrofit retrofit) {
            return getRawType(type) == byte[].class ? ImageConverter::read : null;
        }
        static byte[] read(ResponseBody body) throws IOException {
            try (ResponseBody response = body) {
                if (response.contentType() == null || !"image".equals(response.contentType().type())
                        || !"jpeg".equals(response.contentType().subtype()) || response.contentLength() > MAX_PHOTO_BYTES)
                    throw new IOException("Invalid community image");
                ByteArrayOutputStream output = new ByteArrayOutputStream(); InputStream input = response.byteStream();
                byte[] buffer = new byte[8192];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (count > MAX_PHOTO_BYTES - output.size()) throw new IOException("Community image too large");
                    output.write(buffer, 0, count);
                }
                byte[] value = output.toByteArray();
                if (value.length < 3 || (value[0] & 255) != 255 || (value[1] & 255) != 216 || (value[2] & 255) != 255)
                    throw new IOException("Invalid community JPEG");
                return value;
            }
        }
    }
}
