package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.MainActivity;
import com.daniel.health.morrow.ui.CommunityScreen;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Actual community UI with synthetic identities and a strict localhost route allowlist.
 * No persisted account, private photo, health-record write, Google request, or external AI is used. */
@RunWith(AndroidJUnit4.class)
public final class CommunityExperienceJourneyTest {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private Context context;
    private ActivityScenario<MainActivity> host;
    private MainActivity owner;
    private MockWebServer server;
    private Fixture fixture;
    private MemoryStore sessions;
    private HealthGateway health;
    private CommunityScreen pane;
    private final List<CommunityScreen> screens = new ArrayList<>();
    private final AtomicInteger backs = new AtomicInteger();
    private final AtomicReference<LocalDate> openedRecordDate = new AtomicReference<>();

    @Before public void isolateEveryAccountRouteAndView() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture(); server = new MockWebServer(); server.setDispatcher(fixture); server.start();
        assertEquals("localhost", server.url("/").host());
        sessions = new MemoryStore();
        sessions.replace(new SessionSnapshot("community-experience-synthetic", 17,
                "synthetic-access", "synthetic-refresh", System.currentTimeMillis() + 3_600_000,
                System.currentTimeMillis() + 7_200_000, obj("{id:17,name:'합성 사용자',profileCompleted:true}")));
        health = new HealthGateway(server.url("/").toString(), true, sessions, new Handler(Looper.getMainLooper())::post);
    }

    @After public void releaseOnlyTheSyntheticFixture() throws Exception {
        if (fixture != null) { fixture.releaseGroupRead.countDown(); fixture.releaseGroupClose.countDown(); }
        if (host != null) {
            host.onActivity(activity -> { for (CommunityScreen screen : screens) screen.release(); });
            host.close();
        }
        if (sessions != null) sessions.clear();
        if (server != null) server.shutdown();
        if (fixture != null) {
            assertEquals("No unlisted route, external provider, or real account is allowed", 0, fixture.unexpected.get());
            assertEquals("UI verification must not create, edit, or delete a health record", 0, fixture.healthWrites.get());
            assertEquals("No public post may be created by these read/compose checks", 0, fixture.postWrites.get());
        }
    }

    @Test public void feedFailureIsNotAnEmptyFeedAndEmptySavedOffersTheWholeFeed() throws Exception {
        fixture.failFeed = true; launchFeed(false);
        await(() -> has("community-feed-error"), "The failed feed should offer a retry");
        assertFalse("A failed read is not a confirmed empty list", has("community-feed-empty"));
        assertFalse(text().contains("아직 게시글이 없어요"));
        fixture.failFeed = false; main(() -> pane.refresh());
        await(() -> has("community-post-301"), "Explicit retry should restore the feed");
        selectFeed("SAVED"); await(() -> has("community-feed-empty-all"), "Saved empty state should lead back to discovery");
        assertFalse("Writing a new post cannot fill a saved-post collection", text().contains("첫 글을 나눠보세요"));
        tap("community-feed-empty-all");
        await(() -> has("community-post-301") && "전체 글".equals(label("community-view-label")), "The empty-state action restores ALL");
        shot("01-feed-compact");
    }

    @Test public void tenSharedExercisesAreCompactInTheFeedAndCompleteInTheDetail() {
        launchFeed(true);
        assertTrue(has("community-exercise-301-0")); assertTrue(has("community-exercise-301-1"));
        assertFalse("A long workout must not expand ten rows in the feed", has("community-exercise-301-2"));
        assertTrue(has("community-preview-more-301"));
        tap("community-preview-more-301");
        await(() -> has("community-post-detail") && has("community-exercise-301-9"), "The existing detail still contains every shared exercise");
        for (int i = 0; i < 10; i++) assertTrue("Shared row " + i, has("community-exercise-301-" + i));
        assertEquals(0, fixture.postWrites.get());
    }

    @Test public void aFailedPhotoCanRetryAndThenOpenThePostUsingItsOriginalAction() {
        fixture.photoAvailable = true; fixture.failImage = true; launchFeed(true);
        await(() -> has("community-image-error-301") && has("community-image-retry-301"), "Photo failures should be visibly retryable");
        main(() -> assertFalse("A failed image needs a visible explanation, not only an accessibility description",
                text(required(pane, "community-image-error-301")).trim().isEmpty()));
        fixture.failImage = false; tap("community-image-retry-301");
        await(() -> fixture.imageReads.get() >= 2 && photoDrawn(301), "The same synthetic JPEG should load on explicit retry");
        main(() -> {
            ImageView image = photo(pane, 301); assertNotNull("The recovered post photo", image);
            assertTrue("Successful retry must restore the post-opening action", image.performClick());
        });
        await(() -> has("community-post-detail") && has("community-comment-input"), "The recovered photo should open the actual post detail");
        assertEquals(0, fixture.postWrites.get());
    }

    @Test public void changingComposerCategoryKeepsItsOwnSelectedRecordsAndDisclosureChoices() {
        launchFeed(true); tap("community-compose");
        editDialog("community-compose-text", "분류를 바꾸어도 선택을 보존하는 검사");
        tapDialog("community-compose-record"); awaitDialogTag("community-source-food-100");
        tapDialog("community-source-food-100"); tapDialog("community-source-selection-done");
        awaitDialogTag("community-preview-record-0");
        tapDialog("community-share-nutrition");
        assertTrue(dialogText("community-public-preview").contains("100 g"));
        segmentDialog("community-compose-category", 1);
        tapDialog("community-compose-record"); awaitDialogTag("community-source-exercise-200");
        tapDialog("community-source-exercise-200"); tapDialog("community-source-selection-done");
        tapDialog("community-share-duration");
        assertTrue(dialogText("community-public-preview").contains("10분"));
        segmentDialog("community-compose-category", 2);
        assertFalse(dialogHas("community-public-preview"));
        segmentDialog("community-compose-category", 0);
        assertTrue(dialogText("community-public-preview").contains("합성 밥"));
        assertTrue(dialogText("community-public-preview").contains("100 g"));
        segmentDialog("community-compose-category", 1);
        assertTrue(dialogText("community-public-preview").contains("걷기"));
        assertTrue(dialogText("community-public-preview").contains("10분"));
        assertTrue("The actual public name should be shown before publication", dialogText("community-compose-display-name").contains("합성 사용자"));
    }

    @Test public void pickerDistinguishesSameNamesAndCanRemoveASelectionFromAnotherDate() {
        launchFeed(true); tap("community-compose"); tapDialog("community-compose-record");
        awaitDialogTag("community-source-info-100");
        assertTrue(dialogText("community-source-info-100").contains("100"));
        assertTrue(dialogText("community-source-info-101").contains("200"));
        assertNotEquals(dialogText("community-source-info-100"), dialogText("community-source-info-101"));
        tapDialog("community-source-selection-done"); segmentDialog("community-compose-category", 1);
        tapDialog("community-compose-record"); awaitDialogTag("community-source-info-200");
        assertTrue(dialogText("community-source-info-200").contains("10"));
        assertTrue(dialogText("community-source-info-201").contains("30"));
        tapDialog("community-source-exercise-200"); tapDialog("community-source-date");
        LocalDate today = fixture.today, previous = today.minusDays(1);
        if (!YearMonth.from(today).equals(YearMonth.from(previous))) tapDialog("record-calendar-month-previous");
        tapDialog("record-calendar-day-" + previous); tapDialog("record-calendar-confirm");
        awaitDialogTag("community-source-exercise-300");
        assertTrue("A selection hidden by the date filter must remain identifiable", dialogHas("community-source-selected-remove-200"));
        tapDialog("community-source-selected-remove-200");
        assertFalse(dialogHas("community-source-selected-remove-200"));
        tapDialog("community-source-exercise-300"); tapDialog("community-source-selection-done");
        assertTrue(dialogText("community-public-preview").contains("걷기"));
        assertEquals("Only the food day, today's exercise day, and previous exercise day are read", 3, fixture.dailyReads.get());
    }

    @Test public void detailReadFailureStaysOnTheDetailAndRetryDoesNotNavigateBack() {
        fixture.failDetail = true; launchDetail(301);
        await(() -> has("community-detail-error") && has("community-detail-retry"), "A failed detail should remain retryable");
        assertEquals(0, backs.get()); assertTrue(has("community-post-detail"));
        fixture.failDetail = false; tap("community-detail-retry");
        await(() -> has("community-post-301") && has("community-comment-input"), "Retry should load the same detail");
        assertFalse(has("community-detail-error")); assertEquals(0, backs.get());
    }

    @Test public void aLoadedDetailKeepsContentFor503ButHidesPostPhotoAndCommentsAfter404() {
        fixture.photoAvailable = true; launchDetail(301);
        await(() -> has("community-post-301") && has("community-comment-903") && photoDrawn(301), "The synthetic post, photo, and comments should load first");
        main(() -> ((EditText) required(pane, "community-comment-input")).setText("전송하지 않을 합성 초안"));
        fixture.failDetail = true; main(() -> pane.refresh());
        await(() -> has("community-detail-error") && has("community-detail-retry"), "A temporary failure should offer a retry");
        assertTrue("A 503 must not pretend that a previously loaded post disappeared", has("community-post-301"));
        assertTrue(has("community-comment-903"));
        fixture.failDetail = false; fixture.missingDetail = true; main(() -> pane.refresh());
        await(() -> has("community-detail-error") && text().contains("이 게시글을 볼 수 없어요"), "A fresh 404 should replace the previously visible content");
        assertFalse(has("community-post-301")); assertFalse(has("community-comment-903")); assertFalse(photoDrawn(301));
        main(() -> {
            View input = required(pane, "community-comment-input"), send = required(pane, "community-comment-send");
            assertFalse(input.isShown()); assertFalse(input.isEnabled());
            assertFalse(send.isShown()); assertFalse(send.isEnabled());
            send.performClick(); // A stale/programmatic event must also fail closed after availability changed.
        });
        assertEquals("An unavailable post must never receive the old composer draft", 0, fixture.commentWrites.get());
        assertEquals(0, backs.get());
    }

    @Test public void sendingACommentPreservesLoadedPagesAndRevealsTheNewComment() {
        launchDetail(301); await(() -> has("community-comment-903"), "First comment page");
        tapText("이전 댓글 더 보기"); await(() -> has("community-comment-900"), "Older comments should load");
        int reads = fixture.commentReads.get();
        main(() -> ((EditText) required(pane, "community-comment-input")).setText("새 합성 댓글"));
        tap("community-comment-send");
        await(() -> has("community-comment-904") && fixture.commentWrites.get() == 1, "The saved reply should be inserted");
        for (long id : new long[]{900, 901, 902, 903}) assertTrue("Already loaded comment " + id + " must remain", has("community-comment-" + id));
        assertEquals("Posting must not throw away the loaded pages and reread the first page", reads, fixture.commentReads.get());
        await(() -> visible("community-comment-904"), "The new reply should be visible without manual scrolling");
        assertEquals("", label("community-comment-input"));
    }

    @Test public void successfulParticipationUsesItsResponseEvenIfTheNextReadFails() throws Exception {
        fixture.failChallengeAfterWrite = true; launchFeed(true); section(1);
        await(() -> has("community-challenge-join-ACTIVE_THREE_DAYS"), "Initial unjoined challenge");
        tap("community-challenge-join-ACTIVE_THREE_DAYS");
        await(() -> fixture.challengeWrites.get() == 1 && has("community-challenge-status-ACTIVE_THREE_DAYS"), "The PUT response should immediately show joined state");
        assertFalse(has("community-challenge-join-ACTIVE_THREE_DAYS"));
        assertEquals("A successful PUT already supplies the authoritative full state", 1, fixture.challengeReads.get());
        main(() -> pane.refresh());
        await(() -> text().contains("다시 불러오기"), "A later failed refresh should show an error without undoing participation");
        assertTrue(has("community-challenge-status-ACTIVE_THREE_DAYS"));
        assertTrue(has("community-challenge-progress-ACTIVE_THREE_DAYS"));
        shot("02-challenges-joined-after-read-failure");
    }

    @Test public void completedChallengeSeparatesStatusCancellationAndTheRecordAction() {
        fixture.joined = true; fixture.completed = true; launchFeed(true); section(1);
        await(() -> has("community-challenge-status-ACTIVE_THREE_DAYS"), "Completed challenge should have a status badge");
        assertEquals("3 / 3일", label("community-challenge-progress-ACTIVE_THREE_DAYS"));
        main(() -> assertFalse("The completion badge is not a disguised leave action", required(pane, "community-challenge-status-ACTIVE_THREE_DAYS").isClickable()));
        assertTrue(has("community-challenge-cancel-ACTIVE_THREE_DAYS"));
        tap("community-challenge-records-ACTIVE_THREE_DAYS");
        assertEquals("The record action opens the displayed server week, not an unrelated date", fixture.monday, openedRecordDate.get());
        tap("community-challenge-cancel-ACTIVE_THREE_DAYS");
        tapDialogText("유지하기");
        assertEquals("Keeping participation must not send a leave request", 0, fixture.challengeWrites.get());
        assertTrue(has("community-challenge-status-ACTIVE_THREE_DAYS"));
    }

    @Test public void returningToGroupsPreservesTheOpenGroupLoadedPagesAndScroll() throws Exception {
        launchFeed(true); section(2); await(() -> has("community-group-51"), "Group list");
        tap("community-group-51"); await(() -> has("community-post-220"), "Open group posts");
        loadMoreGroupPosts();
        int reads = fixture.groupPostReads.get(); int y = scrollSocialTo(420);
        assertTrue(y > 0); section(1); await(() -> has("community-challenge-ACTIVE_THREE_DAYS"), "Visit challenges");
        section(2); await(() -> has("community-group-detail") && has("community-post-217"), "The original group and loaded pages should return");
        await(() -> socialScrollY() == y, "The group list must restore its scroll anchor");
        assertEquals("Returning to the tab must not discard pages and request page one", reads, fixture.groupPostReads.get());
        assertTrue(has("community-group-header"));
        shot("03-group-context-restored");
    }

    @Test public void longGroupDescriptionsStayCompactAndAClosedOwnerCannotOpenEdit() {
        fixture.ownedGroup = true; fixture.closed = true; launchFeed(true); section(2);
        await(() -> has("community-group-description-51"), "Group description preview");
        main(() -> assertEquals("List descriptions should not occupy the whole page", 2,
                ((TextView) required(pane, "community-group-description-51")).getMaxLines()));
        tap("community-group-51"); await(() -> text().contains("종료된 모임"), "Closed group detail");
        assertFalse(has("community-group-compose")); assertFalse(has("community-group-membership"));
        if (has("community-group-manage")) {
            tap("community-group-manage"); assertFalse(dialogHas("community-group-info-edit"));
        }
        assertEquals(0, fixture.groupEdits.get());
    }

    @Test public void emptyMyGroupsReturnsToAllAndDismissedCreateDraftRetainsItsInputs() {
        launchFeed(true); section(2); await(() -> has("community-group-51"), "All groups");
        segment("community-groups-filter", 1);
        await(() -> has("community-groups-empty-all"), "An empty membership list should offer discovery");
        tap("community-groups-empty-all"); await(() -> has("community-group-51"), "Return to all groups");
        tap("community-group-create");
        editDialog("community-group-name", "다시 여는 합성 모임");
        editDialog("community-group-description", "작성 중인 소개를 그대로 보관합니다.");
        tapDialog("community-group-topic-STRENGTH");
        tapDialog("community-social-close"); tap("community-group-create");
        assertEquals("다시 여는 합성 모임", dialogText("community-group-name"));
        assertEquals("작성 중인 소개를 그대로 보관합니다.", dialogText("community-group-description"));
        checkDialog("community-group-topic-STRENGTH", view -> assertTrue(view.isSelected()));
        checkDialog("community-group-topic-STRENGTH", view -> {
            ViewGroup row = (ViewGroup) view.getParent();
            assertEquals("Compact topic choices use a horizontal row", android.widget.LinearLayout.HORIZONTAL,
                    ((android.widget.LinearLayout) row).getOrientation());
            assertTrue("A row should contain several choices rather than one full-width option", row.getChildCount() >= 2);
        });
        assertEquals(0, fixture.groupCreates.get());
    }

    @Test public void editingGroupInfoDoesNotClearPostsPagesOrTheScrollAnchor() {
        fixture.ownedGroup = true; launchFeed(true); section(2); await(() -> has("community-group-51"), "Owned group list");
        tap("community-group-51"); await(() -> has("community-post-220"), "Group posts"); loadMoreGroupPosts();
        int reads = fixture.groupPostReads.get(); int y = scrollSocialTo(420);
        tap("community-group-manage"); tapDialog("community-group-info-edit");
        editDialog("community-group-name", "수정한 합성 모임"); tapDialog("community-group-save");
        await(() -> fixture.groupEdits.get() == 1 && text().contains("수정한 합성 모임"), "The info update should reconcile in place");
        assertTrue(has("community-post-220")); assertTrue(has("community-post-217"));
        await(() -> socialScrollY() == y, "An information edit should preserve the post scroll anchor");
        assertEquals("Editing group metadata must not reload the posts from page one", reads, fixture.groupPostReads.get());
    }

    @Test public void switchingTabsDuringAGroupRefreshDoesNotLoseThePaginationCursor() throws Exception {
        launchFeed(true); section(2); await(() -> has("community-group-51"), "Groups load");
        tap("community-group-51"); await(() -> has("community-post-220"), "Initial group page");
        fixture.delayNextGroupRead.set(true); main(() -> pane.refresh());
        assertTrue("The synthetic refresh must reach its controlled network boundary", fixture.delayedGroupRead.await(5, TimeUnit.SECONDS));
        section(1); await(() -> has("community-challenge-ACTIVE_THREE_DAYS"), "Visit challenges while the group refresh is pending");
        section(2); fixture.releaseGroupRead.countDown();
        await(() -> has("community-group-detail") && has("community-post-220"), "The original group returns");
        await(() -> fixture.groupReads.get() >= 3 || has("community-social-more") || has("community-post-217"), "Cancelled full refresh must refetch or retain the usable cursor");
        loadMoreGroupPosts(); assertTrue(has("community-post-217"));
        assertFalse("The interrupted request must not turn loaded posts into an empty state", text().contains("아직 글이 없어요"));
    }

    @Test public void closingOneGroupDoesNotDisableOrMislabelAnotherOpenedGroup() throws Exception {
        fixture.ownedGroup = true; fixture.includeSecondGroup = true; fixture.delayGroupClose = true;
        launchFeed(true); section(2); await(() -> has("community-group-52"), "Two synthetic groups load");
        tap("community-group-51"); await(() -> has("community-group-manage"), "Open the first owned group");
        tap("community-group-manage"); tapDialog("community-group-close"); tapDialogText("종료");
        assertTrue("The first close request should remain controlled and in flight", fixture.delayedGroupClose.await(5, TimeUnit.SECONDS));
        tap("community-group-back"); await(() -> has("community-group-52"), "Return to the unchanged group list");
        tap("community-group-52"); await(() -> has("community-group-compose"), "The second group stays open");
        assertFalse("Closing another group must not label this group as closing", text().contains("모임을 종료하고 있어요"));
        main(() -> { assertTrue(required(pane, "community-group-compose").isEnabled()); assertTrue(required(pane, "community-group-manage").isEnabled()); });
        fixture.releaseGroupClose.countDown(); await(() -> fixture.groupCloses.get() == 1 && cachedGroupAbsent(51), "Only the first group's close reply is reconciled");
        assertTrue(text().contains("두 번째 합성 모임")); assertFalse(text().contains("모임을 종료하고 있어요"));
        main(() -> { assertTrue(required(pane, "community-group-compose").isEnabled()); assertTrue(required(pane, "community-group-manage").isEnabled()); });
        assertEquals(1, fixture.groupCloses.get());
    }

    private void launchFeed(boolean waitForRows) {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            owner = activity;
            pane = new CommunityScreen(activity, health, () -> fail("No private photo picker"),
                    () -> fail("The synthetic session must stay valid"), () -> {}, () -> {});
            screens.add(pane); pane.setJournalOpener(openedRecordDate::set);
            pane.setPostOpener(this::openDetailInHost);
            activity.setContentView(pane); pane.onVisible(true);
        });
        if (waitForRows) await(() -> has("community-post-301"), "Synthetic feed loads");
    }
    private void launchDetail(long postId) {
        host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> { owner = activity; installDetail(activity, postId); });
    }
    private void openDetailInHost(long postId) { if (pane != null) pane.onVisible(false); installDetail(owner, postId); }
    private void installDetail(MainActivity activity, long postId) {
        pane = CommunityScreen.postDetail(activity, health, () -> fail("No private photo picker"),
                () -> fail("The synthetic session must stay valid"), () -> {}, () -> {}, postId, backs::incrementAndGet);
        screens.add(pane); pane.setJournalOpener(openedRecordDate::set);
        activity.setContentView(pane); pane.onVisible(true);
    }
    private void main(Runnable action) { host.onActivity(activity -> action.run()); }
    private void tap(String tag) { main(() -> { View view = required(pane, tag); assertTrue(tag + " must be enabled", view.isEnabled()); assertTrue(tag, view.performClick()); }); }
    private void tapText(String value) { main(() -> { View found = exactText(pane, value); assertNotNull(value, found); assertTrue(found.performClick()); }); }
    private void section(int index) { segment("community-sections", index); }
    private void segment(String tag, int index) { main(() -> assertTrue(((ViewGroup) required(pane, tag)).getChildAt(index).performClick())); }
    private void selectFeed(String value) { tap("community-view-filter"); onView(withTagValue(is((Object) ("community-view-option-" + value)))).check((view, error) -> { if (error != null) throw error; assertTrue(view.performClick()); }); }
    private void tapDialog(String tag) { checkDialog(tag, view -> { assertTrue(tag + " must be enabled", view.isEnabled()); assertTrue(tag, view.performClick()); }); }
    private void tapDialogText(String value) { onView(withText(value)).inRoot(isDialog()).check((view, error) -> { if (error != null) throw error; assertTrue(view.performClick()); }); }
    private void editDialog(String tag, String value) { checkDialog(tag, view -> ((EditText) view).setText(value)); }
    private void segmentDialog(String tag, int index) { checkDialog(tag, view -> assertTrue(((ViewGroup) view).getChildAt(index).performClick())); }
    private void checkDialog(String tag, java.util.function.Consumer<View> assertion) { onView(withTagValue(is((Object) tag))).inRoot(isDialog()).check((view, error) -> { if (error != null) throw error; assertion.accept(view); }); }
    private void awaitDialogTag(String tag) { await(() -> dialogHas(tag), "Dialog tag " + tag); }
    private boolean dialogHas(String tag) { AtomicReference<Boolean> value = new AtomicReference<>(false); main(() -> { for (View root : dialogRoots()) if (root.findViewWithTag(tag) != null) value.set(true); }); return value.get(); }
    private String dialogText(String tag) { AtomicReference<String> value = new AtomicReference<>(); main(() -> { for (View root : dialogRoots()) { View found = root.findViewWithTag(tag); if (found != null) value.set(text(found)); } }); assertNotNull(tag, value.get()); return value.get(); }
    private List<View> dialogRoots() {
        List<View> roots = new ArrayList<>();
        try {
            @SuppressWarnings("unchecked") Set<Object> ordinary = (Set<Object>) field(pane, "dialogs");
            for (Object modal : ordinary) { Dialog dialog = (Dialog) field(modal, "dialog"); if (dialog.isShowing()) roots.add(dialog.getWindow().getDecorView()); }
            Object social = field(pane, "social");
            @SuppressWarnings("unchecked") Set<Object> others = (Set<Object>) field(social, "popups");
            for (Object popup : others) { Dialog dialog = (Dialog) field(popup, "dialog"); if (dialog.isShowing()) roots.add(dialog.getWindow().getDecorView()); }
        } catch (Exception failure) { throw new AssertionError(failure); }
        return roots;
    }
    private static Object field(Object source, String name) throws Exception { Field field = source.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(source); }
    private boolean has(String tag) { AtomicReference<Boolean> found = new AtomicReference<>(false); main(() -> found.set(pane.findViewWithTag(tag) != null)); return found.get(); }
    private String label(String tag) { AtomicReference<String> value = new AtomicReference<>(); main(() -> value.set(((TextView) required(pane, tag)).getText().toString())); return value.get(); }
    private String text() { AtomicReference<String> value = new AtomicReference<>(); main(() -> value.set(text(pane))); return value.get(); }
    private boolean visible(String tag) { AtomicReference<Boolean> value = new AtomicReference<>(false); main(() -> { View found = pane.findViewWithTag(tag); Rect rect = new Rect(); value.set(found != null && found.getGlobalVisibleRect(rect) && rect.height() > 0); }); return value.get(); }
    private int socialScrollY() { AtomicInteger y = new AtomicInteger(); main(() -> y.set(((ScrollView) required(pane, "community-social-scroll")).getScrollY())); return y.get(); }
    private boolean cachedGroupAbsent(long id) { AtomicReference<Boolean> absent = new AtomicReference<>(false); main(() -> { try { @SuppressWarnings("unchecked") List<JsonObject> groups = (List<JsonObject>) field(field(pane, "social"), "groups"); absent.set(groups.stream().noneMatch(group -> group.get("id").getAsLong() == id)); } catch (Exception failure) { throw new AssertionError(failure); } }); return absent.get(); }
    private int scrollSocialTo(int y) { main(() -> ((ScrollView) required(pane, "community-social-scroll")).scrollTo(0, y)); return socialScrollY(); }
    private void loadMoreGroupPosts() { if (!has("community-post-217")) { await(() -> has("community-social-more") || has("community-post-217"), "Group paging action"); if (has("community-social-more")) tap("community-social-more"); } await(() -> has("community-post-217"), "The second group post page should load"); }
    private boolean photoDrawn(long postId) { AtomicReference<Boolean> drawn = new AtomicReference<>(false); main(() -> { ImageView view = photo(pane, postId); drawn.set(view != null && view.getDrawable() != null); }); return drawn.get(); }
    private static ImageView photo(View root, long postId) { if (root instanceof ImageView && Long.valueOf(postId).equals(root.getTag())) return (ImageView) root; if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) { ImageView found = photo(((ViewGroup) root).getChildAt(i), postId); if (found != null) return found; } return null; }
    private static View required(View root, String tag) { View found = root.findViewWithTag(tag); assertNotNull(tag, found); return found; }
    private static View exactText(View root, String value) { if (root instanceof TextView && value.contentEquals(((TextView) root).getText())) return root; if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) { View found = exactText(((ViewGroup) root).getChildAt(i), value); if (found != null) return found; } return null; }
    private static String text(View root) { StringBuilder value = new StringBuilder(); if (root instanceof TextView) value.append(((TextView) root).getText()); if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) value.append(' ').append(text(((ViewGroup) root).getChildAt(i))); return value.toString(); }
    private void shot(String name) throws Exception {
        CountDownLatch frames = new CountDownLatch(1);
        main(() -> pane.postOnAnimation(() -> pane.postOnAnimation(frames::countDown)));
        assertTrue("Capture the rendered result, not the previous loading frame", frames.await(3, TimeUnit.SECONDS));
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(image);
        File directory = new File(context.getExternalFilesDir(null), "community-experience-verification");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { image.recycle(); }
    }
    private static void await(BooleanSupplier condition, String message) { long until = SystemClock.uptimeMillis() + 10_000; while (SystemClock.uptimeMillis() < until) { if (condition.getAsBoolean()) return; SystemClock.sleep(60); } fail(message); }
    private static JsonObject obj(String source) { return JsonParser.parseString(source).getAsJsonObject(); }
    private static MockResponse ok(JsonObject value) { return new MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody(value.toString()); }
    private static MockResponse unavailable() { return new MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json").setBody("{\"code\":\"UNAVAILABLE\",\"message\":\"합성 네트워크 오류\"}"); }

    private static final class Fixture extends Dispatcher {
        final LocalDate today = LocalDate.now(SEOUL), monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        final AtomicInteger unexpected = new AtomicInteger(), healthWrites = new AtomicInteger(), postWrites = new AtomicInteger(), dailyReads = new AtomicInteger(),
                commentReads = new AtomicInteger(), commentWrites = new AtomicInteger(), challengeReads = new AtomicInteger(), challengeWrites = new AtomicInteger(),
                groupPostReads = new AtomicInteger(), groupEdits = new AtomicInteger(), groupCreates = new AtomicInteger(), imageReads = new AtomicInteger(), groupReads = new AtomicInteger(), groupCloses = new AtomicInteger();
        final byte[] jpeg = syntheticJpeg();
        final AtomicBoolean delayNextGroupRead = new AtomicBoolean();
        final CountDownLatch delayedGroupRead = new CountDownLatch(1), releaseGroupRead = new CountDownLatch(1), delayedGroupClose = new CountDownLatch(1), releaseGroupClose = new CountDownLatch(1);
        volatile boolean failFeed, failDetail, missingDetail, failChallengeAfterWrite, joined, completed, ownedGroup, closed, photoAvailable, failImage, includeSecondGroup, delayGroupClose;
        volatile String groupName = "함께 운동하는 합성 모임";
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getRequestUrl().encodedPath(), method = request.getMethod();
            if (!"Bearer synthetic-access".equals(request.getHeader("Authorization"))) return unexpected();
            if (path.equals("/api/members/17/daily-records") && "GET".equals(method)) {
                dailyReads.incrementAndGet(); String date = request.getRequestUrl().queryParameter("date");
                if (!today.toString().equals(date) && !today.minusDays(1).toString().equals(date)) return unexpected();
                return ok(day(today.toString().equals(date)));
            }
            if (!path.startsWith("/api/members/17/community/")) { if (!"GET".equals(method)) healthWrites.incrementAndGet(); return unexpected(); }
            String route = path.substring("/api/members/17/community/".length());
            if ("GET".equals(method) && "me".equals(route)) return ok(obj("{author:{id:7,nickname:'합성 사용자'},moderator:false,canModerate:false}"));
            if ("GET".equals(method) && "blocks".equals(route)) return ok(obj("{authors:[]}"));
            if ("GET".equals(method) && "posts".equals(route)) {
                if (failFeed) return unavailable(); JsonObject page = obj("{posts:[],hasMore:false,nextBeforeId:null}");
                if (!"SAVED".equals(request.getRequestUrl().queryParameter("view"))) page.getAsJsonArray("posts").add(feedPost());
                return ok(page);
            }
            if ("POST".equals(method) && "posts".equals(route)) { postWrites.incrementAndGet(); return unexpected(); }
            if ("GET".equals(method) && "posts/301".equals(route)) return missingDetail ? new MockResponse().setResponseCode(404).setHeader("Content-Type", "application/json").setBody("{\"code\":\"NOT_FOUND\",\"message\":\"합성 게시글을 볼 수 없어요\"}") : failDetail ? unavailable() : ok(feedPost());
            if ("GET".equals(method) && "posts/301/image".equals(route)) { imageReads.incrementAndGet(); return failImage ? unavailable() : new MockResponse().setHeader("Content-Type", "image/jpeg").setBody(new okio.Buffer().write(jpeg)); }
            if ("posts/301/comments".equals(route)) {
                if ("POST".equals(method)) {
                    JsonObject body = obj(request.getBody().readUtf8());
                    if (!body.has("anonymous") || !body.has("clientRequestId") || !"새 합성 댓글".equals(body.get("text").getAsString())) return unexpected();
                    commentWrites.incrementAndGet(); return ok(comment(904, "새 합성 댓글")).setResponseCode(201);
                }
                if ("GET".equals(method)) {
                    commentReads.incrementAndGet(); String before = request.getRequestUrl().queryParameter("beforeId");
                    JsonObject page = obj("{comments:[],hasMore:false,nextBeforeId:null}");
                    if (before == null) { page.addProperty("hasMore", true); page.addProperty("nextBeforeId", 902); page.getAsJsonArray("comments").add(comment(903, "새 페이지 댓글")); page.getAsJsonArray("comments").add(comment(902, "현재 페이지 댓글")); }
                    else if ("902".equals(before)) { page.getAsJsonArray("comments").add(comment(901, "이전 페이지 댓글")); page.getAsJsonArray("comments").add(comment(900, "가장 오래된 합성 댓글")); }
                    else return unexpected(); return ok(page);
                }
            }
            if ("GET".equals(method) && "challenges".equals(route)) { challengeReads.incrementAndGet(); if (failChallengeAfterWrite && challengeWrites.get() > 0) return unavailable(); return ok(challenges()); }
            if ("PUT".equals(method) && "challenges/ACTIVE_THREE_DAYS/participation".equals(route)) {
                JsonObject body = obj(request.getBody().readUtf8());
                if (!monday.toString().equals(body.get("weekStart").getAsString())) return unexpected();
                joined = body.get("active").getAsBoolean(); challengeWrites.incrementAndGet(); return ok(challenges());
            }
            if ("GET".equals(method) && "groups".equals(route)) {
                JsonObject page = obj("{groups:[],hasMore:false,nextBeforeId:null}");
                if (!"MINE".equals(request.getRequestUrl().queryParameter("view"))) { if (includeSecondGroup) page.getAsJsonArray("groups").add(secondGroup()); page.getAsJsonArray("groups").add(group()); } return ok(page);
            }
            if ("GET".equals(method) && "groups/51".equals(route)) { groupReads.incrementAndGet(); if (delayNextGroupRead.compareAndSet(true, false)) { delayedGroupRead.countDown(); awaitGate(releaseGroupRead); } return ok(group()); }
            if ("GET".equals(method) && "groups/52".equals(route) && includeSecondGroup) return ok(secondGroup());
            if ("GET".equals(method) && ("groups/51/posts".equals(route) || includeSecondGroup && "groups/52/posts".equals(route))) {
                groupPostReads.incrementAndGet(); String before = request.getRequestUrl().queryParameter("beforeId");
                JsonObject page = obj("{posts:[],hasMore:false,nextBeforeId:null}");
                if (before == null) { page.addProperty("hasMore", true); page.addProperty("nextBeforeId", 219); page.getAsJsonArray("posts").add(groupPost(220)); page.getAsJsonArray("posts").add(groupPost(219)); }
                else if ("219".equals(before)) { page.getAsJsonArray("posts").add(groupPost(218)); page.getAsJsonArray("posts").add(groupPost(217)); }
                else return unexpected(); return ok(page);
            }
            if ("PATCH".equals(method) && "groups/51".equals(route)) {
                groupEdits.incrementAndGet(); if (!ownedGroup || closed) return unexpected(); JsonObject body = obj(request.getBody().readUtf8());
                groupName = body.get("name").getAsString(); return ok(group());
            }
            if ("POST".equals(method) && "groups/51/close".equals(route) && ownedGroup && includeSecondGroup) {
                if (delayGroupClose) { delayedGroupClose.countDown(); awaitGate(releaseGroupClose); }
                closed = true; groupCloses.incrementAndGet(); return ok(group());
            }
            if ("POST".equals(method) && "groups".equals(route)) { groupCreates.incrementAndGet(); return unexpected(); }
            return unexpected();
        }
        private MockResponse unexpected() { unexpected.incrementAndGet(); return unavailable(); }
        private JsonObject challenges() {
            JsonObject value = obj("{challenges:[]}"); value.addProperty("weekStart", monday.toString()); value.addProperty("weekEnd", monday.plusDays(6).toString());
            JsonObject challenge = obj("{code:'ACTIVE_THREE_DAYS',title:'이번 주 10분 운동 3일',description:'하루 운동 시간을 합해 10분 이상인 날을 세어요.',topic:'CARDIO',targetDays:3,minimumMinutes:10,participantCount:12,recordLinked:true}");
            challenge.addProperty("joined", joined); challenge.addProperty("completed", completed); challenge.addProperty("completedDays", completed ? 3 : 0);
            value.getAsJsonArray("challenges").add(challenge); return value;
        }
        private JsonObject group() { JsonObject value = obj("{id:51,topic:'STRENGTH',memberCount:8,owner:{id:8,nickname:'합성 모임장'},joined:true,closed:false}"); if (ownedGroup) value.add("owner", obj("{id:7,nickname:'합성 사용자'}")); value.addProperty("mine", ownedGroup); value.addProperty("closed", closed); value.addProperty("name", groupName); value.addProperty("description", "운동 기록과 계획을 나눕니다. 서로의 목표와 운동 경험을 존중하며 함께 실천합니다. ".repeat(5)); return value; }
        private JsonObject secondGroup() { JsonObject value = group(); value.addProperty("id", 52); value.addProperty("name", "두 번째 합성 모임"); value.addProperty("closed", false); return value; }
        private JsonObject groupPost(long id) { JsonObject value = basePost(id, "함께 나누는 모임 운동 기록입니다.\n서로 다른 운동을 나눠 봐요.\n오늘 할 수 있는 운동을 선택해요.\n여러 기록을 확인하고 각자 할 수 있는 운동을 해요."); value.addProperty("category", "QUESTION"); return value; }
        private JsonObject feedPost() { JsonObject value = basePost(301, "여러 운동을 공유한 합성 게시글입니다."); value.addProperty("category", "EXERCISE"); value.addProperty("commentCount", 4 + commentWrites.get()); value.addProperty("imageAvailable", photoAvailable); for (int i = 0; i < 10; i++) { JsonObject record = obj("{kind:'EXERCISE',durationMinutes:10,exerciseMasterId:7}"); record.addProperty("name", new String[]{"스쿼트", "런지", "플랭크", "팔굽혀펴기", "빠르게 걷기"}[i % 5]); value.getAsJsonArray("records").add(record); } return value; }
        private JsonObject basePost(long id, String text) { JsonObject value = obj("{category:'QUESTION',author:{id:8,nickname:'합성 운동 사용자',anonymous:false},createdAt:'2026-11-07T01:00:00Z',updatedAt:'2026-11-07T01:00:00Z',cheerCount:3,commentCount:4,imageAvailable:false,saved:false,cheered:false,mine:false,records:[],record:null,group:null}"); value.addProperty("id", id); value.addProperty("text", text); return value; }
        private JsonObject comment(long id, String text) { JsonObject value = obj("{author:{id:7,nickname:'합성 사용자',anonymous:false},mine:true,createdAt:'2026-11-07T01:00:00Z'}"); value.addProperty("id", id); value.addProperty("text", text); return value; }
        private JsonObject day(boolean current) { JsonObject value = obj("{foods:[],exercises:[],weights:[]}"); if (current) { value.getAsJsonArray("foods").add(obj("{id:100,foodName:'합성 밥',mealType:'BREAKFAST',amount:100,amountUnit:'g',calories:150,protein:3,carbohydrate:30,fat:1,foodMasterId:7}")); value.getAsJsonArray("foods").add(obj("{id:101,foodName:'합성 밥',mealType:'LUNCH',amount:200,amountUnit:'g',calories:300,protein:6,carbohydrate:60,fat:2,foodMasterId:7}")); value.getAsJsonArray("exercises").add(obj("{id:200,exerciseName:'걷기',duration:10,caloriesBurned:40,exerciseMasterId:7}")); value.getAsJsonArray("exercises").add(obj("{id:201,exerciseName:'걷기',duration:30,caloriesBurned:120,exerciseMasterId:7}")); } else value.getAsJsonArray("exercises").add(obj("{id:300,exerciseName:'걷기',duration:20,caloriesBurned:80,exerciseMasterId:7}")); return value; }
        private static byte[] syntheticJpeg() { Bitmap image = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888); image.eraseColor(Color.rgb(88, 146, 109)); try { ByteArrayOutputStream output = new ByteArrayOutputStream(); assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, output)); return output.toByteArray(); } finally { image.recycle(); } }
        private static void awaitGate(CountDownLatch release) { try { assertTrue("Controlled mock response must be released", release.await(8, TimeUnit.SECONDS)); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); } }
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
