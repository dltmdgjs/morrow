package com.daniel.health.morrow.data;

import static org.junit.Assert.*;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.Test;

/** No Android/runtime/HTTP dependency: exercises stale filtering and private cache lifetime. */
public final class CommunityStateTest {
    @Test public void restoringAHiddenDetailAllowsItsRefreshedPostBackWithoutRestoringOtherDeletedRows() {
        Fake source = new Fake(); CommunityState state = state(source);
        state.removePost(90); state.removePost(80);
        state.restorePost(90); state.refresh();
        source.requests.get(0).callback.onSuccess(page(false, null, anonymousPost(90), anonymousPost(80)));
        assertEquals(List.of(90L), ids(state));
    }
    @Test public void restoringAPrivateEntryKeepsOtherNamedAuthorsExcluded() {
        Fake source = new Fake(); CommunityState state = state(source);
        state.removeAuthor(3); state.removeAuthor(7);
        state.replaceBlockedAuthors(java.util.Set.of(7L));
        JsonObject restored = post(90, "MEAL", false, false);
        JsonObject stillBlocked = post(80, "MEAL", false, false); stillBlocked.getAsJsonObject("author").addProperty("id", 7);
        state.upsert(stillBlocked); state.upsert(restored);
        assertEquals(List.of(90L), ids(state));
        state.refresh(); source.requests.get(0).callback.onSuccess(page(false, null, restored, stillBlocked, anonymousPost(70)));
        assertEquals(List.of(90L, 70L), ids(state));
    }
    @Test public void aFilterChangeCancelsAndIgnoresThePreviousPageAndItsLateError() {
        Fake source = new Fake(); CommunityState state = state(source);
        state.refresh(); Request previous = source.requests.get(0);
        state.setFilter("MEAL", "SAVED"); assertTrue(previous.cancelled);
        previous.callback.onSuccess(page(false, null, post(99, "QUESTION", true, false)));
        previous.callback.onError(new ApiError(503, "fixture", "old failure"));
        assertTrue(state.posts.isEmpty()); assertEquals("", state.error); assertTrue(state.loading);
        Request current = source.requests.get(1); assertEquals("MEAL", current.category); assertEquals("SAVED", current.view);
        current.callback.onSuccess(page(false, null, post(90, "MEAL", false, true)));
        assertEquals(90, state.posts.get(0).get("id").getAsLong()); assertFalse(state.loading);
    }
    @Test public void loadingMoreUsesTheReturnedCursorAndAppendsWithoutReplacingExistingRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(true, 90L, post(100, "MEAL", true, false), post(90, "QUESTION", false, false)));
        state.loadMore(); Request request = source.requests.get(1); assertEquals(Long.valueOf(90), request.before); assertTrue(state.loadingMore);
        state.loadMore(); assertEquals(2, source.requests.size());
        request.callback.onSuccess(page(false, null, post(80, "EXERCISE", false, false)));
        assertEquals(List.of(100L, 90L, 80L), ids(state)); assertFalse(state.hasMore); assertNull(state.nextBeforeId);
        state.loadMore(); assertEquals(2, source.requests.size());
    }
    @Test public void reactionUpdatesReplaceTheSameRowWithoutRefetchOrReorder() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(false, null, post(100, "MEAL", true, false), post(90, "QUESTION", false, false)));
        JsonObject changed = post(90, "QUESTION", false, false); changed.addProperty("cheered", true); changed.addProperty("cheerCount", 2);
        state.upsert(changed); assertEquals(List.of(100L, 90L), ids(state)); assertEquals(1, source.requests.size());
        assertTrue(state.posts.get(1).get("cheered").getAsBoolean()); changed.addProperty("cheerCount", 999);
        assertEquals(2, state.posts.get(1).get("cheerCount").getAsInt());
    }
    @Test public void explicitlyMaskedAuthorsAndLegacyNamedAuthorsCanShareTheSamePage() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        JsonObject anonymous = anonymousPost(60), named = post(50, "MEAL", false, false), legacy = post(40, "QUESTION", false, false);
        named.getAsJsonObject("author").addProperty("anonymous", false);
        source.requests.get(0).callback.onSuccess(page(false, null, anonymous, named, legacy));
        assertEquals(List.of(60L, 50L, 40L), ids(state)); assertEquals("", state.error);
        assertTrue(state.posts.get(0).getAsJsonObject("author").get("id").isJsonNull());
        assertTrue(state.posts.get(0).getAsJsonObject("author").get("anonymous").getAsBoolean());
        assertFalse(state.posts.get(2).getAsJsonObject("author").has("anonymous"));
    }
    @Test public void unmaskedAnonymousAndMalformedNamedAuthorsNeverReplaceAValidVisiblePage() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(false, null, anonymousPost(90)));
        String[] malformed = {
                "{\"anonymous\":true,\"id\":3}", "{\"anonymous\":true,\"id\":0}", "{\"anonymous\":true}",
                "{\"anonymous\":false,\"id\":null}", "{\"anonymous\":false,\"id\":0}",
                "{\"anonymous\":\"true\",\"id\":3}", "{\"anonymous\":null,\"id\":3}",
                "{\"anonymous\":1,\"id\":3}", "{\"id\":null}", "{\"id\":0}", "{\"id\":-1}",
                "{\"id\":1.5}", "{\"id\":\"3\"}", "{\"id\":true}", "{\"id\":{}}", "{}", "\"3\"", "[]"
        };
        for (String author : malformed) {
            state.refresh(); JsonObject row = post(80, "MEAL", false, false);
            row.add("author", JsonParser.parseString(author));
            source.requests.get(source.requests.size() - 1).callback.onSuccess(page(false, null, row));
            assertEquals(author, List.of(90L), ids(state)); assertFalse(author, state.error.isEmpty()); assertFalse(state.loading);
        }
    }
    @Test public void anonymousUpdatesStayInPlaceAndZeroNeverBlocksAllAnonymousParticipants() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        JsonObject first = anonymousPost(90), second = anonymousPost(80), named = post(70, "MEAL", false, false);
        named.getAsJsonObject("author").addProperty("id", 7);
        source.requests.get(0).callback.onSuccess(page(false, null, first, second, named));
        JsonObject changed = anonymousPost(80); changed.addProperty("text", "익명 글 수정"); state.upsert(changed);
        changed.addProperty("text", "호출자가 바꾼 값");
        assertEquals(List.of(90L, 80L, 70L), ids(state));
        assertEquals("익명 글 수정", state.posts.get(1).get("text").getAsString());
        state.refresh(); Request loading = source.requests.get(1); state.removeAuthor(0); state.restoreAuthor(0);
        assertFalse(loading.cancelled); assertTrue(state.loading); assertEquals(List.of(90L, 80L, 70L), ids(state));
        loading.callback.onSuccess(page(false, null, first, second, named));
        state.removeAuthor(7); assertEquals(List.of(90L, 80L), ids(state));
        state.upsert(anonymousPost(85)); assertEquals(List.of(90L, 85L, 80L), ids(state));
    }
    @Test public void malformedAnonymousUpsertsCannotReplaceOrInsertRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(false, null, anonymousPost(90)));
        JsonObject existing = anonymousPost(90); existing.getAsJsonObject("author").addProperty("id", 3); state.upsert(existing);
        JsonObject inserted = post(100, "MEAL", false, false); inserted.getAsJsonObject("author").add("id", JsonNull.INSTANCE); state.upsert(inserted);
        assertEquals(List.of(90L), ids(state)); assertTrue(state.posts.get(0).getAsJsonObject("author").get("id").isJsonNull());
    }
    @Test public void removingBookmarkRemovesTheRowOnlyFromTheSavedView() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("ALL", "SAVED");
        source.requests.get(0).callback.onSuccess(page(false, null, post(50, "MEAL", false, true)));
        state.upsert(post(50, "MEAL", false, false)); assertTrue(state.posts.isEmpty());
        state.setFilter("ALL", "ALL"); source.requests.get(1).callback.onSuccess(page(false, null, post(50, "MEAL", false, true)));
        state.upsert(post(50, "MEAL", false, false)); assertEquals(1, state.posts.size());
    }
    @Test public void categoryAndMineFiltersAlsoApplyToLocalWriteResults() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("MEAL", "MINE");
        source.requests.get(0).callback.onSuccess(page(false, null));
        state.upsert(post(50, "QUESTION", true, true)); state.upsert(post(49, "MEAL", false, true)); assertTrue(state.posts.isEmpty());
        state.upsert(post(48, "MEAL", true, true)); assertEquals(List.of(48L), ids(state));
    }
    @Test public void refreshFailureKeepsVisibleRowsAndAllowsAUserRetry() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(false, null, post(50, "MEAL", false, false)));
        state.refresh(); assertEquals(1, state.posts.size());
        source.requests.get(1).callback.onError(new ApiError(503, "fixture", "잠시 뒤 확인해 주세요."));
        assertEquals(List.of(50L), ids(state)); assertFalse(state.loading); assertEquals("잠시 뒤 확인해 주세요.", state.error);
        state.refresh(); assertEquals("", state.error); assertTrue(state.loading);
    }
    @Test public void malformedOrNonAdvancingPagesNeverReplaceVisibleRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        source.requests.get(0).callback.onSuccess(page(true, 50L, post(50, "MEAL", false, false)));
        state.loadMore(); source.requests.get(1).callback.onSuccess(page(true, 50L, post(50, "QUESTION", false, false)));
        assertEquals(List.of(50L), ids(state)); assertFalse(state.error.isEmpty()); assertFalse(state.loadingMore);
        state.refresh(); source.requests.get(2).callback.onSuccess(page(true, null));
        assertEquals(List.of(50L), ids(state)); assertFalse(state.error.isEmpty());
    }
    @Test public void profileReadsHaveAnIndependentGenerationAndNullableAuthorIsValid() {
        Fake source = new Fake(); CommunityState state = state(source);
        state.reloadMe(); Profile old = source.profiles.get(0); state.reloadMe(); assertTrue(old.cancelled);
        JsonObject oldMe = new JsonObject(); oldMe.addProperty("canModerate", true); old.callback.onSuccess(oldMe); assertNull(state.me);
        JsonObject me = new JsonObject(); me.add("author", JsonNull.INSTANCE); me.addProperty("canModerate", false); me.addProperty("username", "가상 계정 이름");
        source.profiles.get(1).callback.onSuccess(me); assertNotNull(state.me); assertTrue(state.me.get("author").isJsonNull());
        assertEquals("가상 계정 이름", state.me.get("username").getAsString());
        state.refresh(); assertNotNull(state.me);
    }
    @Test public void accountReplacementPurgesVisibleRowsAndLateProfileAndFeedData() {
        Fake source = new Fake(); AtomicInteger changes = new AtomicInteger(); CommunityState state = new CommunityState(source, changes::incrementAndGet);
        state.refresh(); source.requests.get(0).callback.onSuccess(page(false, null, post(50, "MEAL", false, true)));
        state.refresh(); state.reloadMe(); source.valid = false;
        int before = changes.get(); source.requests.get(1).callback.onSuccess(page(false, null, post(49, "MEAL", false, true)));
        source.profiles.get(0).callback.onSuccess(new JsonObject());
        assertTrue(state.posts.isEmpty()); assertNull(state.me); assertFalse(state.loading); assertFalse(state.hasMore);
        assertEquals(before + 1, changes.get());
        source.valid = true; state.refresh(); assertEquals(2, source.requests.size()); // A bound old screen cannot adopt a new login.
    }
    @Test public void disposalCancelsAndPurgesWithoutDeliveringFurtherViewChanges() {
        Fake source = new Fake(); AtomicInteger changes = new AtomicInteger(); CommunityState state = new CommunityState(source, changes::incrementAndGet);
        state.refresh(); state.reloadMe(); int before = changes.get(); state.dispose();
        source.requests.get(0).callback.onSuccess(page(false, null, post(50, "MEAL", false, true)));
        source.profiles.get(0).callback.onSuccess(new JsonObject());
        assertTrue(source.requests.get(0).cancelled); assertTrue(source.profiles.get(0).cancelled);
        assertTrue(state.posts.isEmpty()); assertNull(state.me); assertEquals(before, changes.get());
    }
    @Test public void blockingAnAuthorRemovesOnlyThatAuthorsRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        JsonObject first = post(50, "MEAL", false, false), second = post(40, "MEAL", false, false);
        first.getAsJsonObject("author").addProperty("id", 7); second.getAsJsonObject("author").addProperty("id", 8);
        source.requests.get(0).callback.onSuccess(page(false, null, first, second));
        state.removeAuthor(7); assertEquals(List.of(40L), ids(state)); state.removePost(40); assertTrue(state.posts.isEmpty());
    }
    @Test public void aBlockInvalidatesInFlightReadsAndLateWriteResultsUntilExplicitUnblock() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        JsonObject blockedPost = post(50, "MEAL", false, false); blockedPost.getAsJsonObject("author").addProperty("id", 7);
        Request old = source.requests.get(0); state.removeAuthor(7); assertTrue(old.cancelled);
        old.callback.onSuccess(page(false, null, blockedPost)); state.upsert(blockedPost); assertTrue(state.posts.isEmpty());
        state.refresh(); source.requests.get(1).callback.onSuccess(page(false, null, blockedPost)); assertTrue(state.posts.isEmpty());
        state.restoreAuthor(7); state.refresh(); source.requests.get(2).callback.onSuccess(page(false, null, blockedPost));
        assertEquals(List.of(50L), ids(state));
    }
    @Test public void deletingAPostInvalidatesOldReadsAndPreventsLateReactionResultsResurrectingIt() {
        Fake source = new Fake(); CommunityState state = state(source); state.refresh();
        JsonObject deleted = post(50, "MEAL", true, false);
        source.requests.get(0).callback.onSuccess(page(false, null, deleted)); state.refresh();
        Request old = source.requests.get(1); state.removePost(50); assertTrue(old.cancelled);
        old.callback.onSuccess(page(false, null, deleted)); state.upsert(deleted); assertTrue(state.posts.isEmpty());
        state.refresh(); source.requests.get(2).callback.onSuccess(page(false, null, deleted)); assertTrue(state.posts.isEmpty());
    }
    @Test public void targetedDeepPageUpdateAndBlockPreserveLoadedPagesAndTheNextCursor() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("EXERCISE", "ALL");
        JsonObject[] first = new JsonObject[20], second = new JsonObject[5];
        for (int index = 0; index < first.length; index++) first[index] = post(100 - index, "EXERCISE", false, false);
        first[15].getAsJsonObject("author").addProperty("id", 7);
        for (int index = 0; index < second.length; index++) second[index] = post(80 - index, "EXERCISE", false, false);
        source.requests.get(0).callback.onSuccess(page(true, 81L, first));
        state.loadMore(); source.requests.get(1).callback.onSuccess(page(true, 76L, second));
        List<Long> order = ids(state); assertEquals(25, order.size());
        JsonObject edited = post(77, "EXERCISE", false, true); edited.addProperty("text", "상세 화면에서 수정한 글");
        state.upsert(edited);
        assertEquals(order, ids(state)); assertEquals(25, state.posts.size());
        assertTrue(state.hasMore); assertEquals(Long.valueOf(76), state.nextBeforeId);
        assertEquals("상세 화면에서 수정한 글", state.posts.get(23).get("text").getAsString());
        assertEquals("Targeted detail changes must not refetch the first page", 2, source.requests.size());
        state.removeAuthor(7);
        assertEquals(24, state.posts.size()); assertFalse(ids(state).contains(85L)); assertTrue(ids(state).contains(77L));
        assertEquals("EXERCISE", state.category); assertTrue(state.hasMore); assertEquals(Long.valueOf(76), state.nextBeforeId);
        assertEquals(2, source.requests.size());
    }
    @Test public void retiredInterestFilterIsRejectedAndFollowingRetainsItsSelection() {
        Fake source = new Fake(); CommunityState state = state(source);
        assertThrows(IllegalArgumentException.class, () -> state.setFilter("MEAL", "INTERESTS"));
        assertTrue(source.requests.isEmpty()); assertEquals("ALL", state.category); assertEquals("ALL", state.view);
        state.setFilter("MEAL", "FOLLOWING"); Request meals = source.requests.get(0);
        state.setFilter("EXERCISE", "FOLLOWING"); Request following = source.requests.get(1);
        assertTrue(meals.cancelled); assertEquals("EXERCISE", following.category);
        assertEquals("EXERCISE", state.category); assertEquals("FOLLOWING", state.view);
        meals.callback.onSuccess(page(false, null, post(99, "MEAL", false, false)));
        meals.callback.onError(new ApiError(503, "old", "old category error"));
        assertTrue(state.posts.isEmpty()); assertEquals("", state.error); assertTrue(state.loading);
        following.callback.onSuccess(page(false, null, post(90, "EXERCISE", false, false)));
        assertEquals(List.of(90L), ids(state)); assertFalse(state.loading);
    }
    @Test public void followingAllowsAllFourCategoriesAndRepeatingTheSameChoiceDoesNotReload() {
        Fake source = new Fake(); CommunityState state = state(source);
        String[] categories = {"ALL", "MEAL", "EXERCISE", "QUESTION"};
        for (int index = 0; index < categories.length; index++) {
            String category = categories[index]; state.setFilter(category, "FOLLOWING");
            assertEquals(category, state.category); assertEquals("FOLLOWING", state.view);
            assertEquals(category, source.requests.get(index).category);
            assertNull(source.requests.get(index).before);
            state.setFilter(category, "FOLLOWING"); assertEquals(index + 1, source.requests.size());
        }
    }
    @Test public void changingFollowingCategoryResetsTheCursorAndRejectsOldPageAndErrorCallbacks() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("MEAL", "FOLLOWING");
        source.requests.get(0).callback.onSuccess(page(true, 90L, post(100, "MEAL", false, false), post(90, "MEAL", false, false)));
        state.loadMore(); Request oldPage = source.requests.get(1);
        assertEquals("MEAL", oldPage.category); assertEquals("FOLLOWING", oldPage.view); assertEquals(Long.valueOf(90), oldPage.before);
        state.setFilter("EXERCISE", "FOLLOWING"); assertTrue(oldPage.cancelled);
        assertTrue(state.posts.isEmpty()); assertNull(state.nextBeforeId); assertFalse(state.hasMore);
        Request current = source.requests.get(2); assertEquals("EXERCISE", current.category); assertNull(current.before);
        oldPage.callback.onSuccess(page(false, null, post(80, "MEAL", false, false)));
        oldPage.callback.onError(new ApiError(503, "old", "old category error"));
        assertTrue(state.posts.isEmpty()); assertEquals("", state.error); assertTrue(state.loading);
        current.callback.onSuccess(page(false, null, post(70, "EXERCISE", false, false)));
        assertEquals(List.of(70L), ids(state)); assertFalse(state.loading); assertEquals("EXERCISE", state.category);
    }
    @Test public void followingUpdatesLoadedMatchesButRemovesAChangedCategoryAndNeverInjectsNewRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("EXERCISE", "FOLLOWING");
        source.requests.get(0).callback.onSuccess(page(false, null, post(90, "EXERCISE", false, false)));
        JsonObject reacted = post(90, "EXERCISE", false, true); reacted.addProperty("cheered", true); state.upsert(reacted);
        assertEquals(List.of(90L), ids(state)); assertTrue(state.posts.get(0).get("cheered").getAsBoolean());
        state.upsert(post(100, "EXERCISE", false, false)); assertEquals(List.of(90L), ids(state));
        state.upsert(post(90, "MEAL", false, true)); assertTrue(state.posts.isEmpty());
        assertEquals("EXERCISE", state.category); assertEquals("FOLLOWING", state.view); assertEquals(1, source.requests.size());
    }
    @Test public void derivedFeedPagingPreservesItsSelectionAndUpdatesOnlyAlreadyLoadedRows() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("ALL", "FOLLOWING");
        source.requests.get(0).callback.onSuccess(page(true, 90L, post(100, "MEAL", false, false), post(90, "EXERCISE", false, false)));
        state.loadMore(); Request more = source.requests.get(1); assertEquals("FOLLOWING", more.view); assertEquals(Long.valueOf(90), more.before);
        more.callback.onSuccess(page(false, null, post(80, "QUESTION", false, false)));
        JsonObject reacted = post(90, "EXERCISE", false, true); reacted.addProperty("cheered", true); state.upsert(reacted);
        state.upsert(post(110, "EXERCISE", false, false));
        assertEquals(List.of(100L, 90L, 80L), ids(state)); assertTrue(state.posts.get(1).get("cheered").getAsBoolean());
        assertEquals(2, source.requests.size()); assertFalse(state.hasMore);
    }
    @Test public void returningToTheRecentFeedRestoresItsNormalInsertionAndFilterRules() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("ALL", "FOLLOWING");
        source.requests.get(0).callback.onSuccess(page(false, null)); state.upsert(post(90, "MEAL", true, false)); assertTrue(state.posts.isEmpty());
        state.setFilter("MEAL", "ALL"); source.requests.get(1).callback.onSuccess(page(false, null));
        state.upsert(post(90, "MEAL", true, false)); state.upsert(post(91, "QUESTION", true, false)); assertEquals(List.of(90L), ids(state));
    }
    @Test public void accountReplacementPurgesDerivedPagesAndNeverAdoptsTheNextLogin() {
        Fake source = new Fake(); CommunityState state = state(source); state.setFilter("ALL", "FOLLOWING");
        source.requests.get(0).callback.onSuccess(page(true, 90L, post(90, "EXERCISE", false, false)));
        state.loadMore(); source.valid = false;
        source.requests.get(1).callback.onSuccess(page(false, null, post(80, "MEAL", false, false)));
        assertTrue(state.posts.isEmpty()); assertFalse(state.hasMore); assertNull(state.nextBeforeId);
        source.valid = true; state.setFilter("EXERCISE", "FOLLOWING"); assertEquals(2, source.requests.size());
    }
    private static CommunityState state(Fake source) { return new CommunityState(source, () -> {}); }
    private static List<Long> ids(CommunityState state) { List<Long> ids = new ArrayList<>(); for (JsonObject row : state.posts) ids.add(row.get("id").getAsLong()); return ids; }
    private static JsonObject post(long id, String category, boolean mine, boolean saved) {
        JsonObject row = new JsonObject(); row.addProperty("id", id); row.addProperty("category", category); row.addProperty("mine", mine); row.addProperty("saved", saved);
        JsonObject author = new JsonObject(); author.addProperty("id", 3); author.addProperty("nickname", "가상 사용자"); row.add("author", author); return row;
    }
    private static JsonObject anonymousPost(long id) {
        JsonObject row = post(id, "MEAL", false, false); JsonObject author = row.getAsJsonObject("author");
        author.add("id", JsonNull.INSTANCE); author.addProperty("nickname", "익명"); author.addProperty("anonymous", true); return row;
    }
    private static JsonObject page(boolean more, Long next, JsonObject... posts) {
        JsonObject page = new JsonObject(); JsonArray rows = new JsonArray(); for (JsonObject post : posts) rows.add(post);
        page.add("posts", rows); page.addProperty("hasMore", more); if (next == null) page.add("nextBeforeId", JsonNull.INSTANCE); else page.addProperty("nextBeforeId", next); return page;
    }
    private static class Request implements CommunityState.Cancelable {
        String category, view; Long before; HealthGateway.Callback<JsonObject> callback; boolean cancelled;
        public void cancel() { cancelled = true; }
    }
    private static final class Profile implements CommunityState.Cancelable {
        HealthGateway.Callback<JsonObject> callback; boolean cancelled; public void cancel() { cancelled = true; }
    }
    private static final class Fake implements CommunityState.Source {
        final List<Request> requests = new ArrayList<>(); final List<Profile> profiles = new ArrayList<>(); boolean valid = true;
        public CommunityState.Cancelable feed(String category, String view, Long before, int size, HealthGateway.Callback<JsonObject> callback) {
            Request request = new Request(); request.category = category; request.view = view; request.before = before; request.callback = callback; requests.add(request); return request;
        }
        public CommunityState.Cancelable me(HealthGateway.Callback<JsonObject> callback) { Profile request = new Profile(); request.callback = callback; profiles.add(request); return request; }
        public BooleanSupplier sessionValidity() { return () -> valid; }
    }
}
