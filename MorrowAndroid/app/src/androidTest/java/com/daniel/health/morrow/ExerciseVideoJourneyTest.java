package com.daniel.health.morrow;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.view.View;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.ExerciseGuides;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** Offline navigation and failure tests. Real playback is verified separately, not inferred here. */
@RunWith(AndroidJUnit4.class)
public final class ExerciseVideoJourneyTest {
    @Test public void playerIsPrivateToTheAppAndItsIntentDoesNotAddressABrowser() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ExerciseGuides.Exercise exercise = ExerciseGuides.parse(JsonParser.parseString(
                "{\"status\":\"READY\",\"exercises\":[{\"title\":\"화면 검증용 자세\","
                        + "\"videoUrl\":\"https://example.org/fixture.mp4\"}]}").getAsJsonObject()).exercises.get(0);
        Intent intent = ExerciseVideoActivity.intent(context, exercise);
        assertEquals(new ComponentName(context, ExerciseVideoActivity.class), intent.getComponent());
        assertFalse(intent.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertNotEquals(Intent.ACTION_VIEW, intent.getAction()); assertNull(intent.getData());
        assertEquals(exercise.videoUrl, intent.getStringExtra(ExerciseVideoActivity.EXTRA_VIDEO_URL));
        ActivityInfo activity = context.getPackageManager().getActivityInfo(intent.getComponent(), 0);
        assertFalse("The player must not be an externally exported URL receiver", activity.exported);
    }

    @Test public void invalidVideoAddressStaysInTheAppAndDoesNotOfferNetworkRetry() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent invalid = new Intent(context, ExerciseVideoActivity.class)
                .putExtra(ExerciseVideoActivity.EXTRA_VIDEO_URL, "https://openapi.kspo.or.kr/web/video/")
                .putExtra(ExerciseVideoActivity.EXTRA_TITLE, "검증용 잘못된 주소");
        try (ActivityScenario<ExerciseVideoActivity> scenario = ActivityScenario.launch(invalid)) {
            onView(withText("재생할 수 없는 영상 주소입니다.")).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                View error = activity.getWindow().getDecorView().findViewWithTag("exercise-video-error");
                assertNotNull(error); assertEquals(View.VISIBLE, error.getVisibility());
                View retry = activity.getWindow().getDecorView().findViewWithTag("exercise-video-retry");
                assertTrue(retry == null || retry.getVisibility() != View.VISIBLE);
                PlayerView player = activity.getWindow().getDecorView().findViewWithTag("exercise-video-player");
                assertNotNull(player); assertNull("Invalid URLs must not start a media request", player.getPlayer());
                View back = activity.getWindow().getDecorView().findViewWithTag("exercise-video-back");
                assertNotNull(back); assertTrue(back.isClickable());
                assertNotNull(back.getContentDescription()); assertFalse(activity.isFinishing());
            });
            scenario.recreate();
            onView(withText("재생할 수 없는 영상 주소입니다.")).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                activity.getWindow().getDecorView().findViewWithTag("exercise-video-back").performClick();
                assertTrue(activity.isFinishing());
            });
        }
    }
}
