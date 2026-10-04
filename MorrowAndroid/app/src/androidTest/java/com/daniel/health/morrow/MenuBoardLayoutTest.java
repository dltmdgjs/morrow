package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ScrollView;
import androidx.core.content.FileProvider;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.remote.MenuBoardComparisonResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** New, signed-out .e2e fixtures only: no GPS, Maps, camera launch, provider call or account writes. */
@RunWith(AndroidJUnit4.class)
public final class MenuBoardLayoutTest {
    @Before public void requireIsolatedSignedOutApp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(HealthGateway.get(context).hasSession());
        assertFalse(HealthGateway.get(context).hasMenuComparisonConsent());
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void manualMenusNeedReviewAndEditingInvalidatesReview() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            onView(tag("menu-board-compare")).perform(scrollTo()).check(matches(isNotEnabled()));
            setNames(host, "닭구이 정식\n버섯 비빔밥");
            if (captureRequested()) {
                host.onActivity(activity -> {
                    ScrollView scroll = findScroll(activity.getWindow().getDecorView());
                    assertNotNull(scroll); scroll.scrollTo(0, 0);
                });
                captureFixture("menu-board-form.png");
            }
            onView(tag("menu-board-confirmed")).perform(scrollTo(), click());
            onView(tag("menu-board-compare")).perform(scrollTo()).check(matches(isEnabled()));
            host.onActivity(activity -> {
                state(activity).edit("닭구이 정식\n콩나물 비빔밥");
                assertFalse(state(activity).confirmed); assertNull(state(activity).request); assertNull(state(activity).result);
            });
            onView(tag("menu-board-compare")).perform(scrollTo()).check(matches(isNotEnabled()));
        }
    }

    @Test public void editorRetainsNewlinesAndNeverStoresMenuTextInHierarchyState() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            onView(tag("menu-board-names")).perform(scrollTo(), replaceText("닭구이\n"));
            host.onActivity(activity -> {
                assertEquals("닭구이\n", state(activity).draft);
                View input = findTag(activity.getWindow().getDecorView(), "menu-board-names");
                assertFalse(input.isSaveEnabled());
            });
            setNames(host, "닭구이\n버섯 비빔밥");
            host.recreate();
            host.onActivity(activity -> {
                assertEquals("닭구이\n버섯 비빔밥", state(activity).draft);
                assertNull(state(activity).request); assertNull(state(activity).result);
            });
        }
    }

    @Test public void rejectingThePerSubmissionDisclosureSendsNothingAndKeepsDraft() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            setNames(host, "닭구이 정식\n버섯 비빔밥");
            onView(tag("menu-board-confirmed")).perform(scrollTo(), click());
            onView(tag("menu-board-compare")).perform(scrollTo(), click());
            onView(withText("메뉴명과 기록 비교")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("이번 비교에만 적용"))).inRoot(isDialog()).check(matches(isDisplayed()));
            captureFixture("menu-board-disclosure.png");
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> { assertNull(state(activity).request); assertNull(state(activity).result); assertTrue(state(activity).confirmed); });
            assertFalse(HealthGateway.get(InstrumentationRegistry.getInstrumentation().getTargetContext()).hasMenuComparisonConsent());
        }
    }

    @Test public void photoSelectionExplainsOwnPhotoAndDoesNotOpenPickerUntilConsent() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            onView(tag("menu-board-photo")).perform(scrollTo(), click());
            onView(withText("직접 촬영한 메뉴판")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("지도 앱 캡처나 타인이 게시한 사진"))).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> { assertFalse(state(activity).mediaPending); assertNull(state(activity).capture); assertNull(state(activity).request); });
        }
    }

    @Test public void invalidMetadataAndDuplicateNamesShowInputErrorWithoutComparison() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            for (String invalid : new String[]{"https://example.com/menu", "test@example.com", "010-1234-5678", "비빔밥\n비빔밥"}) {
                setNames(host, invalid);
                onView(tag("menu-board-compare")).perform(scrollTo()).check(matches(isNotEnabled()));
                host.onActivity(activity -> { assertFalse(state(activity).confirmed); assertNull(state(activity).request); });
            }
        }
    }

    @Test public void syntheticSelectionUsesClientNameAndNeverDisplaysUnknownNutritionAsZero() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            setNames(host, "닭구이 정식\n버섯 비빔밥");
            host.onActivity(activity -> {
                MenuBoardActivity.MenuBoardState state = state(activity);
                state.confirmed = true;
                state.submitted = Arrays.asList("닭구이 정식", "버섯 비빔밥");
                state.result = MenuBoardComparisonResult.parse(response(), 2); state.stage = MenuBoardActivity.Stage.COMPLETE; state.emit();
                assertNotNull(findText(activity.getWindow().getDecorView(), "버섯 비빔밥"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴명 기준 참고 · 1순위"));
                assertNull(findText(activity.getWindow().getDecorView(), "열량 0 kcal")); assertNull(state.request);
            });
            onView(tag("menu-board-selection")).perform(scrollTo());
            captureFixture("menu-board-result.png");
        }
    }

    @Test public void backgroundingStopsPendingWorkAndKeepsManualInput() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            setNames(host, "닭구이 정식");
            host.onActivity(activity -> { state(activity).stage = MenuBoardActivity.Stage.COMPARING; state(activity).emit(); });
            host.moveToState(Lifecycle.State.CREATED);
            host.moveToState(Lifecycle.State.RESUMED);
            host.onActivity(activity -> {
                assertEquals(MenuBoardActivity.Stage.STOPPED, state(activity).stage);
                assertEquals("닭구이 정식", state(activity).draft); assertNull(state(activity).request);
            });
        }
    }

    @Test public void pendingPhotoLocksEditorAndRejectsWrongOrStaleMediaResult() {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            setNames(host, "닭구이 정식");
            host.onActivity(activity -> {
                MenuBoardActivity.MenuBoardState state = state(activity);
                HealthGateway gateway = HealthGateway.get(activity);
                state.beginMedia(MenuBoardActivity.Media.PICKER);
                assertFalse(findTag(activity.getWindow().getDecorView(), "menu-board-names").isEnabled());
                assertFalse(state.acceptMedia(MenuBoardActivity.Media.CAMERA, gateway));
                state.edit("버섯 비빔밥");
                assertFalse(state.acceptMedia(MenuBoardActivity.Media.PICKER, gateway));
                assertEquals("버섯 비빔밥", state.draft);
                state.beginMedia(MenuBoardActivity.Media.PICKER);
                assertTrue(state.acceptMedia(MenuBoardActivity.Media.PICKER, gateway));
                assertFalse(state.acceptMedia(MenuBoardActivity.Media.PICKER, gateway));
                assertNull(state.request);
            });
        }
    }

    @Test public void oversizedEditorValueAndOldPhotoCleanupStayBounded() throws Exception {
        try (ActivityScenario<MenuBoardActivity> host = launch()) {
            host.onActivity(activity -> {
                MenuBoardActivity.MenuBoardState state = state(activity);
                char[] text = new char[2500]; Arrays.fill(text, '가'); state.edit(new String(text));
                TextView input = (TextView) findTag(activity.getWindow().getDecorView(), "menu-board-names");
                assertEquals(2000, input.length()); assertNull(state.request);
                File directory = new File(activity.getCacheDir(), "menu-board-captures");
                assertTrue(directory.exists() || directory.mkdirs());
                File old = null, fresh = null, other = null;
                try {
                    old = File.createTempFile("capture-", ".jpg", directory);
                    fresh = File.createTempFile("capture-", ".jpg", directory);
                    other = File.createTempFile("fixture-", ".jpg", directory);
                    assertTrue(old.setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000));
                    assertTrue(other.setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000));
                    state.cleanOldCaptures();
                    assertFalse(old.exists()); assertTrue(fresh.exists()); assertTrue(other.exists());
                    state.capture = fresh; state.stage = MenuBoardActivity.Stage.READING; state.emit();
                    assertTrue(findTag(activity.getWindow().getDecorView(), "menu-board-stop").performClick());
                    assertEquals(MenuBoardActivity.Stage.STOPPED, state.stage);
                    assertNull(state.capture); assertFalse(fresh.exists());
                } catch (java.io.IOException error) { throw new AssertionError(error); }
                finally {
                    if (old != null && old.exists()) old.delete();
                    if (fresh != null) fresh.delete();
                    if (other != null) other.delete();
                }
            });
        }
    }

    @Test public void fileProviderIsRestrictedToTemporaryCameraDirectory() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = new File(context.getCacheDir(), "menu-board-captures");
        assertTrue(directory.exists() || directory.mkdirs());
        File photo = File.createTempFile("fixture-", ".jpg", directory);
        try {
            Uri uri = FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".menu-board.files", photo);
            assertEquals("content", uri.getScheme());
            try {
                FileProvider.getUriForFile(context, BuildConfig.APPLICATION_ID + ".menu-board.files", new File(context.getFilesDir(), "private-file"));
                fail("Private session area must not be exposed");
            } catch (IllegalArgumentException expected) { }
        } finally { assertTrue(photo.delete()); }
    }

    private ActivityScenario<MenuBoardActivity> launch() {
        return ActivityScenario.launch(new Intent(InstrumentationRegistry.getInstrumentation().getTargetContext(), MenuBoardActivity.class));
    }
    private boolean captureRequested() {
        return "true".equals(InstrumentationRegistry.getArguments().getString("captureMenuBoard"));
    }
    private void captureFixture(String name) {
        if (!captureRequested()) return;
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        File directory = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null), "menu-board-verification");
        assertTrue(directory.exists() || directory.mkdirs());
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (java.io.IOException error) { throw new AssertionError(error); }
        finally { screenshot.recycle(); }
    }
    private static ScrollView findScroll(View root) {
        if (root instanceof ScrollView) return (ScrollView) root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            ScrollView found = findScroll(((ViewGroup) root).getChildAt(index)); if (found != null) return found;
        }
        return null;
    }
    private void setNames(ActivityScenario<MenuBoardActivity> host, String names) { host.onActivity(activity -> state(activity).edit(names)); }
    private MenuBoardActivity.MenuBoardState state(MenuBoardActivity activity) { return new ViewModelProvider(activity).get(MenuBoardActivity.MenuBoardState.class); }
    private org.hamcrest.Matcher<View> tag(String tag) { return withTagValue(is((Object) tag)); }
    private static View findTag(View root, String tag) {
        if (tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            View found = findTag(((ViewGroup) root).getChildAt(index), tag); if (found != null) return found;
        }
        return null;
    }
    private static TextView findText(View root, String text) {
        if (root instanceof TextView && text.equals(((TextView) root).getText().toString())) return (TextView) root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            TextView found = findText(((ViewGroup) root).getChildAt(index), text); if (found != null) return found;
        }
        return null;
    }
    private static JsonObject response() {
        JsonObject body = new JsonObject(); body.addProperty("status", "COMPARED"); body.addProperty("inputMenuCount", 2); body.addProperty("comparedMenuCount", 2);
        JsonObject option = new JsonObject(); option.addProperty("menuIndex", 1); option.addProperty("comparisonBasis", "MENU_NAME");
        JsonArray reasons = new JsonArray(); reasons.add("화면 검증용 설명 · 실제 추천 아님"); option.add("reasons", reasons);
        JsonArray limits = new JsonArray(); limits.add("영양 수치·분량 미확인"); option.add("limitations", limits);
        JsonArray selections = new JsonArray(); selections.add(option); body.add("selections", selections); return body;
    }
}
