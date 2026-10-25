package com.daniel.health.morrow.data;

import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.CommunityGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import retrofit2.Call;

/** Account-bound feed state; writes update a row in place rather than replacing the viewport. */
public final class CommunityState {
    public interface Cancelable { void cancel(); }
    public interface Source {
        Cancelable feed(String category, String view, Long beforeId, int size, HealthGateway.Callback<JsonObject> callback);
        Cancelable me(HealthGateway.Callback<JsonObject> callback);
        BooleanSupplier sessionValidity();
    }
    private static final int PAGE_SIZE = 20;
    private static final String INVALID_RESPONSE = "게시글 정보를 확인하지 못했어요. 다시 불러와 주세요.";
    public final List<JsonObject> posts = new ArrayList<>();
    public JsonObject me;
    public String category = "ALL", view = "ALL", error = "", profileError = "";
    public boolean loading, loadingMore, hasMore;
    public Long nextBeforeId;
    private final Source source;
    private final BooleanSupplier session;
    private final Runnable changed;
    private final Set<Long> excludedAuthors = new HashSet<>();
    private final Set<Long> removedPosts = new HashSet<>();
    private int generation, profileGeneration;
    private Cancelable feedCall, profileCall;
    private boolean disposed;

    public CommunityState(CommunityGateway gateway, Runnable changed) {
        this(new Source() {
            @Override public Cancelable feed(String category, String view, Long beforeId, int size, HealthGateway.Callback<JsonObject> callback) {
                if ("INTERESTS".equals(view)) return cancelable(gateway.discover(beforeId, size, callback));
                if ("FOLLOWING".equals(view)) return cancelable(gateway.following(category, beforeId, size, callback));
                return cancelable(gateway.feed(category, view, beforeId, size, callback));
            }
            @Override public Cancelable me(HealthGateway.Callback<JsonObject> callback) { return cancelable(gateway.me(callback)); }
            @Override public BooleanSupplier sessionValidity() { return gateway.sessionValidity(); }
        }, changed);
    }

    /** A pure-Java fake source can exercise paging and late-callback behavior without Android. */
    public CommunityState(Source source, Runnable changed) {
        this.source = Objects.requireNonNull(source); this.session = source.sessionValidity();
        this.changed = Objects.requireNonNull(changed);
    }
    private static Cancelable cancelable(Call<?> call) { return call == null ? () -> {} : call::cancel; }

    public void setFilter(String category, String view) {
        if (!Set.of("ALL", "MEAL", "EXERCISE", "QUESTION").contains(category)
                || !Set.of("ALL", "SAVED", "MINE", "INTERESTS", "FOLLOWING").contains(view)) throw new IllegalArgumentException("Invalid feed filter");
        if ("INTERESTS".equals(view)) category = "ALL"; // Legacy interest discovery has its own topic filter.
        if (this.category.equals(category) && this.view.equals(view)) return;
        this.category = category; this.view = view;
        posts.clear(); nextBeforeId = null; hasMore = false;
        refresh();
    }
    public void refresh() { load(false); }
    public void loadMore() { if (!loading && !loadingMore && hasMore && nextBeforeId != null) load(true); }

