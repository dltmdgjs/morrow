package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import okhttp3.Request;
import okio.Timeout;

/** Labeled synthetic rendering/decoder fixtures. PhotoSource is controlled; no HTTP, GPS, or real recommendation. */
@RunWith(AndroidJUnit4.class)
public final class RichDiningLayoutTest {
    private static final String BANNER = "레이아웃 검증 · 실제 식당 추천 아님";
    private static final String CONTROLLED_PANEL = "controlled-restaurant-photo";
    private static final String PHOTO_URI = "https://www.google.com/maps/place/?q=photo_layout_fixture_only";
    private static final String AUTHOR_URI = "https://maps.google.com/maps/contrib/layout_fixture_only";
    private Context consentContext;

    @Before public void requireDisposableApp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue(context.getPackageName().startsWith("com.daniel.health.morrow.e2e"));
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        consentContext = context;
        assertTrue("Reset only the guarded disposable app's nearby disclosure", new NearbyLocationConsent(context).revoke());
    }

    @After public void clearDisposableNearbyConsent() {
        if (consentContext != null) assertTrue(new NearbyLocationConsent(consentContext).revoke());
    }

    @Test public void photoCreditsRatingAndOfficialMenusRenderWithoutRedundantRestaurantReasons() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture());
                state.consented = true; state.stage = NearbyRestaurantsActivity.Stage.RESULTS; state.revision++; state.emit();
                addBanner(activity); assertNoPhotoFetch(activity); assertNoLargePhotoControls(activity);
            });
            readable("반경 1.5km · 거리·평점 참고 순");
            readable("사진 제공 · 검증용 사진 제공자");
            readable("★ 4.7 · Google 리뷰 127개");
            readable("목표·기록 참고 메뉴");
            // Legacy restaurant-level reasons are not a second recommendation panel.
            // Verified menu facts and menu-specific explanations remain the result surface.
            onView(withText("• 검증용 이유: 출처에 있는 1회 분량과 입력한 목표를 비교한 예시입니다."))
                    .check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            readable("열량 630 kcal");
            navigateCard("다음 식당", "2 / 2");
            readable("평점 정보 없음 · 리뷰 수 미확인");
            readable("주변 식당 후보");
            host.onActivity(RichDiningLayoutTest::assertNoPhotoFetch);
            navigateCard("이전 식당", "1 / 2");
            onView(allOf(withText("사진 제공 · 검증용 사진 제공자"), isClickable())).perform(revealPhysicalTarget(), click());
            onView(withText("사진 제공자 정보")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            host.onActivity(RichDiningLayoutTest::assertNoPhotoFetch);
            captureIfRequested(host);
        }
    }

    @Test public void syntheticImageDecodeRunsOffMainAndBoundsPixelsAndBytes() throws Exception {
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Bitmap source = Bitmap.createBitmap(2400, 1600, Bitmap.Config.RGB_565);
        source.eraseColor(Color.rgb(65, 95, 145));
        byte[] encoded;
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, output)); encoded = output.toByteArray();
        } finally { source.recycle(); }
        try {
            Bitmap decoded = worker.submit(() -> {
                assertNotEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper());
                return RestaurantPhotoPanel.decode(encoded);
            }).get(10, TimeUnit.SECONDS);
            assertNotNull(decoded);
            try { assertTrue((long) decoded.getWidth() * decoded.getHeight() <= 2_000_000); }
            finally { decoded.recycle(); }
            assertNull(worker.submit(() -> RestaurantPhotoPanel.decode(new byte[1_048_577])).get(5, TimeUnit.SECONDS));
            assertNull(worker.submit(() -> RestaurantPhotoPanel.decode(new byte[]{1, 2, 3})).get(5, TimeUnit.SECONDS));
        } finally { worker.shutdownNow(); }
    }

    @Test public void controlledPhotoSuccessFailureSessionAndStopNeverEraseRestaurantResults() throws Exception {
        ControlledPhotos source = new ControlledPhotos();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        final RestaurantPhotoPanel[] panel = {null};
        final AtomicBoolean ownerActive = new AtomicBoolean(false);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture());
                state.consented = true; state.stage = NearbyRestaurantsActivity.Stage.RESULTS; state.revision++; state.emit();
                addBanner(activity);
                panel[0] = replaceWithControlledPanel(activity, source, worker, ownerActive::get,
                        (title, url) -> confirmFixturePhotoExternal(activity, title, url));
                assertNotNull(panel[0]); assertEquals(0, source.requests);
            });
            scrollToPanelAndLoad(host, panel[0], ownerActive);
            assertEquals(1, source.requests);
            byte[] image = tinySyntheticImage();
            host.onActivity(activity -> source.callback.onSuccess(image));
            awaitBitmap(host, panel[0], true);
            host.onActivity(activity -> {
                assertResultIntact(activity); assertNoLargePhotoControls(activity);
                panel[0].ensureLoaded(); panel[0].ensureLoaded(); assertEquals(1, source.requests);
                ImageView rendered = read(panel[0], "image", ImageView.class);
                assertTrue(rendered.isClickable());
                assertTrue(rendered.getContentDescription().toString().contains("Google Maps에서 이 사진 열기"));
            });
            onView(allOf(isAssignableFrom(ImageView.class), withContentDescription(containsString("Google Maps에서 이 사진 열기"))))
                    .perform(revealPhysicalTarget(), click());
            onView(withText("Google Maps 사진 열기")).inRoot(isDialog()).check(matches(isDisplayed()));
            // Cancel the confirmation: fixtures never launch Google Maps or a browser.
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            source.sessionActive.set(false);
            awaitBitmap(host, panel[0], false);
            host.onActivity(activity -> {
                assertResultIntact(activity); panel[0].ensureLoaded(); panel[0].ensureLoaded();
                assertEquals("Session invalidation must not start an automatic retry", 1, source.requests);
            });
            source.sessionActive.set(true);
            onView(allOf(withText("사진 다시 보기"), isClickable())).perform(scrollTo(), click());
            assertEquals(2, source.requests);
            host.onActivity(activity -> source.callback.onError(new ApiError(503, "FIXTURE_FAILURE", "검증용 사진 실패")));
            readable("사진을 불러오지 못했어요. 다시 확인해 주세요.");
            host.onActivity(activity -> {
                assertResultIntact(activity); assertNull(read(panel[0], "bitmap", Bitmap.class));
                panel[0].ensureLoaded(); panel[0].ensureLoaded();
                assertEquals("A failed visible display must not loop automatically", 2, source.requests);
            });
            onView(allOf(withText("사진 다시 보기"), isClickable())).perform(scrollTo(), click());
            assertEquals(3, source.requests);
            FixtureCall pending = source.call;
            HealthGateway.Callback<byte[]> late = source.callback;
            ownerActive.set(false); host.moveToState(Lifecycle.State.STARTED);
            assertTrue("Pausing without stopping must cancel a pending photo request", pending.cancelled);
            host.onActivity(activity -> {
                late.onSuccess(image);
                assertNull("A paused callback must not display a photo", read(panel[0], "bitmap", Bitmap.class));
            });
            ownerActive.set(true); host.moveToState(Lifecycle.State.RESUMED);
            awaitRequests(host, source, 4);
            host.onActivity(activity -> {
                late.onSuccess(image);
                assertSame("Resume starts a fresh request, unaffected by the paused callback", source.call, read(panel[0], "request", Call.class));
                assertNull(read(panel[0], "bitmap", Bitmap.class)); assertResultIntact(activity);
            });
            FixtureCall stopped = source.call;
            HealthGateway.Callback<byte[]> stoppedLate = source.callback;
            ownerActive.set(false); host.moveToState(Lifecycle.State.CREATED);
            assertTrue("Leaving the screen must cancel a pending photo request", stopped.cancelled);
            ownerActive.set(true); host.moveToState(Lifecycle.State.RESUMED);
            awaitRequests(host, source, 5);
            host.onActivity(activity -> {
                stoppedLate.onSuccess(image);
                assertNull("A late callback must not restore a stopped photo", read(panel[0], "bitmap", Bitmap.class));
                assertResultIntact(activity);
            });
        } finally { worker.shutdownNow(); }
    }

    @Test public void changingRestaurantCancelsItsPhotoAndIgnoresAResponseForTheRemovedCard() throws Exception {
        ControlledPhotos source = new ControlledPhotos();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        final RestaurantPhotoPanel[] oldPanel = {null};
        final AtomicBoolean ownerActive = new AtomicBoolean(false);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture());
                state.consented = true; state.stage = NearbyRestaurantsActivity.Stage.RESULTS; state.revision++; state.emit();
                addBanner(activity);
                oldPanel[0] = replaceWithControlledPanel(activity, source, worker, ownerActive::get,
                        (title, url) -> fail("Fixture must not open external services"));
                assertNotNull(oldPanel[0]); assertEquals(0, source.requests);
            });
            scrollToPanelAndLoad(host, oldPanel[0], ownerActive);
            assertEquals(1, source.requests);
            FixtureCall pending = source.call;
            HealthGateway.Callback<byte[]> late = source.callback;
            navigateCard("다음 식당", "2 / 2");
            assertTrue("Removing a card must cancel its pending photo request", pending.cancelled);
            byte[] image = tinySyntheticImage();
            host.onActivity(activity -> {
                late.onSuccess(image);
                assertNull("A photo for a removed card must never be restored", read(oldPanel[0], "bitmap", Bitmap.class));
                assertResultIntact(activity);
                NearbyRestaurantsActivity.NearbyState value = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
                assertSame(value.result.places.get(1), value.selected);
            });
            navigateCard("이전 식당", "1 / 2");
            host.onActivity(activity -> {
                assertNoPhotoFetch(activity); oldPanel[0].ensureLoaded();
                assertTrue(read(oldPanel[0], "disposed", Boolean.class));
            });
            assertEquals("Returning creates a fresh panel; the disposed panel must never load again", 1, source.requests);
        } finally { worker.shutdownNow(); }
    }

    @Test public void automaticPhotosRequireAnAttachedActiveOwnerAndNeverLoopAfterFailureOrSessionChange() throws Exception {
        ControlledPhotos selectedSource = new ControlledPhotos(), previewSource = new ControlledPhotos();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        AtomicBoolean selectedOwner = new AtomicBoolean(true), previewOwner = new AtomicBoolean(false);
        RestaurantPhotoPanel[] selected = {null}, preview = {null};
        byte[] image = tinySyntheticImage();
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                java.util.List<NearbyRestaurantsActivity.Photo> photos = NearbyRestaurantsActivity.PlacesResult.parse(fixture()).places.get(0).photos;
                selected[0] = new RestaurantPhotoPanel(activity, selectedSource, "선택된 검증용 사진", photos, worker,
                        selectedOwner::get, (title, url) -> fail("No fixture external launch"));
                preview[0] = new RestaurantPhotoPanel(activity, previewSource, "미리보기 검증용 사진", photos, worker,
                        previewOwner::get, (title, url) -> fail("No preview external launch"));
                selected[0].ensureLoaded(); preview[0].ensureLoaded();
                assertEquals("Constructor and unattached ensure calls never request photos", 0, selectedSource.requests);
                assertEquals(0, previewSource.requests);
                LinearLayout content = DesignUi.column(activity);
                content.addView(selected[0]); content.addView(preview[0]); activity.setContentView(content);
            });
            host.onActivity(activity -> {
                assertTrue(selected[0].isAttachedToWindow()); assertTrue(preview[0].isAttachedToWindow());
                selected[0].ensureLoaded(); selected[0].ensureLoaded(); preview[0].ensureLoaded();
                assertEquals("Repeated layout/resume/visibility signals share one attempt", 1, selectedSource.requests);
                assertEquals("An attached drag preview must not request its photo", 0, previewSource.requests);
                HealthGateway.Callback<byte[]> beforeClear = selectedSource.callback;
                selectedSource.callback.onError(new ApiError(503, "FIXTURE_FAILURE", "검증용 실패"));
                selected[0].ensureLoaded(); selected[0].ensureLoaded();
                assertEquals("Failure does not schedule a new automatic attempt", 1, selectedSource.requests);

                selected[0].clear(); selected[0].setVisibility(View.GONE); selected[0].ensureLoaded();
                assertEquals("A hidden panel must not start a new display", 1, selectedSource.requests);
                selected[0].setVisibility(View.VISIBLE); selected[0].ensureLoaded();
                assertEquals(2, selectedSource.requests);
                FixtureCall currentRequest = selectedSource.call;
                beforeClear.onSuccess(image);
                assertSame("A stale callback must not erase the current request", currentRequest, read(selected[0], "request", Call.class));
                assertNull(read(selected[0], "bitmap", Bitmap.class));

                selectedSource.sessionActive.set(false); selectedSource.callback.onSuccess(image);
                assertNull("An expired session response must never be decoded or displayed", read(selected[0], "bitmap", Bitmap.class));
                assertNull(read(selected[0], "decodeTask", java.util.concurrent.Future.class));
                selectedSource.sessionActive.set(true); selected[0].ensureLoaded(); selected[0].ensureLoaded();
                assertEquals("A changed session needs manual retry or a genuine new display", 2, selectedSource.requests);

                selected[0].clear(); selected[0].ensureLoaded(); assertEquals(3, selectedSource.requests);
                selectedOwner.set(false); selectedSource.callback.onSuccess(image);
                assertNull("An inactive owner's delayed response must not restore a photo", read(selected[0], "bitmap", Bitmap.class));
                selectedOwner.set(true); selected[0].ensureLoaded(); selected[0].ensureLoaded();
                assertEquals("Abandoning an inactive display permits one fresh automatic attempt on return", 4, selectedSource.requests);
                selectedOwner.set(false); selected[0].clear(); selected[0].ensureLoaded();
                assertEquals(4, selectedSource.requests);
                preview[0].ensureLoaded(); assertEquals(0, previewSource.requests);
                previewOwner.set(true); preview[0].ensureLoaded(); preview[0].ensureLoaded();
                assertEquals("The preview requests only when promoted to active owner", 1, previewSource.requests);
                FixtureCall pending = previewSource.call;
                preview[0].dispose(); assertTrue(pending.cancelled); preview[0].ensureLoaded();
                assertEquals(1, previewSource.requests);
                selected[0].dispose();
            });
        } finally { worker.shutdownNow(); }
    }

    private static RestaurantPhotoPanel replaceWithControlledPanel(NearbyRestaurantsActivity activity, ControlledPhotos source,
                                                                    ExecutorService worker, BooleanSupplier ownerActive,
                                                                    BiConsumer<String, String> openExternal) {
        NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
        for (View view : views(activity.getWindow().getDecorView())) if (view instanceof RestaurantPhotoPanel) {
            RestaurantPhotoPanel original = (RestaurantPhotoPanel) view;
            ViewGroup parent = (ViewGroup) original.getParent(); int index = parent.indexOfChild(original);
            original.dispose(); parent.removeView(original);
            RestaurantPhotoPanel panel = new RestaurantPhotoPanel(activity, source, "검증용 사진 · 실제 식당 사진 아님",
                    state.result.places.get(0).photos, worker, ownerActive, openExternal);
            panel.setTag(CONTROLLED_PANEL); panel.ensureLoaded();
            assertEquals("The constructor and unattached panel never fetch", 0, source.requests);
            parent.addView(panel, index);
            java.util.List<RestaurantPhotoPanel> registered = read(activity, "photoPanels", java.util.List.class);
            registered.remove(original); registered.add(panel); return panel;
        }
        throw new AssertionError("The fixture photo panel must exist");
    }

    private static void scrollToPanelAndLoad(ActivityScenario<NearbyRestaurantsActivity> host, RestaurantPhotoPanel panel,
                                            AtomicBoolean ownerActive) {
        onView(withTagValue(is((Object) CONTROLLED_PANEL))).perform(scrollTo());
        host.onActivity(activity -> { ownerActive.set(true); panel.ensureLoaded(); panel.ensureLoaded(); });
    }

    private static void confirmFixturePhotoExternal(NearbyRestaurantsActivity activity, String title, String url) {
        assertEquals("The image opens its individual source, not the restaurant's general Maps link", PHOTO_URI, url);
        assertEquals("Google Maps 사진 열기", title);
        try {
            Method confirm = NearbyRestaurantsActivity.class.getDeclaredMethod("confirmPhotoExternal", String.class, String.class);
            confirm.setAccessible(true); confirm.invoke(activity, title, url);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void assertNoLargePhotoControls(NearbyRestaurantsActivity activity) {
        for (View view : views(activity.getWindow().getDecorView())) if (view instanceof TextView) {
            String label = ((TextView) view).getText().toString();
            assertFalse("Initial fetch and large attribution/source buttons must be removed",
                    "사진 보기".equals(label) || "제공자 정보".equals(label) || "사진 원본 보기".equals(label)
                            || "리뷰 정책".equals(label) || "현재 위치로 다시 찾기".equals(label));
            if ("사진 제공 · 검증용 사진 제공자".equals(label)) {
                assertTrue(view.isClickable()); assertTrue(view.isFocusable());
                assertTrue(((TextView) view).getMinHeight() >= DesignUi.dp(activity, 48));
            }
        }
    }

    private static byte[] tinySyntheticImage() throws Exception {
        Bitmap value = Bitmap.createBitmap(64, 48, Bitmap.Config.RGB_565); value.eraseColor(Color.rgb(65, 95, 145));
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) { assertTrue(value.compress(Bitmap.CompressFormat.PNG, 100, out)); return out.toByteArray(); }
        finally { value.recycle(); }
    }

    private static void awaitBitmap(ActivityScenario<NearbyRestaurantsActivity> host, RestaurantPhotoPanel panel, boolean expected) {
        long deadline = SystemClock.uptimeMillis() + 5000; final boolean[] matched = {false};
        do {
            host.onActivity(activity -> matched[0] = (read(panel, "bitmap", Bitmap.class) != null) == expected);
            if (matched[0]) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Controlled photo bitmap state did not settle: expected present=" + expected);
    }

    private static void awaitRequests(ActivityScenario<NearbyRestaurantsActivity> host, ControlledPhotos source, int expected) {
        long deadline = SystemClock.uptimeMillis() + 5000; final int[] actual = {0};
        do {
            host.onActivity(activity -> actual[0] = source.requests);
            if (actual[0] == expected) return;
            assertTrue("Automatic signals must not create extra requests", actual[0] < expected);
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Visible resumed panel did not automatically request a photo: expected=" + expected + ", actual=" + actual[0]);
    }

    private static void assertResultIntact(NearbyRestaurantsActivity activity) {
        NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
        assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, state.stage); assertEquals(2, state.result.places.size());
        assertNull(state.request); assertTrue(Double.isNaN(state.latitude)); assertTrue(Double.isNaN(state.longitude));
    }

    private static <T> T read(Object target, String fieldName, Class<T> type) {
        try { Field field = target.getClass().getDeclaredField(fieldName); field.setAccessible(true); return type.cast(field.get(target)); }
        catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static final class ControlledPhotos implements RestaurantPhotoPanel.PhotoSource {
        final AtomicBoolean sessionActive = new AtomicBoolean(true);
        HealthGateway.Callback<byte[]> callback;
        FixtureCall call;
        int requests;
        @Override public Call<?> request(String name, HealthGateway.Callback<byte[]> callback) { requests++; this.callback = callback; call = new FixtureCall(); return call; }
        @Override public java.util.function.BooleanSupplier sessionValidity() { return sessionActive::get; }
    }

    private static final class FixtureCall implements Call<byte[]> {
        boolean cancelled;
        @Override public Response<byte[]> execute() { throw new AssertionError("No fixture network execution"); }
        @Override public void enqueue(Callback<byte[]> callback) { throw new AssertionError("No fixture network enqueue"); }
        @Override public boolean isExecuted() { return false; }
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isCanceled() { return cancelled; }
        @Override public Call<byte[]> clone() { return new FixtureCall(); }
        @Override public Request request() { return new Request.Builder().url("https://fixture.example.invalid/no-network").build(); }
        @Override public Timeout timeout() { return Timeout.NONE; }
    }

    private static void readable(String text) {
        onView(withText(text)).perform(scrollTo()).check(matches(isDisplayed()));
    }

    private static void navigateCard(String description, String expectedPosition) {
        onView(withContentDescription(description)).perform(scrollTo(), click());
        onView(withTagValue(is((Object) "restaurant-card-position"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(TextView.class); }
            @Override public String getDescription() { return "wait for the restaurant card transition to finish"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 1500;
                while (!expectedPosition.contentEquals(((TextView) view).getText()) && SystemClock.uptimeMillis() < deadline)
                    controller.loopMainThreadForAtLeast(20);
                assertEquals(expectedPosition, ((TextView) view).getText().toString());
            }
        }).check(matches(withText(expectedPosition)));
    }

    private static ViewAction revealPhysicalTarget() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "return to a physically visible restaurant control with measured scroll gestures"; }
            @Override public void perform(UiController controller, View view) {
                ScrollView scroll = firstScroll(view.getRootView());
                String geometry = "not measured";
                for (int attempt = 0; attempt < 12; attempt++) {
                    Rect viewport = contentViewport(view);
                    Rect target = screenBounds(view);
                    geometry = "target=" + target + ", viewport=" + viewport + ", scrollY=" + scroll.getScrollY();
                    if (view.isShown() && viewport.contains(target)) {
                        controller.loopMainThreadForAtLeast(300);
                        if (target.equals(screenBounds(view)) && contentViewport(view).contains(screenBounds(view))) return;
                        continue;
                    }
                    float delta = target.centerY() - viewport.centerY();
                    float distance = Math.max(48, Math.min(Math.abs(delta), viewport.height() * .35f));
                    float direction = delta >= 0 ? 1 : -1;
                    float x = viewport.exactCenterX();
                    float start = viewport.exactCenterY() + direction * distance / 2;
                    float end = viewport.exactCenterY() - direction * distance / 2;
                    new GeneralSwipeAction(Swipe.SLOW, ignored -> new float[]{x, start},
                            ignored -> new float[]{x, end}, Press.FINGER).perform(controller, scroll);
                    controller.loopMainThreadForAtLeast(100);
                }
                throw new AssertionError("Restaurant control did not become visible inside the actual content viewport / " + geometry);
            }
        };
    }

    private static Rect contentViewport(View target) {
        ScrollView scroll = firstScroll(target.getRootView()); Rect viewport = screenBounds(scroll);
        Rect window = new Rect(); target.getWindowVisibleDisplayFrame(window);
        assertTrue("Scrolling content must intersect the visible window", viewport.intersect(window));
        for (View view : views(target.getRootView())) if (view instanceof TextView && view.isShown()) {
            String label = ((TextView) view).getText().toString(); Rect bounds = screenBounds(view);
            if (BANNER.equals(label)) viewport.top = Math.max(viewport.top, bounds.bottom);
            else if ("Google Maps".equals(label) && view.getParent() == scroll.getParent())
                viewport.bottom = Math.min(viewport.bottom, bounds.top);
        }
        viewport.inset(DesignUi.dp(target.getContext(), 8), DesignUi.dp(target.getContext(), 8));
        return viewport;
    }

    private static Rect screenBounds(View view) {
        int[] position = new int[2]; view.getLocationOnScreen(position);
        return new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
    }

    private static JsonObject fixture() {
        JsonObject root = new JsonObject(); root.addProperty("ranking", "DISCOVERY_BALANCED"); root.addProperty("attribution", "Google Maps");
        JsonObject context = new JsonObject(); context.addProperty("status", "READY"); context.addProperty("dailyCalorieGoal", 2100);
        JsonObject today = new JsonObject(); today.addProperty("foodRecorded", false); context.add("today", today);
        context.add("guidance", array("검증용 데이터이며 실제 기록이나 추천이 아닙니다.")); root.add("personalization", context);
        JsonObject policy = new JsonObject(); policy.addProperty("version", "2.0"); policy.add("criteria", array("검증용 기준: 확인된 메뉴만 비교합니다."));
        policy.addProperty("verifiedMenuRestaurantCount", 1); policy.addProperty("comparedMenuRestaurantCount", 1); root.add("policy", policy);
        JsonArray places = new JsonArray(); JsonObject verified = place("fixture-rich-a", "검증용 식당 A · 실제 판매 정보 아님", 700);
        verified.addProperty("rating", 4.7); verified.addProperty("userRatingCount", 127); verified.addProperty("menuAvailability", "AVAILABLE");
        verified.addProperty("recommendationTier", "VERIFIED_MENU_MATCH");
        verified.add("recommendationReasons", array("검증용 이유: 출처에 있는 1회 분량과 입력한 목표를 비교한 예시입니다."));
        JsonObject photo = new JsonObject(); photo.addProperty("photoName", "places/fixture-rich-a/photos/layout_fixture_only");
        photo.addProperty("googleMapsUri", PHOTO_URI);
        JsonObject author = new JsonObject(); author.addProperty("displayName", "검증용 사진 제공자");
        author.addProperty("uri", AUTHOR_URI);
        JsonArray authors = new JsonArray(); authors.add(author); photo.add("authorAttributions", authors);
        JsonArray photos = new JsonArray(); photos.add(photo); verified.add("photos", photos);
        JsonObject menu = new JsonObject(); menu.addProperty("name", "검증용 메뉴 · 실제 메뉴 아님"); menu.addProperty("portion", "검증용 1회 분량");
        menu.addProperty("nutritionStatus", "SOURCE_REPORTED"); menu.addProperty("sourceUrl", "https://menu.example.invalid/rich-layout");
        menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
        menu.addProperty("calories", 630); menu.addProperty("carbohydrate", 75); menu.addProperty("protein", 35); menu.addProperty("fat", 21);
        JsonArray menus = new JsonArray(); menus.add(menu); verified.add("recommendedMenus", menus); places.add(verified);
        JsonObject discovery = place("fixture-rich-b", "검증용 식당 B · 메뉴 정보 없음", 80);
        discovery.add("rating", JsonNull.INSTANCE); discovery.add("userRatingCount", JsonNull.INSTANCE);
        discovery.addProperty("recommendationTier", "DISCOVERY_ONLY"); discovery.addProperty("menuAvailability", "UNAVAILABLE");
        discovery.add("photos", new JsonArray()); discovery.add("recommendedMenus", new JsonArray()); places.add(discovery);
        root.add("restaurants", places); return root;
    }

    private static JsonObject place(String id, String name, int distance) {
        JsonObject value = new JsonObject(); value.addProperty("placeId", id); value.addProperty("name", name);
        value.addProperty("address", "실제 위치가 아닌 검증용 주소"); value.addProperty("distanceMeters", distance); return value;
    }

    private static JsonArray array(String... values) { JsonArray array = new JsonArray(); for (String value : values) array.add(value); return array; }

    private static void addBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView()); FrameLayout root = (FrameLayout) scroll.getParent();
        TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true); banner.setGravity(Gravity.CENTER);
        banner.setBackgroundColor(DesignUi.PEACH); root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom()); scroll.setClipToPadding(true);
    }

    private static void assertNoPhotoFetch(NearbyRestaurantsActivity activity) {
        NearbyRestaurantsActivity.NearbyState state = new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
        assertNull(state.request); assertTrue(Double.isNaN(state.latitude)); assertTrue(Double.isNaN(state.longitude));
        for (View view : views(activity.getWindow().getDecorView())) {
            assertFalse(view instanceof MapView);
            if (view instanceof RestaurantPhotoPanel) for (String fieldName : new String[]{"request", "decodeTask", "bitmap"}) {
                try { Field field = RestaurantPhotoPanel.class.getDeclaredField(fieldName); field.setAccessible(true); assertNull(field.get(view)); }
                catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            }
        }
    }

    private static void captureIfRequested(ActivityScenario<NearbyRestaurantsActivity> host) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        host.onActivity(activity -> {
            ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
            for (View view : views(activity.getWindow().getDecorView())) if (view instanceof RestaurantPhotoPanel) {
                int[] photo = new int[2], window = new int[2]; view.getLocationOnScreen(photo); scroll.getLocationOnScreen(window);
                scroll.scrollBy(0, photo[1] - window[1] - scroll.getPaddingTop() - DesignUi.dp(activity, 8)); break;
            }
        });
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the labeled rich restaurant rendering fixture"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(750); }
        });
        onView(withText(BANNER)).check(matches(isDisplayed())); onView(withText("★ 4.7 · Google 리뷰 127개")).check(matches(isDisplayed()));
        onView(withText("사진 제공 · 검증용 사진 제공자")).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext(); File directory = context.getExternalFilesDir("verification");
        assertNotNull(directory); assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "19-rich-restaurant-layout-fixture.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }

    private static java.util.List<View> views(View root) {
        java.util.List<View> result = new java.util.ArrayList<>(); ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) pending.add(((ViewGroup) view).getChildAt(i));
        }
        return result;
    }

    private static ScrollView firstScroll(View root) { for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view; throw new AssertionError("Scrolling content required"); }
}
