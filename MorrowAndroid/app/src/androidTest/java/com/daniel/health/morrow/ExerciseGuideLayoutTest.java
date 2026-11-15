package com.daniel.health.morrow;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.ui.CoachAnswerView;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.ExerciseGuidesView;
import com.daniel.health.morrow.ui.InlineVideoTestFixture;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;
import static org.hamcrest.Matchers.is;

/** Deterministic native rendering/playback state. No media provider, account or browser is used. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class ExerciseGuideLayoutTest {
    private static final String TITLE = "운동 영상 카드 · 화면 검증용 예시";
    private static final String VIDEO = "https://media.kspo.or.kr/fixture/squat.mp4";
    // Missing image metadata intentionally exercises the play-ready thumbnail fallback without
    // contacting an external thumbnail host during a deterministic screen test.
    private static final String FIXTURE = "{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"스쿼트\",\"title\":\"스쿼트 기본 자세\",\"description\":\"무릎과 발끝 방향을 맞추고 천천히 움직이세요.\",\"videoUrl\":\"" + VIDEO + "\",\"duration\":\"00:42\",\"bodyPart\":\"하체\",\"equipment\":\"맨몸\",\"sets\":\"3세트\",\"repetitions\":\"10회\"}]}";

    @Test public void thumbnailPlaysInSameCardAndOnlySourceOpensBrowser() throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            List<Intent> opened = new ArrayList<>();
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            AtomicReference<DesignUi.Screen> fixtureScreen = new AtomicReference<>();
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) { opened.add(intent); }
                };
                DesignUi.Screen screen = DesignUi.screen(activity);
                fixtureScreen.set(screen);
                DesignUi.add(screen.content, DesignUi.text(activity, TITLE, 20, DesignUi.INK, true), 0);
                DesignUi.add(screen.content, DesignUi.text(activity, "실제 AI 답변이나 사용자 운동 기록이 아닙니다.", 12, DesignUi.MUTED, false), 8);
                CoachAnswerView answer = new CoachAnswerView(context, "## 오늘의 운동\n- 스쿼트 자세를 확인해 보세요.");
                DesignUi.add(answer, nativeMedia.guides(context, ExerciseGuides.parse(json(FIXTURE)), null), 0);
                DesignUi.add(screen.content, answer, 16);
                assertNotNull(answer.findViewWithTag("exercise-guide-card-0"));
                assertTrue(ViewCompat.isAccessibilityHeading(answer.findViewWithTag("exercise-guide-title-0")));
                View preview = answer.findViewWithTag("exercise-guide-video-0");
                assertNotNull(preview); assertTrue(preview.isClickable());
                assertTrue(preview.isFocusable());
                assertEquals("android.widget.Button", preview.createAccessibilityNodeInfo().getClassName().toString());
                assertTrue(preview.getMinimumHeight() >= DesignUi.dp(context, 48));
                assertTrue(preview.getContentDescription().toString().contains("스쿼트 기본 자세"));
                assertFalse(preview.getContentDescription().toString().contains("외부"));
                assertNotNull(answer.findViewWithTag("exercise-guide-thumbnail-0"));
                PlayerView player = answer.findViewWithTag("exercise-inline-player-0");
                assertNotNull(player); assertNull("No autoplay or preload on rendering", player.getPlayer());
                assertEquals(0, nativeMedia.createdCount());
            });
            onView(withText("공식 영상에서 동작을 확인해 보세요.")).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            onView(withText(TITLE)).check(matches(isDisplayed()));
            onView(withText("스쿼트 기본 자세")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("운동 부위 · 하체")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("기구 · 맨몸")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("세트 · 3세트\n반복 · 10회")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("00:42")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("자세 영상 보기")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("출처 · 국민체력100 ↗")).perform(scrollTo()).check(matches(isDisplayed()));
            if ("true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) {
                host.onActivity(activity -> fixtureScreen.get().scroll.scrollTo(0, 0));
                captureFixture();
            }
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                PlayerView player = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0");
                assertNotNull(player.getPlayer()); assertTrue(player.getPlayer().isPlaying());
                assertEquals(1, nativeMedia.createdCount()); assertTrue(opened.isEmpty());
                activity.getWindow().getDecorView().findViewWithTag("exercise-guide-source-0").performClick();
            });
            assertEquals(1, opened.size());
            assertEquals(Intent.ACTION_VIEW, opened.get(0).getAction());
            assertTrue(opened.get(0).hasCategory(Intent.CATEGORY_BROWSABLE));
            assertEquals(ExerciseGuides.SOURCE_URL, opened.get(0).getDataString());
        }
    }

    @Test public void emptyAndNotConfiguredStayHiddenAndUnavailableHasOneExplicitRetry() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            for (String status : new String[]{"NO_MATCH", "NOT_CONFIGURED"}) {
                ExerciseGuidesView hidden = new ExerciseGuidesView(context, ExerciseGuides.parse(json("{\"status\":\"" + status + "\"}")), null);
                assertEquals(View.GONE, hidden.getVisibility()); assertEquals(0, hidden.getChildCount());
                CoachAnswerView answer = new CoachAnswerView(context, "일반 대화입니다.", ExerciseGuides.parse(json("{\"status\":\"" + status + "\"}")), null);
                assertEquals(1, answer.getChildCount()); assertTrue(answer.getChildAt(0) instanceof TextView);
            }
            AtomicInteger retries = new AtomicInteger();
            ExerciseGuidesView failed = new ExerciseGuidesView(context, ExerciseGuides.unavailable(), retries::incrementAndGet);
            assertNotNull(failed.findViewWithTag("exercise-guides-unavailable"));
            assertNull(failed.findViewWithTag("exercise-guide-video-0"));
            failed.findViewWithTag("exercise-guides-retry").performClick(); assertEquals(1, retries.get());
        });
    }

    @Test public void missingThumbnailAndMetadataStillAllowExplicitInlinePlayback() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            List<Intent> attempts = new ArrayList<>();
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) {
                        attempts.add(intent);
                    }
                };
                ExerciseGuides value = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{\"exerciseName\":\"플랭크\",\"videoUrl\":\"" + VIDEO + "\"}]}"));
                DesignUi.Screen screen = DesignUi.screen(activity);
                ExerciseGuidesView view = nativeMedia.guides(context, value, null);
                DesignUi.add(screen.content, view, 0);
                assertEquals("플랭크", ((TextView) view.findViewWithTag("exercise-guide-title-0")).getText().toString());
                assertNotNull(view.findViewWithTag("exercise-guide-thumbnail-0"));
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                PlayerView player = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0");
                assertNotNull(player.getPlayer()); assertTrue(player.getPlayer().isPlaying());
                assertEquals(1, nativeMedia.createdCount()); assertTrue(attempts.isEmpty());
                assertEquals(VIDEO, nativeMedia.player(0).getCurrentMediaItem().localConfiguration.uri.toString());
            });
        }
    }

    @Test public void invalidVideoStaysInCardWithoutCreatingPlayerOrNetworkRetry() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            host.onActivity(activity -> {
                DesignUi.Screen screen = DesignUi.screen(activity);
                ExerciseGuides invalid = ExerciseGuides.parse(json("{\"status\":\"READY\",\"exercises\":[{"
                        + "\"title\":\"주소 검증용\",\"videoUrl\":\"https://openapi.kspo.or.kr/web/video/\"}]}"));
                DesignUi.add(screen.content, nativeMedia.guides(activity, invalid, null), 0);
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                assertEquals(0, nativeMedia.createdCount());
                PlayerView player = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0");
                assertNull(player.getPlayer());
                View error = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-error-0");
                assertNotNull(error); assertTrue(error.isShown());
                assertTrue(((TextView) error).getText().toString().contains("재생"));
                View retry = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-retry-0");
                assertTrue(retry == null || retry.getVisibility() != View.VISIBLE);
                assertFalse(activity.isFinishing());
            });
        }
    }

    @Test public void backgroundReleasesAndForegroundRequiresExplicitResumeAtSavedPosition() throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            AtomicReference<PlayerView> playerView = new AtomicReference<>();
            host.onActivity(activity -> {
                DesignUi.Screen screen = DesignUi.screen(activity);
                DesignUi.add(screen.content, nativeMedia.guides(activity, ExerciseGuides.parse(json(FIXTURE)), null), 0);
                playerView.set(activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0"));
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                Player player = playerView.get().getPlayer(); assertNotNull(player);
                player.seekTo(12_000);
            });
            host.moveToState(Lifecycle.State.CREATED);
            host.onActivity(activity -> {
                assertTrue(nativeMedia.released(0)); assertNull(playerView.get().getPlayer());
            });
            host.moveToState(Lifecycle.State.RESUMED);
            host.onActivity(activity -> {
                assertNull("Foreground return must not restart audio", playerView.get().getPlayer());
                assertEquals(1, nativeMedia.createdCount());
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo());
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                host.onActivity(activity -> {
                    View preview = activity.getWindow().getDecorView().findViewWithTag("exercise-guide-video-0");
                    Rect visible = new Rect();
                    ready.set(activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                            && preview.isShown() && preview.getWindowVisibility() == View.VISIBLE
                            && preview.getGlobalVisibleRect(visible) && visible.height() >= DesignUi.dp(activity, 48));
                });
                return ready.get();
            }, "Foreground playback target did not become resumed and visible");
            onView(withTagValue(is("exercise-guide-video-0"))).perform(click());
            host.onActivity(activity -> {
                assertEquals(2, nativeMedia.createdCount());
                long resumedPosition = playerView.get().getPlayer().getCurrentPosition();
                assertTrue("Explicit resume must keep the saved position and continue playback",
                        resumedPosition >= 12_000 && resumedPosition < 13_000);
                assertTrue(playerView.get().getPlayer().isPlaying());
            });
        }
    }

    @Test public void secondVisibleCardReleasesFirstAndDetachingReleasesSecond() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            AtomicReference<DesignUi.Screen> screen = new AtomicReference<>();
            host.onActivity(activity -> {
                screen.set(DesignUi.screen(activity));
                ExerciseGuides.Exercise exercise = ExerciseGuides.parse(json(FIXTURE)).exercises.get(0);
                DesignUi.add(screen.get().content, nativeMedia.video(activity, exercise, 0), 0);
                DesignUi.add(screen.get().content, nativeMedia.video(activity, exercise, 1), 12);
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            onView(withTagValue(is("exercise-guide-video-1"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                PlayerView first = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0");
                PlayerView second = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-1");
                assertEquals(2, nativeMedia.createdCount()); assertTrue(nativeMedia.released(0));
                assertNull(first.getPlayer()); assertNotNull(second.getPlayer()); assertTrue(second.getPlayer().isPlaying());
                screen.get().content.removeAllViews();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            host.onActivity(activity -> assertTrue(nativeMedia.released(1)));
        }
    }

    @Test public void scrollingEntireCardOffscreenReleasesPlayback() throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            AtomicReference<DesignUi.Screen> screen = new AtomicReference<>();
            host.onActivity(activity -> {
                screen.set(DesignUi.screen(activity));
                DesignUi.add(screen.get().content, nativeMedia.video(activity,
                        ExerciseGuides.parse(json(FIXTURE)).exercises.get(0), 0), 0);
                View filler = new View(activity);
                screen.get().content.addView(filler, new ViewGroup.LayoutParams(-1, DesignUi.dp(activity, 1500)));
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> screen.get().scroll.scrollTo(0, screen.get().content.getHeight()));
            await(() -> {
                AtomicBoolean released = new AtomicBoolean();
                host.onActivity(activity -> released.set(nativeMedia.released(0)));
                return released.get();
            }, "Offscreen playback was not released after scrolling settled");
            host.onActivity(activity -> {
                assertEquals(1, nativeMedia.createdCount()); assertTrue(nativeMedia.released(0));
                PlayerView player = activity.getWindow().getDecorView().findViewWithTag("exercise-inline-player-0");
                assertNull(player.getPlayer());
            });
        }
    }

    @Test public void sameFrameReparentIntoFreshScreenKeepsPlayerIdentityAndPosition() throws Exception {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            InlineVideoTestFixture nativeMedia = new InlineVideoTestFixture();
            AtomicReference<DesignUi.Screen> screen = new AtomicReference<>();
            AtomicReference<View> card = new AtomicReference<>();
            host.onActivity(activity -> {
                screen.set(DesignUi.screen(activity));
                card.set(nativeMedia.video(activity, ExerciseGuides.parse(json(FIXTURE)).exercises.get(0), 0));
                DesignUi.add(screen.get().content, card.get(), 0);
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
            host.onActivity(activity -> {
                nativeMedia.player(0).seekTo(17_000);
                ViewGroup previousParent = (ViewGroup) card.get().getParent();
                // LiveActivity rebuilds unmeasured ancestors during an ordinary render. Keep the
                // same answer/card, not merely reattach to its already measured original parent.
                screen.set(DesignUi.screen(activity));
                previousParent.removeView(card.get());
                DesignUi.add(screen.get().content, card.get(), 0);
            });
            await(() -> {
                AtomicBoolean laidOut = new AtomicBoolean();
                host.onActivity(activity -> {
                    Rect visible = new Rect();
                    laidOut.set(card.get().getGlobalVisibleRect(visible)
                            && visible.height() >= DesignUi.dp(activity, 48));
                });
                return laidOut.get();
            }, "Reparented native card did not become visible after fresh-screen layout");
            host.onActivity(activity -> {
                PlayerView player = card.get().findViewWithTag("exercise-inline-player-0");
                assertEquals(1, nativeMedia.createdCount()); assertFalse(nativeMedia.released(0));
                assertSame(nativeMedia.player(0), player.getPlayer());
                long position = player.getPlayer().getCurrentPosition();
                assertTrue("Same player must retain the seek position while time continues",
                        position >= 17_000 && position < 18_000);
                assertTrue(player.getPlayer().isPlaying());
            });
        }
    }

    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private interface Condition { boolean met(); }
    private static void await(Condition condition, String message) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + 5_000;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (condition.met()) return;
            Thread.sleep(100);
        }
        fail(message);
    }
    private static void captureFixture() throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = target.getExternalFilesDir("verification"); assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(image);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "12-exercise-guide-fixture.png"))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }
}
