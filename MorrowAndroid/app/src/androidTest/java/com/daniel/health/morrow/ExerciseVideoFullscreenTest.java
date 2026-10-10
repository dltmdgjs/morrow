package com.daniel.health.morrow;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.Lifecycle;
import androidx.media3.common.Player;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.InlineVideoTestFixture;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.withDecorView;
import static androidx.test.espresso.matcher.ViewMatchers.hasDescendant;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Native fullscreen state/lifecycle checks with an in-memory Player: no network or account. */
@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class ExerciseVideoFullscreenTest {
    private static final String INLINE = "exercise-inline-player-0";
    private static final String EXPAND = "exercise-inline-fullscreen-0";
    private static final String FULLSCREEN = "exercise-fullscreen-player-0";
    private static final String COLLAPSE = "exercise-fullscreen-close-0";
    private static final String ROOT = "exercise-fullscreen-root";
    private static final String FIXTURE = "{\"status\":\"READY\",\"exercises\":[{"
            + "\"exerciseName\":\"스쿼트\",\"title\":\"스쿼트 자세\","
            + "\"videoUrl\":\"https://media.kspo.or.kr/fixture/squat.mp4\"}]}";

    @Test public void pausedVideoExpandsAndCollapsesWithSamePlayerAndPosition() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.host.onActivity(activity -> {
                assertEquals(0, fixture.media.createdCount());
                assertNull(fixture.inline.get().getPlayer());
            });
            fixture.play();
            fixture.host.onActivity(activity -> {
                Player player = fixture.media.player(0);
                player.pause(); player.seekTo(12_000); fixture.inline.get().showController();
                View button = fixture.card.get().findViewWithTag(EXPAND);
                assertNotNull(button); assertTrue(button.isClickable()); assertTrue(button.isFocusable());
                assertTrue(button.getWidth() >= DesignUi.dp(activity, 48));
                assertTrue(button.getHeight() >= DesignUi.dp(activity, 48));
                assertNotNull(button.getContentDescription());
                assertFalse(button.getContentDescription().toString().trim().isEmpty());
            });
            PlayerView fullscreen = fixture.expand();
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fullscreen.getPlayer());
                assertNull("Only the fullscreen surface should own the player", fixture.inline.get().getPlayer());
                assertPausedAt(fullscreen.getPlayer(), 12_000);
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
            fullscreenView(ROOT).check((view, missing) -> {
                if (missing != null) throw missing;
                Rect bounds = new Rect(); assertTrue(view.getGlobalVisibleRect(bounds));
                Rect visibleWindow = new Rect(); view.getWindowVisibleDisplayFrame(visibleWindow);
                assertTrue("Fullscreen must fill the usable window width", bounds.width() >= visibleWindow.width() * .9);
                assertTrue("Fullscreen must fill the usable window height", bounds.height() >= visibleWindow.height() * .9);
            });
            fixture.collapse();
            fixture.assertFullscreenClosed();
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fixture.inline.get().getPlayer());
                assertNull(fullscreen.getPlayer()); assertPausedAt(fixture.inline.get().getPlayer(), 12_000);
                assertFalse(fixture.media.released(0)); assertEquals(1, fixture.media.createdCount());
                assertTrue(fixture.navigation.isEmpty()); assertFalse(activity.isFinishing());
            });
        }
    }

    @Test public void fullscreenNativeControlsPausePlayAndSeekWithoutCreatingAnotherPlayer() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.play();
            fixture.host.onActivity(activity -> {
                fixture.media.player(0).pause(); fixture.media.player(0).seekTo(5_000);
                fixture.inline.get().showController();
            });
            PlayerView fullscreen = fixture.expand();
            nativeControl(androidx.media3.ui.R.id.exo_ffwd).perform(click());
            fixture.host.onActivity(activity -> assertPausedAt(fullscreen.getPlayer(), 15_000));
            nativeControl(androidx.media3.ui.R.id.exo_rew).perform(click());
            fixture.host.onActivity(activity -> assertPausedAt(fullscreen.getPlayer(), 5_000));
            nativeControl(androidx.media3.ui.R.id.exo_progress).check(matches(isDisplayed()));
            nativeControl(androidx.media3.ui.R.id.exo_play_pause).perform(click());
            fixture.host.onActivity(activity -> {
                assertTrue(fullscreen.getPlayer().isPlaying()); fullscreen.showController();
            });
            nativeControl(androidx.media3.ui.R.id.exo_play_pause).perform(click());
            fixture.host.onActivity(activity -> {
                assertFalse(fullscreen.getPlayer().isPlaying());
                assertFalse(fullscreen.getPlayer().getPlayWhenReady());
                assertSame(fixture.media.player(0), fullscreen.getPlayer());
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
        }
    }

    @Test public void hardwareBackReturnsRunningVideoToCardWithoutClosingChat() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.play();
            fixture.host.onActivity(activity -> {
                fixture.media.player(0).seekTo(17_000); fixture.inline.get().showController();
            });
            PlayerView fullscreen = fixture.expand();
            fixture.host.onActivity(activity -> assertTrue(fullscreen.getPlayer().isPlaying()));
            fixture.pressHardwareBack();
            fixture.assertFullscreenClosed();
            fixture.host.onActivity(activity -> {
                Player player = fixture.inline.get().getPlayer();
                assertSame(fixture.media.player(0), player); assertTrue(player.isPlaying());
                assertTrue(player.getCurrentPosition() >= 17_000); assertNull(fullscreen.getPlayer());
                assertFalse(activity.isFinishing()); assertFalse(fixture.media.released(0));
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
        }
    }

    @Test public void backgroundingClosesFullscreenReleasesAndRequiresExplicitResume() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.play();
            fixture.host.onActivity(activity -> {
                fixture.media.player(0).pause(); fixture.media.player(0).seekTo(8_000);
                fixture.inline.get().showController();
            });
            PlayerView fullscreen = fixture.expand();
            fixture.host.moveToState(Lifecycle.State.CREATED);
            fixture.host.onActivity(activity -> {
                assertTrue(fixture.media.released(0)); assertNull(fixture.inline.get().getPlayer());
                assertNull(fullscreen.getPlayer());
            });
            fixture.host.moveToState(Lifecycle.State.RESUMED);
            fixture.assertFullscreenClosed();
            fixture.host.onActivity(activity -> {
                assertNull("Returning must not restart audio", fixture.inline.get().getPlayer());
                assertEquals(1, fixture.media.createdCount());
            });
            fixture.play();
            fixture.host.onActivity(activity -> {
                Player player = fixture.inline.get().getPlayer();
                assertEquals(2, fixture.media.createdCount()); assertTrue(player.isPlaying());
                assertTrue(player.getCurrentPosition() >= 8_000); assertTrue(fixture.navigation.isEmpty());
            });
        }
    }

    @Test public void removingParentAnswerClosesFullscreenAndReleasesPlayback() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.play(); PlayerView fullscreen = fixture.expand();
            fixture.host.onActivity(activity -> fixture.screen.get().content.removeView(fixture.card.get()));
            await(() -> {
                AtomicBoolean released = new AtomicBoolean();
                fixture.host.onActivity(activity -> released.set(fixture.media.released(0)));
                return released.get();
            }, "Removing the answer did not release fullscreen playback");
            fixture.assertFullscreenClosed();
            fixture.host.onActivity(activity -> {
                assertNull(fullscreen.getPlayer()); assertNull(fixture.inline.get().getPlayer());
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
        }
    }

    @Test public void fullscreenStaysPlayingWhileUnderlyingCardIsScrolledAway() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.host.onActivity(activity -> {
                View filler = new View(activity);
                fixture.screen.get().content.addView(filler,
                        new ViewGroup.LayoutParams(-1, DesignUi.dp(activity, 1600)));
            });
            fixture.play(); PlayerView fullscreen = fixture.expand();
            fixture.host.onActivity(activity -> fixture.screen.get().scroll.scrollTo(0, fixture.screen.get().content.getHeight()));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fullscreen.getPlayer()); assertTrue(fullscreen.getPlayer().isPlaying());
                assertFalse(fixture.media.released(0)); assertEquals(1, fixture.media.createdCount());
            });
            fixture.collapse();
            await(() -> {
                AtomicBoolean released = new AtomicBoolean();
                fixture.host.onActivity(activity -> released.set(fixture.media.released(0)));
                return released.get();
            }, "Offscreen card must release after collapsing fullscreen");
        }
    }

    @Test public void sameFrameAnswerReparentKeepsFullscreenAndPlayerIdentity() throws Exception {
        try (Fixture fixture = new Fixture()) {
            fixture.play(); PlayerView fullscreen = fixture.expand();
            fixture.host.onActivity(activity -> {
                fixture.media.player(0).pause(); fixture.media.player(0).seekTo(11_000);
                ViewGroup previousParent = (ViewGroup) fixture.card.get().getParent();
                fixture.screen.set(DesignUi.screen(activity));
                previousParent.removeView(fixture.card.get());
                DesignUi.add(fixture.screen.get().content, fixture.card.get(), 0);
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            fullscreenView(ROOT).check(matches(isDisplayed()));
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fullscreen.getPlayer());
                assertPausedAt(fullscreen.getPlayer(), 11_000); assertFalse(fixture.media.released(0));
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
            fixture.collapse();
            fixture.assertFullscreenClosed();
            fixture.awaitHostCardReady();
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fixture.inline.get().getPlayer());
                assertPausedAt(fixture.inline.get().getPlayer(), 11_000);
            });
        }
    }

    @Test public void expandingWithComposerKeyboardOpenUsesFullWindowAndReturnsToUsableCard() throws Exception {
        try (Fixture fixture = new Fixture()) {
            AtomicReference<EditText> composer = new AtomicReference<>();
            fixture.host.onActivity(activity -> {
                EditText input = new EditText(activity);
                input.setTag("fullscreen-fixture-composer"); input.setSingleLine(true);
                input.setHint("질문 입력"); composer.set(input);
                DesignUi.add(fixture.screen.get().content, input, 12);
            });
            fixture.play();
            fixture.host.onActivity(activity -> {
                fixture.media.player(0).pause(); fixture.media.player(0).seekTo(9_000);
            });
            // Seed deterministic text independently of the installed Korean/English IME layout;
            // the focused input and the real keyboard visibility are still verified below.
            onView(withTagValue(is("fullscreen-fixture-composer"))).perform(scrollTo(), click(), replaceText("question"));
            fixture.host.onActivity(activity -> {
                // Request the real IME, rather than substituting a view or mocking keyboard state.
                composer.get().requestFocus();
                InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                keyboard.showSoftInput(composer.get(), InputMethodManager.SHOW_IMPLICIT);
                new WindowInsetsControllerCompat(activity.getWindow(), composer.get()).show(WindowInsetsCompat.Type.ime());
            });
            await(() -> {
                AtomicBoolean visible = new AtomicBoolean();
                fixture.host.onActivity(activity -> {
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(composer.get());
                    visible.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime()));
                });
                return visible.get();
            }, "Composer IME did not become visible before expanding the video");
            PlayerView fullscreen = fixture.expand();
            await(() -> {
                AtomicBoolean usable = new AtomicBoolean();
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(fullscreen);
                    Rect bounds = new Rect(); Rect visibleWindow = new Rect();
                    fullscreen.getWindowVisibleDisplayFrame(visibleWindow);
                    usable.set(insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime())
                            && fullscreen.getGlobalVisibleRect(bounds)
                            && bounds.height() >= visibleWindow.height() * .9);
                });
                return usable.get();
            }, "Fullscreen remained obstructed or resized by the composer keyboard");
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fullscreen.getPlayer()); assertPausedAt(fullscreen.getPlayer(), 9_000);
                assertEquals(1, fixture.media.createdCount()); assertTrue(fixture.navigation.isEmpty());
            });
            fixture.collapse();
            fixture.assertFullscreenClosed();
            onView(withTagValue(is(EXPAND))).check(matches(isDisplayed()));
            fixture.host.onActivity(activity -> {
                assertSame(fixture.media.player(0), fixture.inline.get().getPlayer());
                assertPausedAt(fixture.inline.get().getPlayer(), 9_000); assertFalse(activity.isFinishing());
                assertEquals("question", composer.get().getText().toString());
            });
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        final InlineVideoTestFixture media = new InlineVideoTestFixture();
        final AtomicReference<DesignUi.Screen> screen = new AtomicReference<>();
        final AtomicReference<View> card = new AtomicReference<>();
        final AtomicReference<PlayerView> inline = new AtomicReference<>();
        final AtomicReference<View> hostDecor = new AtomicReference<>();
        final AtomicReference<MainActivity> hostActivity = new AtomicReference<>();
        final AtomicReference<PlayerView> fullscreen = new AtomicReference<>();
        final List<Intent> navigation = new ArrayList<>();

        Fixture() {
            host.onActivity(activity -> {
                Context context = new ContextWrapper(activity) {
                    @Override public void startActivity(Intent intent) { navigation.add(intent); }
                };
                screen.set(DesignUi.screen(activity));
                hostDecor.set(activity.getWindow().getDecorView());
                hostActivity.set(activity);
                ExerciseGuides guides = ExerciseGuides.parse(JsonParser.parseString(FIXTURE).getAsJsonObject());
                card.set(media.video(context, guides.exercises.get(0), 0));
                DesignUi.add(screen.get().content, card.get(), 0);
                inline.set(card.get().findViewWithTag(INLINE)); assertNotNull(inline.get());
            });
        }

        void play() throws Exception {
            onView(withTagValue(is("exercise-guide-video-0"))).perform(scrollTo());
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                host.onActivity(activity -> {
                    View preview = card.get().findViewWithTag("exercise-guide-video-0");
                    Rect bounds = new Rect();
                    ready.set(activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
                            && activity.hasWindowFocus() && card.get().isAttachedToWindow()
                            && card.get().isShown() && card.get().getWindowVisibility() == View.VISIBLE
                            && preview.isShown() && preview.getWindowVisibility() == View.VISIBLE
                            && preview.getGlobalVisibleRect(bounds) && bounds.height() >= DesignUi.dp(activity, 48));
                });
                return ready.get();
            }, "Playback card did not become visible/resumed");
            awaitStableTouchTarget(card.get().findViewWithTag("exercise-guide-video-0"), true);
            onView(withTagValue(is("exercise-guide-video-0"))).perform(click());
            host.onActivity(activity -> assertNotNull(inline.get().getPlayer()));
        }

        PlayerView expand() throws Exception {
            host.onActivity(activity -> inline.get().showController());
            onView(withTagValue(is(EXPAND))).perform(scrollTo());
            // The keyboard case deliberately keeps the real IME open here. Its animation and
            // the target's geometry must settle, but hidden IME is not an expansion precondition.
            awaitStableTouchTarget(card.get().findViewWithTag(EXPAND), false);
            onView(withTagValue(is(EXPAND))).check(matches(isDisplayed())).perform(click());
            ExerciseVideoFullscreenSystemPrompt.acknowledgeFirstUseEducation();
            AtomicReference<PlayerView> fullscreen = new AtomicReference<>();
            fullscreenView(FULLSCREEN).check((view, missing) -> {
                if (missing != null) throw missing;
                assertTrue(view instanceof PlayerView); fullscreen.set((PlayerView) view);
            });
            this.fullscreen.set(fullscreen.get());
            // A device may omit first-use education after the helper's bounded wait; expose
            // native controls again if their normal timeout elapsed during that OS check.
            host.onActivity(activity -> fullscreen.get().showController());
            awaitStableTouchTarget(fullscreen.get().findViewWithTag(COLLAPSE), true);
            return fullscreen.get();
        }

        void collapse() throws Exception {
            awaitStableTouchTarget(fullscreen.get().findViewWithTag(COLLAPSE), true);
            fullscreenView(COLLAPSE).check(matches(isDisplayed())).perform(click());
        }

        void pressHardwareBack() throws Exception {
            PlayerView expanded = fullscreen.get();
            awaitStableTouchTarget(expanded.findViewWithTag(COLLAPSE), true);
            host.onActivity(activity -> {
                assertTrue(activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED));
                assertFalse(activity.isFinishing()); assertTrue(expanded.isAttachedToWindow());
                assertTrue(expanded.hasWindowFocus()); assertTrue(expanded.getRootView().hasWindowFocus());
            });
            // Use the platform's synchronous physical-key injection, with a keyboard source and
            // one paired DOWN/UP. Older Espresso constructs source-unknown Back events. Do not
            // retry, directly cancel the Dialog, or invoke its back callback from the test.
            long downTime = SystemClock.uptimeMillis();
            InstrumentationRegistry.getInstrumentation().sendKeySync(new KeyEvent(downTime, downTime,
                    KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0, KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY, InputDevice.SOURCE_KEYBOARD));
            InstrumentationRegistry.getInstrumentation().sendKeySync(new KeyEvent(downTime, SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0, KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY, InputDevice.SOURCE_KEYBOARD));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }

        void assertFullscreenClosed() throws Exception {
            await(() -> {
                AtomicBoolean focused = new AtomicBoolean();
                host.onActivity(activity -> focused.set(activity.hasWindowFocus()));
                return focused.get();
            }, "Chat window did not regain focus after fullscreen was dismissed");
            // A dismissed Dialog no longer has a matching fullscreen root. Verify absence in
            // the now-focused, explicitly selected host window instead of Espresso's default root.
            onView(withTagValue(is(ROOT))).inRoot(withDecorView(is(hostDecor.get()))).check(doesNotExist());
        }

        void awaitHostCardReady() throws Exception {
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                host.onActivity(activity -> {
                    Rect bounds = new Rect();
                    ready.set(activity.hasWindowFocus() && card.get().isAttachedToWindow()
                            && card.get().isShown() && card.get().getWindowVisibility() == View.VISIBLE
                            && card.get().getWidth() > 0 && card.get().getHeight() > 0
                            && card.get().getGlobalVisibleRect(bounds) && bounds.height() >= DesignUi.dp(activity, 48));
                });
                return ready.get();
            }, "Restored chat card did not regain visible geometry and window focus");
        }

        @Override public void close() {
            // A focused composer can request the IME again after collapsing. Clean up this
            // fixture's own keyboard before destroying it; do not leak it into the next case.
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                MainActivity activity = hostActivity.get();
                if (activity == null || activity.isDestroyed()) return;
                InputMethodManager keyboard = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (keyboard != null) keyboard.hideSoftInputFromWindow(hostDecor.get().getWindowToken(), 0);
            });
            host.close();
        }
    }

    private static void awaitStableTouchTarget(View target, boolean requireHiddenIme) throws Exception {
        assertNotNull("Interaction target must exist", target);
        AtomicReference<View> root = new AtomicReference<>();
        Set<WindowInsetsAnimationCompat> running = new HashSet<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            root.set(target.getRootView());
            ViewCompat.setWindowInsetsAnimationCallback(root.get(), new WindowInsetsAnimationCompat.Callback(
                    WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                @Override public void onPrepare(WindowInsetsAnimationCompat animation) { running.add(animation); }
                @Override public WindowInsetsCompat onProgress(WindowInsetsCompat insets,
                        List<WindowInsetsAnimationCompat> animations) {
                    running.clear(); running.addAll(animations); return insets;
                }
                @Override public void onEnd(WindowInsetsAnimationCompat animation) { running.remove(animation); }
            });
        });
        Rect priorBounds = new Rect(); Rect priorWindow = new Rect(); int[] stableSamples = {0};
        try {
            await(() -> {
                AtomicBoolean ready = new AtomicBoolean();
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    Rect bounds = new Rect(); Rect window = new Rect();
                    target.getWindowVisibleDisplayFrame(window);
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(target);
                    boolean usable = target.isAttachedToWindow() && target.isShown() && target.hasWindowFocus()
                            && target.getWindowVisibility() == View.VISIBLE && target.isEnabled() && target.isClickable()
                            && !target.isLayoutRequested() && !root.get().isLayoutRequested() && running.isEmpty()
                            && target.getAlpha() == 1f && target.getGlobalVisibleRect(bounds)
                            && bounds.width() >= target.getWidth() && bounds.height() >= target.getHeight()
                            && window.contains(bounds.centerX(), bounds.centerY())
                            && (!requireHiddenIme || (insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime())));
                    if (!usable) stableSamples[0] = 0;
                    else if (bounds.equals(priorBounds) && window.equals(priorWindow)) stableSamples[0]++;
                    else stableSamples[0] = 1;
                    priorBounds.set(bounds); priorWindow.set(window);
                    // Multiple independent traversals must agree. A focused window can still be
                    // resizing for IME/system-bar insets when Espresso calculates click coordinates.
                    ready.set(stableSamples[0] >= 3);
                });
                return ready.get();
            }, "Touch target/window geometry or inset animation did not settle: " + target.getTag());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    ViewCompat.setWindowInsetsAnimationCallback(root.get(), null));
        }
    }

    private static androidx.test.espresso.ViewInteraction nativeControl(int id) {
        return onView(allOf(withId(id), isDescendantOfA(withTagValue(is(FULLSCREEN)))))
                .inRoot(withDecorView(hasDescendant(withTagValue(is(ROOT)))));
    }

    private static androidx.test.espresso.ViewInteraction fullscreenView(String tag) {
        return onView(withTagValue(is(tag)))
                .inRoot(withDecorView(hasDescendant(withTagValue(is(ROOT)))));
    }

    private static void assertPausedAt(Player player, long position) {
        assertNotNull(player); assertEquals(Player.STATE_READY, player.getPlaybackState());
        assertFalse(player.isPlaying()); assertFalse(player.getPlayWhenReady());
        assertEquals(position, player.getCurrentPosition());
    }

    private interface Condition { boolean met(); }
    private static void await(Condition condition, String message) throws InterruptedException {
        long end = android.os.SystemClock.elapsedRealtime() + 5_000;
        while (android.os.SystemClock.elapsedRealtime() < end) {
            if (condition.met()) return;
            Thread.sleep(100);
        }
        fail(message);
    }
}
