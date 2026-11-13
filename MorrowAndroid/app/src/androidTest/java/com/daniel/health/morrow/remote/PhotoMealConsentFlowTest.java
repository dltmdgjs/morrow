package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.PhotoMealFragment;
import com.daniel.health.morrow.data.FoodPhotoImage;
import com.daniel.health.morrow.data.FoodPhotoReview;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Disposable pixels, memory-only account decisions and localhost; never opens a real account or AI. */
@RunWith(AndroidJUnit4.class)
public final class PhotoMealConsentFlowTest {
    private Context context;
    private ActivityScenario<PhotoMealActivity> host;
    private MockWebServer server;
    private MemoryStore sessions;
    private FoodPhotoConsentStore.Memory decisions;
    private HealthGateway gateway, previous;
    private Field singleton;
    private final List<File> sources = new ArrayList<>();
    private final List<SharedPreferences> flowPreferences = new ArrayList<>();
    private final AtomicInteger analyses = new AtomicInteger(), writes = new AtomicInteger(), unexpected = new AtomicInteger();
    private final CountDownLatch analysisGate = new CountDownLatch(1), releasedReply = new CountDownLatch(1);
    private volatile boolean delayAnalysis;

    @Before public void isolateConsentAndTransportBeforeLaunchingEditor() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("POST".equals(request.getMethod())
                        && (path.equals("/api/members/17/food-vision/analyze") || path.equals("/api/members/18/food-vision/analyze"))) {
                    analyses.incrementAndGet();
                    if (delayAnalysis) {
                        try { analysisGate.await(10, TimeUnit.SECONDS); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    }
                    releasedReply.countDown();
                    return new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                            .setBody("{\"detections\":[{\"detectedName\":\"검사 음식\",\"confidence\":\"HIGH\",\"candidates\":["
                                    + "{\"id\":7,\"name\":\"검사 음식\",\"baseAmount\":100,\"baseUnit\":\"g\",\"servingWeight\":210,"
                                    + "\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}]}]}");
                }
                if ("POST".equals(request.getMethod()) || "PUT".equals(request.getMethod()) || "DELETE".equals(request.getMethod())) writes.incrementAndGet();
                unexpected.incrementAndGet();
                return new MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json").setBody("{}");
            }
        });
        server.start(); assertEquals("localhost", server.url("/").host());
        sessions = new MemoryStore(); sessions.replace(session("first-session-17", 17));
        decisions = new FoodPhotoConsentStore.Memory();
        singleton = HealthGateway.class.getDeclaredField("instance"); singleton.setAccessible(true);
        onMain(() -> {
            try { previous = (HealthGateway) singleton.get(null); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
        installGateway(decisions); launch();
    }

    @After public void restoreOnlyDisposableEditorFixture() throws Exception {
        analysisGate.countDown();
        if (host != null) host.close();
        if (singleton != null) onMain(() -> {
            try { singleton.set(null, previous); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
        if (sessions != null) sessions.clear();
        for (SharedPreferences preferences : flowPreferences) assertTrue(preferences.edit().clear().commit());
        flowPreferences.clear();
        for (File source : sources) if (source.isFile()) assertTrue(source.delete());
        if (server != null) server.shutdown();
        assertEquals("Consent journeys must never write a record", 0, writes.get());
        assertEquals("Only synthetic localhost photo analysis is permitted", 0, unexpected.get());
    }

    @Test public void firstCancelDoesNotGrantOrUploadAndExplicitAgreementIsRememberedAcrossPhotosAndEditorReopen() throws Exception {
        File original = preparePhoto(false);
        clickTag("photo-analyze"); assertConsentSheet();
        assertEquals(0, analyses.get()); assertFalse(gateway.hasFoodPhotoConsent());
        clickDialogButton(false);
        assertFalse(gateway.hasFoodPhotoConsent()); assertEquals(0, server.getRequestCount()); assertTrue(original.exists());

        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true);
        awaitReview(1); assertTrue(gateway.hasFoodPhotoConsent()); assertEquals(0, writes.get());
        assertEquals(HealthGateway.FOOD_PHOTO_CONSENT_VERSION, decisions.read(server.url("/").toString(), 17));
        host.recreate(); assertFalse(showing("consentDialog")); assertEquals(1, analyses.get());

        preparePhoto(true); clickTag("photo-analyze");
        awaitReview(2); assertFalse(showing("consentDialog")); assertFalse(showing("reanalysisDialog"));
        host.close(); launch(); preparePhoto(false); clickTag("photo-analyze");
        awaitReview(3); assertFalse(showing("consentDialog")); assertEquals(0, writes.get());
    }

    @Test public void sharedMemoryDecisionSurvivesGatewayRecreationLogoutAndSameAccountRelogin() throws Exception {
        agreeAndAnalyze();
        host.close(); sessions.clear(); sessions.replace(session("relogin-session-17", 17));
        installGateway(decisions); assertTrue(gateway.hasFoodPhotoConsent());
        launch(); preparePhoto(false); clickTag("photo-analyze");
        awaitReview(2); assertFalse(showing("consentDialog")); assertEquals(0, writes.get());
        assertEquals("The photo decision never grants either dining purpose", 0, sessions.current().menuComparisonConsentVersion);
        assertEquals(0, sessions.current().mealGuidanceConsentVersion);
    }

    @Test public void realAndroidAdapterRemembersUiGrantAcrossFreshAdapterGatewayAndLoginButNotAnotherAccount() throws Exception {
        // The disposable package guard has passed. Redirect only this composition fixture's
        // preferences; never inspect or clear a real session, dining ledger, or photo ledger.
        Context isolated = new ContextWrapper(context) {
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                SharedPreferences preferences = context.getSharedPreferences("food_photo_flow_test_" + name, mode);
                if (!flowPreferences.contains(preferences)) flowPreferences.add(preferences);
                return preferences;
            }
        };
        SharedPreferences preferences = isolated.getSharedPreferences("morrow_account_food_photo_consent_v1", Context.MODE_PRIVATE);
        assertTrue(preferences.edit().clear().commit());
        host.close();
        installGateway(new AndroidFoodPhotoConsentStore(isolated)); launch();
        agreeAndAnalyze(); assertTrue(gateway.hasFoodPhotoConsent());

        host.close(); sessions.clear(); sessions.replace(session("persistent-adapter-relogin-17", 17));
        AndroidFoodPhotoConsentStore restored = new AndroidFoodPhotoConsentStore(isolated);
        assertEquals(HealthGateway.FOOD_PHOTO_CONSENT_VERSION, restored.read(server.url("/").toString(), 17));
        installGateway(restored); launch(); preparePhoto(false); clickTag("photo-analyze");
        awaitReview(2); assertFalse(showing("consentDialog")); assertTrue(gateway.hasFoodPhotoConsent());

        host.close(); sessions.replace(session("persistent-adapter-account-18", 18));
        installGateway(new AndroidFoodPhotoConsentStore(isolated));
        assertFalse(gateway.hasFoodPhotoConsent()); launch(); preparePhoto(false);
        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(false);
        assertEquals("The other account must not transmit using the persisted first account's grant", 2, analyses.get());
        assertEquals(0, writes.get()); assertFalse(gateway.hasFoodPhotoConsent());
        assertEquals(0, new AndroidFoodPhotoConsentStore(isolated).read(server.url("/").toString(), 18));
    }

    @Test public void anotherAccountMustAgreeAndReturningAccountKeepsItsOwnDecision() throws Exception {
        agreeAndAnalyze(); host.close();
        sessions.replace(session("account-18", 18)); installGateway(decisions);
        assertFalse(gateway.hasFoodPhotoConsent()); launch(); preparePhoto(false);
        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(false);
        assertEquals(1, analyses.get()); assertFalse(gateway.hasFoodPhotoConsent());
        assertEquals(0, decisions.read(server.url("/").toString(), 18));
        host.close(); sessions.replace(session("return-account-17", 17)); installGateway(decisions);
        assertTrue(gateway.hasFoodPhotoConsent()); launch(); preparePhoto(false); clickTag("photo-analyze");
        awaitReview(2); assertFalse(showing("consentDialog"));
    }

    @Test public void lateFirstAgreementCannotGrantTheReplacementAccountOrUploadTheOldImage() throws Exception {
        preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet();
        AtomicReference<View> stalePositive = new AtomicReference<>();
        host.onActivity(activity -> stalePositive.set(dialog(activity, "consentDialog").findViewById(android.R.id.button1)));
        sessions.replace(session("replacement-account-18", 18));
        onMain(() -> stalePositive.get().performClick());
        assertFalse(gateway.hasFoodPhotoConsent()); assertEquals(0, server.getRequestCount());
        assertEquals(0, decisions.read(server.url("/").toString(), 17));
        assertEquals(0, decisions.read(server.url("/").toString(), 18));
    }

    @Test public void rotationDismissesAnUnansweredConsentWithoutGrantingOrAutomaticallySending() throws Exception {
        preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet();
        host.recreate(); assertEquals(0, analyses.get()); assertFalse(gateway.hasFoodPhotoConsent());
        assertFalse(showing("consentDialog"));
        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true);
        awaitReview(1); assertTrue(gateway.hasFoodPhotoConsent());
    }

    @Test public void rememberedConsentDoesNotSkipReanalysisResetConfirmationOrLoseEditsWhenCanceled() throws Exception {
        agreeAndAnalyze(); setAmount("60");
        clickTag("photo-analyze");
        assertFalse(showing("consentDialog")); assertTrue(showing("reanalysisDialog"));
        assertTrue(sheetContains("reanalysisDialog", "다시 분석할까요?"));
        assertTrue(sheetContains("reanalysisDialog", "선택한 음식과 먹은 양이 초기화됩니다."));
        assertFalse(sheetContains("reanalysisDialog", "OpenAI"));
        clickDialogButton(false);
        assertEquals("60", amount()); assertEquals(1, analyses.get()); assertTrue(gateway.hasFoodPhotoConsent());
        clickTag("photo-analyze"); assertTrue(showing("reanalysisDialog")); clickDialogButton(true);
        await(() -> analyses.get() == 2 && "210".equals(amount()), "Explicit reset should replace the review with a fresh default");
        assertFalse(showing("consentDialog")); assertTrue(gateway.hasFoodPhotoConsent()); assertEquals(0, writes.get());
    }

    @Test public void footerCanGrantWithoutUploadingAndWithdrawThenRequireAgreementForANewPhoto() throws Exception {
        assertTrue(present("photo-consent-settings")); clickTag("photo-consent-settings");
        assertTrue(showing("consentDialog")); assertTrue(sheetContains("consentDialog", "동의하기"));
        clickDialogButton(true);
        assertTrue(gateway.hasFoodPhotoConsent()); assertEquals(0, server.getRequestCount());
        preparePhoto(false); clickTag("photo-analyze"); awaitReview(1);
        clickTag("photo-consent-settings");
        assertTrue(sheetContains("consentDialog", "음식 사진 분석 전송"));
        assertTrue(sheetContains("consentDialog", "동의 해제")); clickDialogButton(true);
        assertFalse(gateway.hasFoodPhotoConsent()); assertEquals(1, analyses.get());
        preparePhoto(true); clickTag("photo-analyze"); assertConsentSheet();
        assertEquals(1, analyses.get()); clickDialogButton(false); assertFalse(gateway.hasFoodPhotoConsent());
    }

    @Test public void withdrawingInFlightFromTheFooterCancelsAnalysisReleasesBusyAndDiscardsTheLateReply() throws Exception {
        delayAnalysis = true; preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true);
        await(() -> analyses.get() == 1, "One synthetic image should be waiting for the delayed response");
        assertFalse(enabled("photo-analyze")); assertTrue(enabled("photo-consent-settings"));
        clickTag("photo-consent-settings"); assertTrue(showing("consentDialog")); clickDialogButton(true);
        await(() -> enabled("photo-analyze") && !analyzing(), "Withdrawal must release the photo editor instead of leaving it busy");
        assertFalse(gateway.hasFoodPhotoConsent()); assertFalse(present("photo-review-item-0"));
        analysisGate.countDown(); assertTrue(releasedReply.await(3, TimeUnit.SECONDS));
        SystemClock.sleep(300); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertFalse("A withdrawn response must not populate the retained draft", present("photo-review-item-0"));
        assertFalse(present("photo-save")); assertEquals(0, writes.get());
        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(false);
        assertEquals(1, analyses.get()); assertFalse(gateway.hasFoodPhotoConsent());
    }

    @Test public void withdrawalWhileStoppedIsObservedOnReturnAndNeverRestartsAnUpload() throws Exception {
        delayAnalysis = true; preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true);
        await(() -> analyses.get() == 1, "Analysis should be in flight before leaving the editor");
        host.moveToState(Lifecycle.State.CREATED);
        onMain(() -> assertTrue(gateway.revokeFoodPhotoConsent()));
        analysisGate.countDown(); assertTrue(releasedReply.await(3, TimeUnit.SECONDS));
        host.moveToState(Lifecycle.State.RESUMED);
        await(() -> enabled("photo-analyze") && !analyzing(), "A stopped editor must reconcile withdrawal when it returns");
        assertFalse(present("photo-review-item-0")); assertFalse(showing("consentDialog"));
        assertEquals(1, analyses.get()); assertEquals(0, writes.get());
        clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(false);
    }

    @Test public void failedConsentPersistenceNeverUploadsOrReportsAnActiveGrant() throws Exception {
        host.close(); installGateway(new FoodPhotoConsentStore() {
            @Override public int read(String baseUrl, long memberId) { return 0; }
            @Override public void write(String baseUrl, long memberId, int version) { throw new IllegalStateException("synthetic storage failure"); }
        });
        launch(); preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true);
        await(() -> present("photo-error"), "Consent persistence failure should be visible without transmitting the image");
        assertFalse(gateway.hasFoodPhotoConsent()); assertEquals(0, server.getRequestCount());
    }

    private void installGateway(FoodPhotoConsentStore photoConsents) {
        gateway = new HealthGateway(server.url("/").toString(), true, sessions,
                new Handler(Looper.getMainLooper())::post, photoConsents);
        onMain(() -> {
            try { singleton.set(null, gateway); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
    }

    private void launch() {
        host = ActivityScenario.launch(new Intent(context, PhotoMealActivity.class)
                .putExtra("date", "2026-10-01").putExtra("mealType", "LUNCH"));
    }

    private void agreeAndAnalyze() throws Exception {
        preparePhoto(false); clickTag("photo-analyze"); assertConsentSheet(); clickDialogButton(true); awaitReview(1);
    }

    private void awaitReview(int expected) {
        await(() -> analyses.get() == expected && present("photo-review-item-0") && !analyzing(), "An explicitly permitted analysis should produce an editable default");
    }

    private File preparePhoto(boolean replacingReview) throws Exception {
        File previousPrepared = preparedFile();
        File source = File.createTempFile("consent-synthetic-source-", ".png", context.getCacheDir()); sources.add(source);
        Bitmap pixels = Bitmap.createBitmap(48, 32, Bitmap.Config.ARGB_8888); pixels.eraseColor(Color.rgb(70, 145, 120));
        try (FileOutputStream output = new FileOutputStream(source)) { assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { pixels.recycle(); }
        host.onActivity(activity -> {
            try {
                Method accept = PhotoMealFragment.class.getDeclaredMethod("acceptPhoto", Uri.class, File.class); accept.setAccessible(true);
                accept.invoke(fragment(activity), Uri.fromFile(source), null);
            } catch (Exception failure) { throw new AssertionError(failure); }
        });
        if (replacingReview) clickDialogButton(true);
        await(() -> enabled("photo-analyze") && preparedFile() != null && !preparedFile().equals(previousPrepared), "Synthetic image should be prepared without HTTP");
        return source;
    }

    private void assertConsentSheet() {
        assertTrue(showing("consentDialog")); assertFalse(showing("reanalysisDialog"));
        assertTrue(sheetContains("consentDialog", "음식 사진 분석"));
        assertTrue(sheetContains("consentDialog", "OpenAI"));
        assertTrue(sheetContains("consentDialog", "동의하고 분석"));
    }

    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private static void clickDialogButton(boolean positive) {
        onView(withId(positive ? android.R.id.button1 : android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
    }

    private boolean present(String tag) {
        if (host == null || host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean result = new AtomicBoolean();
        host.onActivity(activity -> result.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return result.get();
    }

    private boolean enabled(String tag) {
        if (host == null || host.getState() == Lifecycle.State.DESTROYED) return false;
        AtomicBoolean result = new AtomicBoolean();
        host.onActivity(activity -> { View view = activity.getWindow().getDecorView().findViewWithTag(tag); result.set(view != null && view.isEnabled()); });
        return result.get();
    }

    private boolean showing(String field) {
        AtomicBoolean result = new AtomicBoolean();
        host.onActivity(activity -> { BottomSheetDialog sheet = dialog(activity, field); result.set(sheet != null && sheet.isShowing()); });
        return result.get();
    }

    private boolean sheetContains(String field, String text) {
        AtomicBoolean result = new AtomicBoolean();
        host.onActivity(activity -> { BottomSheetDialog sheet = dialog(activity, field);
            result.set(sheet != null && sheet.isShowing() && containsText(sheet.getWindow().getDecorView(), text)); });
        return result.get();
    }

    private static boolean containsText(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return true;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
            if (containsText(((ViewGroup) view).getChildAt(i), text)) return true;
        return false;
    }

    private void setAmount(String value) {
        clickTag("photo-review-choose-0");
        host.onActivity(activity -> ((EditText) activity.getWindow().getDecorView().findViewWithTag("photo-review-amount-0")).setText(value));
    }

    private String amount() {
        AtomicReference<String> result = new AtomicReference<>();
        host.onActivity(activity -> { FoodPhotoReview review = (FoodPhotoReview) field(draft(activity), "review");
            result.set(review == null || review.items.isEmpty() ? "" : review.items.get(0).amount); });
        return result.get();
    }

    private boolean analyzing() {
        AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> result.set((Boolean) field(draft(activity), "analyzing"))); return result.get();
    }

    private File preparedFile() {
        AtomicReference<File> result = new AtomicReference<>();
        host.onActivity(activity -> { FoodPhotoImage.Prepared prepared = (FoodPhotoImage.Prepared) field(draft(activity), "prepared");
            result.set(prepared == null ? null : prepared.file); }); return result.get();
    }

    private static PhotoMealFragment fragment(PhotoMealActivity activity) {
        return (PhotoMealFragment) activity.getSupportFragmentManager().findFragmentByTag(PhotoMealFragment.TAG);
    }
    private static Object draft(PhotoMealActivity activity) { return field(fragment(activity), "state"); }
    private static BottomSheetDialog dialog(PhotoMealActivity activity, String name) { return (BottomSheetDialog) field(fragment(activity), name); }
    private static Object field(Object target, String name) {
        try { Field value = target.getClass().getDeclaredField(name); value.setAccessible(true); return value.get(target); }
        catch (Exception failure) { throw new AssertionError(failure); }
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.uptimeMillis() + 10_000;
        do { if (condition.getAsBoolean()) return; SystemClock.sleep(75); } while (SystemClock.uptimeMillis() < deadline);
        fail(message);
    }
    private static SessionSnapshot session(String key, long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true); member.addProperty("dailyCalorieGoal", 2000);
        return new SessionSnapshot(key, id, "synthetic-access", "synthetic-refresh", System.currentTimeMillis() + 3_600_000,
                System.currentTimeMillis() + 7_200_000, member);
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        @Override public synchronized SessionSnapshot current() { return current; }
        @Override public synchronized void replace(SessionSnapshot next) { current = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (current == null || !current.sameTokens(expected)) return false; current = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (current == null || !current.sameTokens(expected)) return false; current = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot old = current; current = null; return old; }
        @Override public boolean lastClearWasPersistent() { return true; }
    }
}
