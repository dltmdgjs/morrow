package com.daniel.health.morrow.remote;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.ui.CommunityScreen;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Actual community views and HTTP requests with synthetic, memory-only localhost fixtures.
 * Does not read a persisted session, use the application database, call AI, or change GPS.
 * Alias allocation/concurrency are verified separately against the disposable real server. */
@RunWith(AndroidJUnit4.class)
public final class CommunityAnonymousJourneyTest {
    private ActivityScenario<MainActivity> host;
    private MockWebServer server;
    private Fixture fixture;
    private MemoryStore memory;
    private HealthGateway health;
    private CommunityScreen pane;
    private CommunityScreen cachedFeed;

    @Before public void isolateEveryRequestAndSession() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture(); server = new MockWebServer(); server.setDispatcher(fixture); server.start();
        assertEquals("localhost", server.url("/").host());
        memory = new MemoryStore();
        memory.replace(new SessionSnapshot("anonymous-synthetic-session", 17, "synthetic-access", "synthetic-refresh",
                System.currentTimeMillis() + 3_600_000, System.currentTimeMillis() + 7_200_000,
                json("id", 17, "name", "합성 사용자", "profileCompleted", true)));
        health = new HealthGateway(server.url("/").toString(), true, memory, new Handler(Looper.getMainLooper())::post);
    }

    @After public void releaseOnlyThisSyntheticScreen() throws Exception {
        if (host != null) { host.onActivity(activity -> { if (pane != null) pane.release(); if (cachedFeed != null && cachedFeed != pane) cachedFeed.release(); }); host.close(); }
        if (memory != null) memory.clear();
        if (server != null) server.shutdown();
        if (fixture != null) assertEquals("No private account, provider, profile lookup, or unlisted route is allowed", 0, fixture.unexpected.get());
    }

    @Test public void newPostsChooseAnonymityExplicitlyAndEditsCannotPublishAnAnonymousIdentity() {
        launchFeed();
        host.onActivity(activity -> {
            assertNull("The old community heading/settings toolbar is removed", pane.findViewWithTag("community-settings"));
            assertNull("Do not duplicate the community page title", exactText(pane, "커뮤니티"));
            assertNotNull("Writing remains available after removing the toolbar", pane.findViewWithTag("community-compose"));
        });
        onView(tag("community-author-41")).check(matches(withText("공개 사용자")));
        assertAnonymousView("community-anonymous-post-author-31", "익명");

        openComposer("이름으로 쓰는 합성 글");
        assertChecked("community-compose-anonymous", true, false, true);
        publish(); await(() -> fixture.postWrites() == 1 && present("community-post-101"), "Named post should appear after saving");
        JsonObject named = fixture.postWrite(0);
        assertTrue("The new app must explicitly choose named mode", named.has("anonymous"));
        assertFalse(named.get("anonymous").getAsBoolean());
        host.onActivity(activity -> assertEquals("합성 사용자", ((TextView) pane.findViewWithTag("community-post-101")
                .findViewWithTag("community-author-70")).getText().toString()));

        openComposer("익명으로 쓰는 합성 글");
        assertChecked("community-compose-anonymous", true, false, true);
        onView(tag("community-compose-anonymous")).inRoot(isDialog()).perform(click());
        assertChecked("community-compose-anonymous", true, true, true); publish();
        await(() -> fixture.postWrites() == 2 && present("community-anonymous-post-author-102"), "Anonymous post should render with a null identity");
        assertTrue(fixture.postWrite(1).get("anonymous").getAsBoolean());
        assertAnonymousView("community-anonymous-post-author-102", "익명");
        assertEquals(0, fixture.publicProfileReads.get());

        onView(tag("community-post-menu-102")).perform(scrollTo(), click());
        onView(withText("글 수정")).inRoot(isDialog()).perform(click());
        assertChecked("community-compose-anonymous", true, true, false);
        onView(tag("community-compose-text")).inRoot(isDialog()).perform(replaceText("익명을 유지한 수정"), closeSoftKeyboard());
        publish(); await(() -> fixture.postEdits() == 1 && "익명을 유지한 수정".equals(textOf("community-post-text-102")), "Anonymous edit should reconcile on the feed");
        assertFalse("Edit omission preserves identity rather than publishing a new name", fixture.postEdit(0).has("anonymous"));
        await(() -> present("community-anonymous-post-author-102"), "The anonymous card must remain after edit");
        assertAnonymousView("community-anonymous-post-author-102", "익명");
    }

    @Test public void commentsDefaultToNameAndKeepAnExplicitAnonymousChoiceWithinTheThread() {
        launchDetail(31);
        assertChecked("community-comment-anonymous", false, false, true);
        assertAnonymousView("community-anonymous-comment-author-9", "익명1");
        assertAnonymousView("community-anonymous-comment-author-8", "익명2");
        // Aliases are server-provided: their list order must not renumber them in the client.
        onView(tag("community-comment-input")).perform(replaceText("이름 댓글"), closeSoftKeyboard());
        onView(tag("community-comment-send")).perform(click());
        await(() -> fixture.commentWrites() == 1 && present("community-comment-201"), "Named comment should be saved");
        assertFalse(fixture.commentWrite(0).get("anonymous").getAsBoolean());
        assertChecked("community-comment-anonymous", false, false, true);

        onView(tag("community-comment-anonymous")).perform(click());
        sendComment("익명 첫 댓글", 2, 202);
        assertTrue(fixture.commentWrite(1).get("anonymous").getAsBoolean());
        assertChecked("community-comment-anonymous", false, true, true);
        assertAnonymousView("community-anonymous-comment-author-202", "익명1");
        sendComment("익명 이어쓰기", 3, 203);
        assertTrue(fixture.commentWrite(2).get("anonymous").getAsBoolean());
        assertChecked("community-comment-anonymous", false, true, true);
        assertAnonymousView("community-anonymous-comment-author-203", "익명1");
        assertEquals(0, fixture.publicProfileReads.get());
    }

    @Test public void anonymousPostMenuHidesOnlyThatPostAfterConfirmation() {
        launchFeed();
        onView(tag("community-post-menu-31")).perform(scrollTo(), click());
        onView(withText("사용자 차단")).check(doesNotExist());
        onView(withText("이 글 숨기기")).inRoot(isDialog()).perform(click());
        onView(tag("community-modal-cancel")).inRoot(isDialog()).perform(click());
        assertEquals("Cancel must not create any hide relation", 0, fixture.hideWrites.get());
        onView(tag("community-post-menu-31")).perform(scrollTo(), click());
        onView(withText("이 글 숨기기")).inRoot(isDialog()).perform(click());
        onView(tag("community-modal-confirm")).inRoot(isDialog()).perform(click());
        await(() -> fixture.hideWrites.get() == 1 && !present("community-post-31"), "Only the selected anonymous post should disappear");
        assertTrue(present("community-post-32"));
        assertEquals("posts/31/hidden", fixture.lastHideRoute);
        assertTrue(fixture.lastHideBody.get("active").getAsBoolean());
        assertEquals(0, fixture.publicProfileReads.get());
    }

    @Test public void anonymousCommentMenuHidesOnlyItsThreadParticipantWithoutAnAuthorId() {
        launchDetail(31);
        onView(tag("community-comment-menu-8")).perform(scrollTo(), click());
        onView(withText("사용자 차단")).check(doesNotExist());
        onView(withText("이 글의 익명2 숨기기")).inRoot(isDialog()).perform(click());
        onView(tag("community-modal-confirm")).inRoot(isDialog()).perform(click());
        await(() -> fixture.hideWrites.get() == 1 && !present("community-comment-8"), "The selected thread alias should disappear");
        assertAnonymousView("community-anonymous-comment-author-9", "익명1");
        assertEquals("comments/8/anonymous-hidden", fixture.lastHideRoute);
        assertTrue(fixture.lastHideBody.get("active").getAsBoolean());
        assertEquals(0, fixture.publicProfileReads.get());
    }

    @Test public void restoringAPostHiddenFromFullDetailReusesTheSameFeedAndPrivateHandle() {
        launchFeed();
        CommunityScreen originalFeed = pane;
        cachedFeed = originalFeed;
        AtomicReference<CommunityScreen> opened = new AtomicReference<>();
        AtomicBoolean changed = new AtomicBoolean();
        host.onActivity(activity -> originalFeed.setPostOpener(postId -> {
            originalFeed.onVisible(false);
            CommunityScreen detail = CommunityScreen.postDetail(activity, health, () -> fail("No photo picker"),
                    () -> fail("No logout"), () -> changed.set(true), () -> {}, postId, () -> {
                        CommunityScreen previous = opened.getAndSet(null);
                        if (previous != null) { previous.onVisible(false); previous.release(); }
                        pane = originalFeed; activity.setContentView(originalFeed); originalFeed.onVisible(true);
                        // Match LiveActivity's detail-result reconciliation, including hidden 404.
                        if (changed.getAndSet(false)) originalFeed.refreshPost(postId);
                    });
            opened.set(detail); pane = detail; activity.setContentView(detail); detail.onVisible(true);
        }));
        onView(tag("community-post-text-31")).perform(scrollTo(), click());
        await(() -> present("community-post-detail") && present("community-comment-9"), "The full detail should load before hiding");
        onView(tag("community-post-menu-31")).perform(scrollTo(), click());
        onView(withText("이 글 숨기기")).inRoot(isDialog()).perform(click());
        onView(tag("community-modal-confirm")).inRoot(isDialog()).perform(click());
        await(() -> pane == originalFeed && fixture.hiddenDetailReads.get() > 0 && !present("community-post-31"),
                "Returning from hidden detail must reconcile its 404 on the cached feed");
        host.onActivity(activity -> {
            assertSame("Restoration must exercise the original feed, not a new screen", originalFeed, pane);
            pane.openManagement();
        });
        onView(withText("숨김·차단 관리")).inRoot(isDialog()).perform(click());
        await(() -> fixture.hiddenReads.get() > 0 && dialogHasText("숨긴 익명 게시글"), "Private hide-management entries should load");
        onView(withText("해제")).inRoot(isDialog()).perform(click());
        onView(tag("community-modal-confirm")).inRoot(isDialog()).perform(click());
        await(() -> fixture.unhideWrites.get() == 1 && present("community-post-31"),
                "A restored post must survive the old 404 tombstone on the same feed");
        assertEquals("hidden/801", fixture.lastUnhideRoute);
        assertEquals("The restore path contains only the viewer-owned relation handle", 0, fixture.publicProfileReads.get());
        assertAnonymousView("community-anonymous-post-author-31", "익명");
    }

    private void launchFeed() {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            pane = new CommunityScreen(activity, health, () -> fail("No private photo picker in this fixture"),
                    () -> fail("Synthetic session must remain valid"), () -> {}, () -> {});
            activity.setContentView(pane); pane.onVisible(true);
        });
        await(() -> present("community-post-31") && present("community-author-41"), "Local synthetic feed should load");
    }
    private void launchDetail(long postId) {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            pane = CommunityScreen.postDetail(activity, health, () -> fail("No photo picker"),
                    () -> fail("No logout"), () -> {}, () -> {}, postId, () -> {});
            activity.setContentView(pane); pane.onVisible(true);
        });
        await(() -> present("community-comment-input") && present("community-comment-9"), "Local synthetic detail should load");
    }
    private void openComposer(String text) {
        onView(tag("community-compose")).perform(click());
        onView(tag("community-compose-text")).inRoot(isDialog()).perform(replaceText(text), closeSoftKeyboard());
    }
    private void publish() { onView(tag("community-publish")).inRoot(isDialog()).perform(click()); }
    private void sendComment(String text, int count, long id) {
        onView(tag("community-comment-input")).perform(replaceText(text), closeSoftKeyboard());
        onView(tag("community-comment-send")).perform(click());
        await(() -> fixture.commentWrites() == count && present("community-comment-" + id), "Comment should reconcile from its server response");
    }
    private void assertAnonymousView(String tag, String alias) {
        host.onActivity(activity -> {
            TextView view = pane.findViewWithTag(tag); assertNotNull(tag, view);
            assertEquals(alias, view.getText().toString());
            assertFalse("Anonymous identity has no profile action", view.isClickable());
            assertFalse("Anonymous identity has no follow action", view.isFocusable());
        });
    }
    private static void assertChecked(String tag, boolean dialog, boolean checked, boolean enabled) {
        androidx.test.espresso.ViewInteraction interaction = onView(tag(tag));
        if (dialog) interaction = interaction.inRoot(isDialog());
        interaction.check((view, failure) -> {
            if (failure != null) throw failure;
            assertEquals("Checkbox selection", checked, view.isSelected());
            assertEquals("Checkbox editability", enabled, view.isEnabled());
            android.view.accessibility.AccessibilityNodeInfo node = view.createAccessibilityNodeInfo();
            try { assertTrue("Anonymity must be an accessible checkbox", node.isCheckable()); assertEquals(checked, node.isChecked()); }
            finally { node.recycle(); }
        });
    }
    private boolean present(String tag) {
        AtomicReference<Boolean> found = new AtomicReference<>(false);
        host.onActivity(activity -> found.set(pane != null && pane.findViewWithTag(tag) != null)); return found.get();
    }
    private String textOf(String tag) {
        AtomicReference<String> text = new AtomicReference<>("");
        host.onActivity(activity -> {
            View view = pane.findViewWithTag(tag); if (view instanceof TextView) text.set(((TextView) view).getText().toString());
        }); return text.get();
    }
    private static View exactText(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            View match = exactText(((ViewGroup) root).getChildAt(i), text); if (match != null) return match;
        }
        return null;
    }
    private static Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private static boolean dialogHasText(String value) {
        try { onView(withText(value)).inRoot(isDialog()).check(matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed())); return true; }
        catch (RuntimeException | AssertionError pending) { return false; }
    }
    private static void await(BooleanSupplier condition, String message) {
        long end = SystemClock.uptimeMillis() + 8_000;
        while (SystemClock.uptimeMillis() < end) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            if (condition.getAsBoolean()) return; SystemClock.sleep(35);
        }
        throw new AssertionError(message);
    }

    private static final class Fixture extends Dispatcher {
        final AtomicInteger unexpected = new AtomicInteger(), publicProfileReads = new AtomicInteger(), hideWrites = new AtomicInteger(),
                hiddenDetailReads = new AtomicInteger(), hiddenReads = new AtomicInteger(), unhideWrites = new AtomicInteger();
        final Map<Long, JsonObject> posts = new LinkedHashMap<>(), comments = new LinkedHashMap<>();
        final List<JsonObject> creates = new ArrayList<>(), edits = new ArrayList<>(), replies = new ArrayList<>();
        volatile String lastHideRoute;
        volatile String lastUnhideRoute;
        volatile JsonObject lastHideBody;
        boolean postHidden, commentHidden;
        Fixture() {
            posts.put(32L, post(32, "공개 이름이 있는 합성 글", false, false));
            posts.put(31L, post(31, "익명 질문 합성 글", true, false));
            comments.put(9L, comment(9, "나중에 보이는 댓글", true, false, "익명1"));
            comments.put(8L, comment(8, "다른 익명 참여자", true, false, "익명2"));
        }
        @Override public synchronized MockResponse dispatch(RecordedRequest request) {
            String path = request.getRequestUrl().encodedPath(), method = request.getMethod();
            if (!"Bearer synthetic-access".equals(request.getHeader("Authorization")) || !path.startsWith("/api/members/17/community/"))
                return unexpected();
            String route = path.substring("/api/members/17/community/".length());
            if (route.startsWith("authors/")) { publicProfileReads.incrementAndGet(); return unexpected(); }
            if ("GET".equals(method) && "me".equals(route)) return ok(json("author", author(false, true, ""), "canModerate", false));
            if ("GET".equals(method) && "blocks".equals(route)) return ok(json("authors", new JsonArray()));
            if ("GET".equals(method) && "hidden".equals(route)) {
                hiddenReads.incrementAndGet(); JsonArray entries = new JsonArray();
                if (postHidden) entries.add(json("id", 801, "kind", "POST", "postId", 31, "label", "숨긴 익명 게시글"));
                return ok(json("entries", entries));
            }
            if ("DELETE".equals(method) && "hidden/801".equals(route)) {
                lastUnhideRoute = route; postHidden = false; unhideWrites.incrementAndGet();
                return new MockResponse().setResponseCode(204);
            }
            if ("GET".equals(method) && "posts".equals(route)) {
                JsonArray values = new JsonArray(); List<JsonObject> all = new ArrayList<>(posts.values());
                all.sort((a, b) -> Long.compare(b.get("id").getAsLong(), a.get("id").getAsLong()));
                for (JsonObject post : all) if (!postHidden || post.get("id").getAsLong() != 31) values.add(post.deepCopy());
                return ok(json("posts", values, "hasMore", false, "nextBeforeId", null));
            }
            if ("PUT".equals(method) && ("posts/31/hidden".equals(route) || "comments/8/anonymous-hidden".equals(route))) {
                lastHideRoute = route; lastHideBody = body(request).deepCopy();
                if (route.startsWith("posts/")) postHidden = lastHideBody.get("active").getAsBoolean();
                else commentHidden = lastHideBody.get("active").getAsBoolean();
                // PUT echoes ActiveRequest (HTTP 200); only DELETE /hidden/{id} is empty 204.
                hideWrites.incrementAndGet(); return ok(json("active", lastHideBody.get("active").getAsBoolean()));
            }
            if ("POST".equals(method) && "posts".equals(route)) {
                JsonObject body = body(request); creates.add(body.deepCopy()); long id = 100 + creates.size();
                JsonObject value = post(id, body.get("text").getAsString(), body.get("anonymous").getAsBoolean(), true);
                posts.put(id, value); return ok(value).setResponseCode(201);
            }
            if (route.matches("posts/[0-9]+")) {
                long id = Long.parseLong(route.substring("posts/".length())); JsonObject value = posts.get(id);
                if ("GET".equals(method) && id == 31 && postHidden) {
                    hiddenDetailReads.incrementAndGet(); return new MockResponse().setResponseCode(404);
                }
                if (value == null) return new MockResponse().setResponseCode(404);
                if ("PATCH".equals(method)) { JsonObject body = body(request); edits.add(body.deepCopy()); value.addProperty("text", body.get("text").getAsString()); }
                if ("GET".equals(method) || "PATCH".equals(method)) return ok(value);
            }
            if ("posts/31/comments".equals(route)) {
                if ("POST".equals(method)) {
                    JsonObject body = body(request); replies.add(body.deepCopy()); long id = 200 + replies.size();
                    JsonObject value = comment(id, body.get("text").getAsString(), body.get("anonymous").getAsBoolean(), true, "익명1");
                    comments.put(id, value); return ok(value).setResponseCode(201);
                }
                if ("GET".equals(method)) {
                    JsonArray values = new JsonArray(); List<JsonObject> all = new ArrayList<>(comments.values());
                    all.sort((a, b) -> Long.compare(b.get("id").getAsLong(), a.get("id").getAsLong()));
                    for (JsonObject comment : all) if (!commentHidden || comment.get("id").getAsLong() != 8) values.add(comment.deepCopy());
                    return ok(json("comments", values, "hasMore", false, "nextBeforeId", null));
                }
            }
            return unexpected();
        }
        synchronized int postWrites() { return creates.size(); }
        synchronized int postEdits() { return edits.size(); }
        synchronized int commentWrites() { return replies.size(); }
        synchronized JsonObject postWrite(int index) { return creates.get(index).deepCopy(); }
        synchronized JsonObject postEdit(int index) { return edits.get(index).deepCopy(); }
        synchronized JsonObject commentWrite(int index) { return replies.get(index).deepCopy(); }
        private MockResponse unexpected() { unexpected.incrementAndGet(); return new MockResponse().setResponseCode(500); }
        private static JsonObject post(long id, String text, boolean anonymous, boolean mine) {
            return json("id", id, "category", "QUESTION", "text", text, "author", author(anonymous, mine, "익명"),
                    "createdAt", "2026-10-26T00:00:00Z", "updatedAt", "2026-10-26T00:00:00Z", "mine", mine,
                    "imageAvailable", false, "cheered", false, "saved", false, "cheerCount", 0, "commentCount", 0,
                    "record", null, "records", new JsonArray(), "group", null);
        }
        private static JsonObject comment(long id, String text, boolean anonymous, boolean mine, String alias) {
            return json("id", id, "text", text, "author", author(anonymous, mine, alias), "mine", mine, "createdAt", "2026-10-26T00:00:00Z");
        }
        private static JsonObject author(boolean anonymous, boolean mine, String alias) {
            return json("id", anonymous ? null : mine ? 70 : 41, "nickname", anonymous ? alias : mine ? "합성 사용자" : "공개 사용자", "anonymous", anonymous);
        }
        private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
        private static MockResponse ok(JsonObject value) { return new MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(value.toString()); }
    }
    private static JsonObject json(Object... fields) {
        JsonObject value = new JsonObject();
        for (int i = 0; i < fields.length; i += 2) {
            String key = (String) fields[i]; Object item = fields[i + 1];
            if (item == null) value.add(key, JsonNull.INSTANCE);
            else if (item instanceof com.google.gson.JsonElement) value.add(key, (com.google.gson.JsonElement) item);
            else if (item instanceof Boolean) value.addProperty(key, (Boolean) item);
            else if (item instanceof Number) value.addProperty(key, (Number) item);
            else value.addProperty(key, item.toString());
        }
        return value;
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (value == null || !value.sameTokens(expected)) return false; value = next; return true; }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameSession(expected)) return false; value = null; return true; }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
    }
}
