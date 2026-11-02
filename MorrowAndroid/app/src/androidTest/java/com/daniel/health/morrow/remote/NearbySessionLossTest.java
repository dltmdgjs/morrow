package com.daniel.health.morrow.remote;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.NearbyRestaurantsActivity;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

/** In-memory synthetic login and loopback failure responses. Never touches the real app/session. */
@RunWith(AndroidJUnit4.class)
public final class NearbySessionLossTest {
    private MockWebServer server;
    private HealthGateway gateway, original;
    private Field singleton;
    private Context context;
    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName()); assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(HealthGateway.get(context).hasSession());
        assertTrue(context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        MemoryStore store = new MemoryStore(); store.replace(SessionSnapshot.validate(authentication(), null));
        gateway = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        singleton = HealthGateway.class.getDeclaredField("instance"); singleton.setAccessible(true);
        original = (HealthGateway) singleton.get(null); singleton.set(null, gateway);
    }
    @After public void tearDown() throws Exception {
        if (singleton != null) singleton.set(null, original);
        if (server != null) server.shutdown();
        if (context != null) assertTrue(context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }
    @Test public void rejectedRefreshClearsTheSpinnerAndShowsLoginRecovery() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401)); server.enqueue(new MockResponse().setResponseCode(401));
        assertAuthLossCompletes(); assertEquals(2, server.getRequestCount());
    }
    @Test public void rejectedRotatedAccessTokenAlsoClearsTheSpinner() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401));
        JsonObject rotated = authentication();
        rotated.addProperty("accessToken", "synthetic-test-rotated-access");
        rotated.addProperty("refreshToken", "synthetic-test-rotated-refresh");
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(rotated.toString()));
        server.enqueue(new MockResponse().setResponseCode(401));
        assertAuthLossCompletes(); assertEquals(3, server.getRequestCount());
    }
    @Test public void decliningTheSeparateDisclosurePreservesSessionAndManualPermission() {
        gateway.grantMenuComparisonConsent(); AtomicInteger continued = new AtomicInteger();
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMealGuidanceDecision());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> showDisclosure(activity, continued));
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withTagValue(is("dining-consent-details"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withText(containsString("이름·이메일·회원 ID·현재 위치·Google 식당 정보·사진·리뷰는 AI에 보내지 않아요.")))
                    .inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText("일반 검색만 이용")).inRoot(isDialog()).perform(scrollTo(), click());
            assertEquals(1, continued.get()); assertTrue(gateway.hasSession()); assertTrue(gateway.hasMenuComparisonConsent());
            assertFalse(gateway.hasMealGuidanceConsent()); assertTrue(gateway.hasMealGuidanceDecision()); assertEquals(0, server.getRequestCount());
        }
    }
    @Test public void explicitGuidanceAgreementDoesNotGrantManualMenuComparison() {
        AtomicInteger continued = new AtomicInteger();
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMenuComparisonConsent());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> showDisclosure(activity, continued));
            onView(withTagValue(is("dining-consent-guidance"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertFalse("Selecting a toggle alone never persists agreement", gateway.hasMealGuidanceConsent());
            assertFalse("Guidance selection never grants the separate manual purpose", gateway.hasMenuComparisonConsent());
            assertEquals(0, server.getRequestCount());
            onView(withTagValue(is("dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertEquals(1, continued.get()); assertTrue(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMenuComparisonConsent());
            assertEquals(0, server.getRequestCount());
        }
    }
    private static void showDisclosure(NearbyRestaurantsActivity activity, AtomicInteger continued) {
        try {
            Method disclosure = NearbyRestaurantsActivity.class.getDeclaredMethod("showDiningConsentChoices",
                    boolean.class, boolean.class, Runnable.class);
            disclosure.setAccessible(true); disclosure.invoke(activity, false, true, (Runnable) continued::incrementAndGet);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private void assertAuthLossCompletes() throws Exception {
        assertTrue(gateway.grantMealGuidanceConsent());
        CountDownLatch completed = new CountDownLatch(1);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                try {
                    Object state = state(activity);
                    field(state, "consented").set(state, true); field(state, "initialSearchPending").set(state, false);
                    Field stage = field(state, "stage");
                    @SuppressWarnings({"rawtypes", "unchecked"}) Object ready = Enum.valueOf((Class<? extends Enum>) stage.getType(), "READY");
                    stage.set(state, ready);
                    @SuppressWarnings("unchecked") MutableLiveData<Integer> changes = (MutableLiveData<Integer>) field(state, "changed").get(state);
                    Observer<Integer> observer = ignored -> {
                        try { if ("UNAUTHORIZED".equals(stage.get(state).toString())) completed.countDown(); }
                        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
                    };
                    changes.observe(activity, observer);
                    Method search = state.getClass().getDeclaredMethod("search", HealthGateway.class, double.class, double.class);
                    search.setAccessible(true); search.invoke(state, gateway, 37.5, 127.0);
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
            assertTrue("An expired session must not leave SEARCHING indefinitely", completed.await(15, TimeUnit.SECONDS));
            host.onActivity(activity -> {
                try {
                    Object state = state(activity); assertEquals("UNAUTHORIZED", field(state, "stage").get(state).toString());
                    assertNull(field(state, "request").get(state)); assertFalse(gateway.hasSession());
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
        }
    }
    private static Object state(NearbyRestaurantsActivity activity) throws ReflectiveOperationException {
        Field state = NearbyRestaurantsActivity.class.getDeclaredField("state"); state.setAccessible(true); return state.get(activity);
    }
    private static Field field(Object state, String name) throws NoSuchFieldException {
        Field field = state.getClass().getDeclaredField(name); field.setAccessible(true); return field;
    }
    private static JsonObject authentication() {
        JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("profileCompleted", true);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "synthetic-test-access"); response.addProperty("refreshToken", "synthetic-test-refresh");
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false; clear(); return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
