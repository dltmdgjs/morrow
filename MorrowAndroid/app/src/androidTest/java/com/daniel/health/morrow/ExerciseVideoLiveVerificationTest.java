package com.daniel.health.morrow;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.ImageView;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Opt-in public-media check. Never uses a member, API credential, Google, AI or server DB. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class ExerciseVideoLiveVerificationTest {
    private static final String VIDEO = "http://openapi.kspo.or.kr/web/video/0AUDLJ08S_00248.mp4";
    private static final String IMAGE = "http://openapi.kspo.or.kr/web/image/0AUDLJ08S_00248/0AUDLJ08S_00248_SC_00008.jpeg";
    private static final String TITLE = "공식 영상 연결 확인";

    @Test public void officialThumbnailOpensNativePlaybackAndRestoresPausedPositionAfterRotation() throws Exception {
        Assume.assumeTrue("Public network verification is opt-in, not part of offline tests",
                "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("verifyPublicExerciseMedia", "false")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                DesignUi.Screen screen = DesignUi.screen(activity);
                DesignUi.add(screen.content, DesignUi.text(activity, TITLE, 22, DesignUi.INK, true), 0);
                DesignUi.add(screen.content, DesignUi.text(activity,
                        "공식 미디어 재생 검사 · 사용자 기록이나 운동 처방이 아닙니다.", 12, DesignUi.MUTED, false), 8);
                ExerciseGuides guides = ExerciseGuides.parse(JsonParser.parseString("{\"status\":\"READY\",\"exercises\":[{"
                        + "\"exerciseName\":\"팔 굽혀 펴기\",\"title\":\"팔굽혀펴기\","
                        + "\"videoUrl\":\"" + VIDEO + "\",\"imageUrl\":\"" + IMAGE + "\"}]}" ).getAsJsonObject());
                DesignUi.add(screen.content, new CoachAnswerView(activity, "공식 영상에서 동작을 확인합니다.", guides, null), 14);
            });
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                host.onActivity(activity -> {
                    ImageView image = activity.getWindow().getDecorView().findViewWithTag("exercise-guide-thumbnail-0");
                    ready.set(image != null && image.getVisibility() == View.VISIBLE && image.getDrawable() != null);
                });
                return ready.get();
            }, 20_000, "Official preview did not appear");
            capture("13-exercise-thumbnail-live.png");
            Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(ExerciseVideoActivity.class.getName(), null, false);
            ExerciseVideoActivity video;
            try {
                onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo(), click());
                Activity opened = monitor.waitForActivityWithTimeout(10_000);
                assertTrue("The card must open the app's player, not a browser", opened instanceof ExerciseVideoActivity);
                video = (ExerciseVideoActivity) opened;
            } finally { instrumentation.removeMonitor(monitor); }
            await(() -> playerPlaying(video), 35_000, "Official video did not begin native playback");
            instrumentation.runOnMainSync(() -> {
                PlayerView view = video.getWindow().getDecorView().findViewWithTag("exercise-video-player");
                view.showController();
            });
            await(() -> controlVisible(video, androidx.media3.ui.R.id.exo_play_pause), 5_000,
                    "Native play/pause control did not appear");
            onView(withId(androidx.media3.ui.R.id.exo_play_pause)).perform(click());
            await(() -> playerPaused(video), 5_000, "Native pause button did not pause playback");
            AtomicLong paused = new AtomicLong();
            instrumentation.runOnMainSync(() -> {
                PlayerView view = video.getWindow().getDecorView().findViewWithTag("exercise-video-player");
                Player player = view.getPlayer(); assertNotNull(player);
                assertTrue(player.getDuration() > 1_000); assertNull(player.getPlayerError());
                player.seekTo(5_000); paused.set(5_000);
                view.showController();
            });
            await(() -> playerPausedAt(video, paused.get()), 10_000, "Pause/seek did not take effect");
            await(() -> controlVisible(video, androidx.media3.ui.R.id.exo_ffwd)
                    && controlVisible(video, androidx.media3.ui.R.id.exo_rew)
                    && controlVisible(video, androidx.media3.ui.R.id.exo_progress), 5_000,
                    "Native seek buttons and progress bar did not appear");
            onView(withId(androidx.media3.ui.R.id.exo_ffwd)).perform(click());
            await(() -> playerPausedAt(video, 15_000), 5_000, "Forward button did not seek by 10 seconds");
            onView(withId(androidx.media3.ui.R.id.exo_rew)).perform(click());
            await(() -> playerPausedAt(video, paused.get()), 5_000, "Back button did not seek by 10 seconds");
            instrumentation.waitForIdleSync();
            capture("14-exercise-player-live.png");
            instrumentation.runOnMainSync(video::recreate);
            await(() -> {
                AtomicBoolean restored = new AtomicBoolean();
                instrumentation.runOnMainSync(() -> {
                    ExerciseVideoActivity current = resumedPlayer();
                    if (current == null || current == video) return;
                    PlayerView view = current.getWindow().getDecorView().findViewWithTag("exercise-video-player");
                    Player player = view.getPlayer();
                    restored.set(player != null && player.getPlaybackState() == Player.STATE_READY
                            && !player.getPlayWhenReady() && Math.abs(player.getCurrentPosition() - paused.get()) < 1_000);
                });
                return restored.get();
            }, 25_000, "Paused position was not restored after recreation");
            AtomicBoolean finished = new AtomicBoolean();
            AtomicReference<PlayerView> closingView = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> {
                ExerciseVideoActivity current = resumedPlayer(); assertNotNull(current);
                closingView.set(current.getWindow().getDecorView().findViewWithTag("exercise-video-player"));
                current.getWindow().getDecorView().findViewWithTag("exercise-video-back").performClick();
                finished.set(current.isFinishing());
            });
            assertTrue(finished.get());
            await(() -> {
                AtomicBoolean released = new AtomicBoolean();
                instrumentation.runOnMainSync(() -> {
                    released.set(closingView.get().getPlayer() == null && resumedPlayer() == null);
                });
                return released.get();
            }, 10_000, "Playback continued after leaving the player");
        }
    }

    private static boolean playerPlaying(ExerciseVideoActivity activity) {
        AtomicBoolean ready = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            PlayerView view = activity.getWindow().getDecorView().findViewWithTag("exercise-video-player");
            Player player = view.getPlayer();
            ready.set(player != null && player.isPlaying() && player.getCurrentPosition() > 500);
        });
        return ready.get();
    }

    private static boolean playerPausedAt(ExerciseVideoActivity activity, long position) {
        AtomicBoolean paused = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Player player = ((PlayerView) activity.getWindow().getDecorView().findViewWithTag("exercise-video-player")).getPlayer();
            paused.set(player != null && player.getPlaybackState() == Player.STATE_READY
                    && !player.getPlayWhenReady() && !player.isPlaying()
                    && Math.abs(player.getCurrentPosition() - position) < 1_000);
        });
        return paused.get();
    }

    private static boolean playerPaused(ExerciseVideoActivity activity) {
        AtomicBoolean paused = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            PlayerView view = activity.getWindow().getDecorView().findViewWithTag("exercise-video-player");
            Player player = view.getPlayer();
            paused.set(player != null && !player.isPlaying() && !player.getPlayWhenReady());
        });
        return paused.get();
    }

    private static boolean controlVisible(ExerciseVideoActivity activity, int id) {
        AtomicBoolean visible = new AtomicBoolean();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            View view = activity.findViewById(id);
            android.graphics.Rect bounds = new android.graphics.Rect();
            visible.set(view != null && view.isShown() && view.getGlobalVisibleRect(bounds)
                    && bounds.width() > 0 && bounds.height() > 0);
        });
        return visible.get();
    }

    private static ExerciseVideoActivity resumedPlayer() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
            if (activity instanceof ExerciseVideoActivity) return (ExerciseVideoActivity) activity;
        }
        return null;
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