    private void load(boolean append) {
        if (!active()) return;
        int epoch = ++generation;
        if (feedCall != null) feedCall.cancel();
        Long before = append ? nextBeforeId : null;
        loading = !append; loadingMore = append; error = ""; changed.run();
        Cancelable started = source.feed(category, view, before, PAGE_SIZE, new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) {
                if (!current(epoch)) return;
                try {
                    Page page = parse(value, before);
                    if (!append) posts.clear();
                    Set<Long> existing = new HashSet<>(); for (JsonObject row : posts) existing.add(id(row));
                    for (JsonObject row : page.posts) if (!removedPosts.contains(id(row))
                            && !excludedAuthors.contains(authorId(row)) && existing.add(id(row))) posts.add(row);
                    hasMore = page.hasMore; nextBeforeId = page.next;
                } catch (RuntimeException invalid) { error = INVALID_RESPONSE; }
                finish();
            }
            @Override public void onError(ApiError failure) { if (current(epoch)) { error = failure.message; finish(); } }
            private void finish() { loading = false; loadingMore = false; feedCall = null; changed.run(); }
        });
        if (current(epoch) && (loading || loadingMore)) feedCall = started;
        else if (started != null) started.cancel();
    }

    public void reloadMe() {
        if (!active()) return;
        int epoch = ++profileGeneration;
        if (profileCall != null) profileCall.cancel(); profileError = "";
        final boolean[] finished = {false};
        Cancelable started = source.me(new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) {
                if (!active() || epoch != profileGeneration) return;
                finished[0] = true; me = value == null ? null : value.deepCopy(); profileCall = null; changed.run();
            }
            @Override public void onError(ApiError failure) {
                if (!active() || epoch != profileGeneration) return;
                finished[0] = true; profileError = failure.message; profileCall = null; changed.run();
            }
        });
        if (!finished[0] && active() && epoch == profileGeneration) profileCall = started;
        else if (started != null) started.cancel();
    }

    public void upsert(JsonObject post) {
        if (!active()) return;
        final long postId, author;
        try { postId = id(post); author = authorId(post); } catch (RuntimeException invalid) { return; }
        int index = index(postId);
        // Eligibility in interest/follow feeds belongs to the server. A detail/composer result
        // can update a loaded row, but cannot inject a new unrelated author/topic into this feed.
        if (derived(view) && index < 0) return;
        boolean matches = ("ALL".equals(category) || category.equals(string(post, "category")))
                && (!"SAVED".equals(view) || bool(post, "saved")) && (!"MINE".equals(view) || bool(post, "mine"))
                && !excludedAuthors.contains(author) && !removedPosts.contains(postId);
        if (!matches) { if (index >= 0) { posts.remove(index); changed.run(); } return; }
        if (index >= 0) posts.set(index, post.deepCopy());
        else {
            int insert = 0; while (insert < posts.size() && id(posts.get(insert)) > postId) insert++;
            posts.add(insert, post.deepCopy());
        }
        changed.run();
    }
    public void removePost(long postId) {
        if (!active() || postId <= 0) return;
        removedPosts.add(postId); generation++;
        if (feedCall != null) feedCall.cancel(); feedCall = null; loading = loadingMore = false;
        posts.removeIf(value -> id(value) == postId); changed.run();
    }
    /** A detail 404 can be reversible when the user hid it rather than deleting it. */
    public void restorePost(long postId) { if (active() && postId > 0) removedPosts.remove(postId); }
    public void removeAuthor(long authorId) {
        if (!active()) return;
        if (authorId <= 0) return;
        excludedAuthors.add(authorId); generation++;
        if (feedCall != null) feedCall.cancel(); feedCall = null; loading = loadingMore = false;
        posts.removeIf(post -> authorId(post) == authorId); changed.run();
    }
    /** Call after a successful unblock, then refresh to obtain the now-visible server rows. */
    public void restoreAuthor(long authorId) { if (active() && authorId > 0) excludedAuthors.remove(authorId); }
    /** Refresh after restoring a private entry; retain every other current named-author block. */
    public void replaceBlockedAuthors(Set<Long> authorIds) {
        if (!active()) return;
        excludedAuthors.clear();
        if (authorIds != null) for (Long id : authorIds) if (id != null && id > 0) excludedAuthors.add(id);
    }
    public void dispose() {
        disposed = true; generation++; profileGeneration++;
        if (feedCall != null) feedCall.cancel(); if (profileCall != null) profileCall.cancel();
        feedCall = null; profileCall = null; posts.clear(); me = null; excludedAuthors.clear(); removedPosts.clear();
        loading = loadingMore = hasMore = false; nextBeforeId = null; error = profileError = "";
    }
    private boolean current(int epoch) { return active() && epoch == generation; }
    private boolean active() {
        if (disposed) return false;
        if (session.getAsBoolean()) return true;
        disposed = true;
        generation++; profileGeneration++; if (feedCall != null) feedCall.cancel(); if (profileCall != null) profileCall.cancel();
        feedCall = null; profileCall = null; posts.clear(); me = null; excludedAuthors.clear(); removedPosts.clear();
        loading = loadingMore = hasMore = false; nextBeforeId = null; error = "로그인 상태가 변경되었어요.";
        changed.run();
        return false;
    }
    private int index(long postId) { for (int n = 0; n < posts.size(); n++) if (id(posts.get(n)) == postId) return n; return -1; }
    private static boolean derived(String view) { return "INTERESTS".equals(view) || "FOLLOWING".equals(view); }

    private static Page parse(JsonObject value, Long before) {
        if (value == null || !value.has("posts") || !value.get("posts").isJsonArray()
                || !value.has("hasMore") || !value.getAsJsonPrimitive("hasMore").isBoolean()
                || value.getAsJsonArray("posts").size() > 50) throw new IllegalArgumentException("Invalid feed page");
        List<JsonObject> rows = new ArrayList<>(); long previous = before == null ? Long.MAX_VALUE : before;
        for (JsonElement item : value.getAsJsonArray("posts")) {
            if (!item.isJsonObject()) throw new IllegalArgumentException("Invalid post");
            JsonObject row = item.getAsJsonObject(); long id = id(row);
            authorId(row); // Validate optional author metadata before replacing a visible page.
            if (id >= previous) throw new IllegalArgumentException("Unordered feed page");
            rows.add(row.deepCopy()); previous = id;
        }
        boolean hasMore = value.get("hasMore").getAsBoolean(); Long next = null;
        if (value.has("nextBeforeId") && !value.get("nextBeforeId").isJsonNull()) next = value.get("nextBeforeId").getAsBigDecimal().longValueExact();
        if (hasMore && (rows.isEmpty() || next == null || next <= 0 || next > previous || before != null && next >= before))
            throw new IllegalArgumentException("Invalid feed cursor");
        return new Page(rows, hasMore, hasMore ? next : null);
    }
    private static long id(JsonObject value) { long id = value.get("id").getAsBigDecimal().longValueExact(); if (id <= 0) throw new IllegalArgumentException("Invalid post id"); return id; }
    private static long authorId(JsonObject value) {
        if (!value.has("author") || value.get("author").isJsonNull()) return 0;
        if (!value.get("author").isJsonObject()) throw new IllegalArgumentException("Invalid author metadata");
        JsonObject author = value.getAsJsonObject("author");
        if (author.has("anonymous")) {
            if (!author.get("anonymous").isJsonPrimitive() || !author.getAsJsonPrimitive("anonymous").isBoolean())
                throw new IllegalArgumentException("Invalid author anonymity");
            if (author.get("anonymous").getAsBoolean()) {
                if (!author.has("id") || !author.get("id").isJsonNull())
                    throw new IllegalArgumentException("Anonymous author identity was not masked");
                return 0; // Local sentinel only; never a public profile or blocking identifier.
            }
        }
        if (!author.has("id") || !author.get("id").isJsonPrimitive()
                || !author.getAsJsonPrimitive("id").isNumber())
            throw new IllegalArgumentException("Invalid named author identity");
        return id(author);
    }
    private static String string(JsonObject value, String key) { return value.has(key) && value.get(key).isJsonPrimitive() ? value.get(key).getAsString() : ""; }
    private static boolean bool(JsonObject value, String key) { return value.has(key) && value.get(key).isJsonPrimitive() && value.getAsJsonPrimitive(key).isBoolean() && value.get(key).getAsBoolean(); }
    private static final class Page {
        final List<JsonObject> posts; final boolean hasMore; final Long next;
        Page(List<JsonObject> posts, boolean hasMore, Long next) { this.posts = posts; this.hasMore = hasMore; this.next = next; }
    }
}
