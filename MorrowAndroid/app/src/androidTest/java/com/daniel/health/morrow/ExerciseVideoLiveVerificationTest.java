package com.daniel.health.morrow;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.View;
import android.widget.ImageView;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.ui.CoachAnswerView;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.withDecorView;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Opt-in public-media check. Never uses a member, API credential, Google, AI or server DB. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class ExerciseVideoLiveVerificationTest {
    private static final String VIDEO = "http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00248.mp4";
    private static final String IMAGE = "http://openapi.kspo.or.kr/web/image/0AUDLJ08S_00248/0AUDLJ08S_00248_SC_00008.jpeg";
    private static final String TITLE = "공식 영상 연결 확인";
    private static final String PLAYER = "exercise-inline-player-0";
    private static final String FULLSCREEN_PLAYER = "exercise-fullscreen-player-0";

    @Test public void officialVideoPlaysInSameCardWithNativeControlsAndSafeLifecycle() throws Exception {
        Assume.assumeTrue("Public network verification is opt-in, not part of offline tests",
                "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("verifyPublicExerciseMedia", "false")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        assertEquals("Real rotation verification uses only the disposable test app",
                "com.daniel.health.morrow.e2e", instrumentation.getTargetContext().getPackageName());
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            AtomicReference<MainActivity> sameActivity = new AtomicReference<>();
            AtomicReference<CoachAnswerView> answer = new AtomicReference<>();
            AtomicReference<DesignUi.Screen> screen = new AtomicReference<>();
            AtomicReference<PlayerView> inlinePlayer = new AtomicReference<>();
            List<Intent> navigationAttempts = new ArrayList<>();
            host.onActivity(activity -> {
                sameActivity.set(activity); screen.set(DesignUi.screen(activity));
                // Capture accidental navigation while exercising the actual production native
                // decoder, TLS client and public provider media without an authenticated account.
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) { navigationAttempts.add(intent); }
                };
                DesignUi.add(screen.get().content, DesignUi.text(activity, TITLE, 22, DesignUi.INK, true), 0);
                DesignUi.add(screen.get().content, DesignUi.text(activity,
                        "공식 미디어 재생 검사 · 사용자 기록이나 운동 처방이 아닙니다.", 12, DesignUi.MUTED, false), 8);
                ExerciseGuides guides = ExerciseGuides.parse(JsonParser.parseString("{\"status\":\"READY\",\"exercises\":[{"
                        + "\"exerciseName\":\"팔 굽혀 펴기\",\"title\":\"팔굽혀펴기\","
                        + "\"videoUrl\":\"" + VIDEO + "\",\"imageUrl\":\"" + IMAGE + "\"}]}" ).getAsJsonObject());
                answer.set(new CoachAnswerView(context, "공식 영상에서 동작을 확인합니다.", guides, null));
                DesignUi.add(screen.get().content, answer.get(), 14);
                inlinePlayer.set(answer.get().findViewWithTag(PLAYER));
                assertNotNull(inlinePlayer.get()); assertNull("Rendering must not autoplay", inlinePlayer.get().getPlayer());
            });
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                host.onActivity(activity -> {
                    ImageView image = answer.get().findViewWithTag("exercise-guide-thumbnail-0");
                    ready.set(image != null && image.getVisibility() == View.VISIBLE && image.getDrawable() != null);
                });
                return ready.get();
            }, 20_000, "Official preview did not appear");
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo());
            capture("13-exercise-thumbnail-live.png");
            onView(withTagValue(is("exercise-guide-video-0"))).perform(click());
            await(() -> playerPlaying(inlinePlayer.get()), 35_000, "Official video did not begin inline native playback");
            host.onActivity(activity -> {
                assertSame("Playback must remain in the original chat host", sameActivity.get(), activity);
                assertTrue("Playback must never start a browser or another Activity", navigationAttempts.isEmpty());
                assertTrue(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(activity));
                for (Activity current : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                    assertFalse(current instanceof ExerciseVideoActivity);
                }
                inlinePlayer.get().showController();
            });
            await(() -> controlVisible(inlinePlayer.get(), androidx.media3.ui.R.id.exo_play_pause), 5_000,
                    "Native play/pause control did not appear");
            nativeControl(androidx.media3.ui.R.id.exo_play_pause).perform(click());
            await(() -> playerPaused(inlinePlayer.get()), 5_000, "Native pause button did not pause inline playback");
            AtomicLong paused = new AtomicLong();
            host.onActivity(activity -> {
                Player player = inlinePlayer.get().getPlayer(); assertNotNull(player);
                assertTrue(player.getDuration() > 1_000); assertNull(player.getPlayerError());
                player.seekTo(5_000); paused.set(5_000); inlinePlayer.get().showController();
            });
            await(() -> playerPausedAt(inlinePlayer.get(), paused.get()), 10_000, "Pause/seek did not take effect");
            await(() -> controlVisible(inlinePlayer.get(), androidx.media3.ui.R.id.exo_ffwd)
                    && controlVisible(inlinePlayer.get(), androidx.media3.ui.R.id.exo_rew)
                    && controlVisible(inlinePlayer.get(), androidx.media3.ui.R.id.exo_progress), 5_000,
                    "Inline seek buttons and progress bar did not appear");
            nativeControl(androidx.media3.ui.R.id.exo_ffwd).perform(click());
            await(() -> playerPausedAt(inlinePlayer.get(), 15_000), 5_000, "Forward button did not seek by 10 seconds");
            nativeControl(androidx.media3.ui.R.id.exo_rew).perform(click());
            await(() -> playerPausedAt(inlinePlayer.get(), paused.get()), 5_000, "Back button did not seek by 10 seconds");
            capture("14-exercise-inline-player-live.png");
            AtomicReference<Player> nativePlayer = new AtomicReference<>();
            AtomicReference<PlayerView> fullscreenPlayer = new AtomicReference<>();
            AtomicInteger originalPolicy = new AtomicInteger(); AtomicInteger originalOrientation = new AtomicInteger();
            host.onActivity(activity -> {
                nativePlayer.set(inlinePlayer.get().getPlayer()); inlinePlayer.get().showController();
                originalPolicy.set(activity.getRequestedOrientation());
                originalOrientation.set(activity.getResources().getConfiguration().orientation);
            });
            onView(withTagValue(is("exercise-inline-fullscreen-0"))).perform(click());
            ExerciseVideoFullscreenSystemPrompt.acknowledgeFirstUseEducation();
            await(() -> {
                AtomicBoolean landscape = new AtomicBoolean();
                host.onActivity(activity -> {
                    assertSame("Native fullscreen rotation must not recreate the chat", sameActivity.get(), activity);
                    landscape.set(activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
                });
                return landscape.get();
            }, 10_000, "Official video did not rotate to a real landscape configuration");
            fullscreenView(FULLSCREEN_PLAYER).check((view, missing) -> {
                if (missing != null) throw missing;
                assertTrue(view instanceof PlayerView); fullscreenPlayer.set((PlayerView) view);
            });
            await(() -> playerPausedAt(fullscreenPlayer.get(), paused.get()), 10_000,
                    "Expanding did not preserve the paused native video position");
            await(() -> {
                AtomicBoolean wide = new AtomicBoolean();
                instrumentation.runOnMainSync(() -> {
                    Rect bounds = new Rect();
                    wide.set(fullscreenPlayer.get().getGlobalVisibleRect(bounds) && bounds.width() > bounds.height());
                });
                return wide.get();
            }, 5_000, "Official fullscreen surface remained portrait-shaped after rotation");
            host.onActivity(activity -> {
                assertSame(nativePlayer.get(), fullscreenPlayer.get().getPlayer());
                assertNull("The inline surface must detach while fullscreen owns the player", inlinePlayer.get().getPlayer());
                assertSame(sameActivity.get(), activity); assertTrue(navigationAttempts.isEmpty());
                fullscreenPlayer.get().showController();
            });
            nativeControl(FULLSCREEN_PLAYER, androidx.media3.ui.R.id.exo_ffwd).perform(click());
            await(() -> playerPausedAt(fullscreenPlayer.get(), 15_000), 5_000,
                    "Fullscreen native forward button did not seek by 10 seconds");
            nativeControl(FULLSCREEN_PLAYER, androidx.media3.ui.R.id.exo_rew).perform(click());
            await(() -> playerPausedAt(fullscreenPlayer.get(), paused.get()), 5_000,
                    "Fullscreen native back button did not seek by 10 seconds");
            capture("15-exercise-fullscreen-player-live.png");
            fullscreenView("exercise-fullscreen-close-0").perform(click());
            await(() -> {
                AtomicBoolean restored = new AtomicBoolean();
                host.onActivity(activity -> {
                    assertSame(sameActivity.get(), activity);
                    restored.set(activity.getRequestedOrientation() == originalPolicy.get()
                            && activity.getResources().getConfiguration().orientation == originalOrientation.get());
                });
                return restored.get();
            }, 10_000, "Official playback did not restore the original chat orientation policy/configuration");
            await(() -> playerPausedAt(inlinePlayer.get(), paused.get()), 5_000,
                    "Collapsing did not return the same paused video to its card");
            host.onActivity(activity -> {
                assertSame(nativePlayer.get(), inlinePlayer.get().getPlayer()); assertNull(fullscreenPlayer.get().getPlayer());
                assertNull(inlinePlayer.get().getPlayer().getPlayerError()); assertTrue(navigationAttempts.isEmpty());
                assertEquals(originalPolicy.get(), activity.getRequestedOrientation());
            });
            host.moveToState(Lifecycle.State.CREATED);
            await(() -> playerReleased(inlinePlayer.get()), 5_000, "Backgrounding did not release native playback");
            host.moveToState(Lifecycle.State.RESUMED);
            host.onActivity(activity -> {
                assertNull("Returning to the chat must not restart audio without a tap", inlinePlayer.get().getPlayer());
                assertSame(sameActivity.get(), activity); assertTrue(navigationAttempts.isEmpty());
                assertEquals(originalPolicy.get(), activity.getRequestedOrientation());
            });
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo());
            await(() -> {
                AtomicBoolean visible = new AtomicBoolean();
                host.onActivity(activity -> {
                    View preview = answer.get().findViewWithTag("exercise-guide-video-0");
                    Rect bounds = new Rect();
                    visible.set(activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                            && activity.hasWindowFocus() && answer.get().isAttachedToWindow()
                            && preview.isShown() && preview.getWindowVisibility() == View.VISIBLE
                            && preview.getGlobalVisibleRect(bounds) && bounds.height() >= DesignUi.dp(activity, 48));
                });
                return visible.get();
            }, 5_000, "Foreground playback target did not become resumed and visible");
            // ActivityScenario RESUMED does not mean rotation/system-bar geometry has settled.
            // Use the same focus/inset/three-stable-samples precondition as the offline journey;
            // still issue exactly one tap and keep the real playback timeout unchanged.
            ExerciseVideoFullscreenTest.awaitStableTouchTarget(
                    answer.get().findViewWithTag("exercise-guide-video-0"), true);
            onView(withTagValue(is("exercise-guide-video-0"))).perform(click());
            AtomicReference<String> resumeFailure = new AtomicReference<>("none");
            host.onActivity(activity -> {
                Player resumed = inlinePlayer.get().getPlayer();
                assertNotNull("One tap on a focused, stable target must create the native player", resumed);
                resumed.addListener(new Player.Listener() {
                    @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                        resumeFailure.set(error.getErrorCodeName());
                    }
                });
            });
            try {
                await(() -> playerPlaying(inlinePlayer.get()), 25_000, "Explicit resume did not restart native playback");
            } catch (AssertionError timeout) {
                AtomicReference<String> diagnostic = new AtomicReference<>();
                host.onActivity(activity -> {
                    Player resumed = inlinePlayer.get().getPlayer();
                    diagnostic.set("player=" + (resumed != null)
                            + ", state=" + (resumed == null ? -1 : resumed.getPlaybackState())
                            + ", requested=" + (resumed != null && resumed.getPlayWhenReady())
                            + ", suppression=" + (resumed == null ? -1 : resumed.getPlaybackSuppressionReason())
                            + ", focused=" + activity.hasWindowFocus() + ", errorCode=" + resumeFailure.get());
                });
                throw new AssertionError("Explicit resume playback timeout: " + diagnostic.get(), timeout);
            }
            host.onActivity(activity -> {
                assertTrue("Explicit resume should retain the paused position", inlinePlayer.get().getPlayer().getCurrentPosition() >= paused.get());
                assertNull(inlinePlayer.get().getPlayer().getPlayerError());
                screen.get().content.removeView(answer.get());
            });
            await(() -> playerReleased(inlinePlayer.get()), 5_000, "Removing the chat answer did not release playback");
            host.onActivity(activity -> assertTrue(navigationAttempts.isEmpty()));
        }
    }

    private static androidx.test.espresso.ViewInteraction nativeControl(int id) {
        return nativeControl(PLAYER, id);
    }

    private static androidx.test.espresso.ViewInteraction nativeControl(String playerTag, int id) {
        androidx.test.espresso.ViewInteraction control = onView(allOf(withId(id), isDescendantOfA(withTagValue(is(playerTag)))));
        return FULLSCREEN_PLAYER.equals(playerTag) ? control.inRoot(withDecorView(
                hasDescendant(withTagValue(is("exercise-fullscreen-root"))))) : control;
    }

    private static androidx.test.espresso.ViewInteraction fullscreenView(String tag) {
        return onView(withTagValue(is(tag))).inRoot(withDecorView(
                hasDescendant(withTagValue(is("exercise-fullscreen-root")))));
    }

    private static boolean playerPlaying(PlayerView view) {
        AtomicBoolean ready = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Player player = view.getPlayer();
            ready.set(player != null && player.isPlaying() && player.getCurrentPosition() > 500);
        });
        return ready.get();
    }

    private static boolean playerPausedAt(PlayerView view, long position) {
        AtomicBoolean paused = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Player player = view.getPlayer();
            paused.set(player != null && player.getPlaybackState() == Player.STATE_READY
                    && !player.getPlayWhenReady() && !player.isPlaying()
                    && Math.abs(player.getCurrentPosition() - position) < 1_000);
        });
        return paused.get();
    }

    private static boolean playerPaused(PlayerView view) {
        AtomicBoolean paused = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Player player = view.getPlayer();
            paused.set(player != null && !player.isPlaying() && !player.getPlayWhenReady());
        });
        return paused.get();
    }

    private static boolean playerReleased(PlayerView view) {
        AtomicBoolean released = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> released.set(view.getPlayer() == null));
        return released.get();
    }

    private static boolean controlVisible(PlayerView playerView, int id) {
        AtomicBoolean visible = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            View view = playerView.findViewById(id); Rect bounds = new Rect();
            visible.set(view != null && view.isShown() && view.getGlobalVisibleRect(bounds)
                    && bounds.width() > 0 && bounds.height() > 0);
        });
        return visible.get();
    }

    private interface Condition { boolean met(); }
    private static void await(Condition condition, long timeout, String message) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + timeout;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (condition.met()) return;
            Thread.sleep(200);
        }
        fail(message);
    }

    private static void capture(String name) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification"); assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(screenshot);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { screenshot.recycle(); }
    }
}
