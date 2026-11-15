package com.daniel.health.morrow;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.GoogleCredentialClient;
import com.daniel.health.morrow.remote.GoogleLoginMemoryGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Actual Java Views; a fake provider and disposable loopback session, never real Google UI. */
@RunWith(AndroidJUnit4.class)
public final class GoogleLoginUiTest {
    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.synthetic-signature";
    private MockWebServer server;
    private ActivityScenario<AuthActivity> scenario;
    private Field instanceField;
    private HealthGateway previous;
    private boolean installed;
    private final FakeProvider credentials = new FakeProvider();

    @Before public void installOnlyTheDisposableFixture() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED); assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        HealthGateway fixture = new GoogleLoginMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString()).gateway;
        instanceField = HealthGateway.class.getDeclaredField("instance"); instanceField.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { previous = (HealthGateway) instanceField.get(null); instanceField.set(null, fixture); installed = true; }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
        scenario = ActivityScenario.launch(new Intent(target, AuthActivity.class));
        scenario.onActivity(activity -> set(activity, "credentialProvider", credentials));
    }

    @After public void closeTheFixtureAndRestoreTheGateway() throws Exception {
        try { if (scenario != null) scenario.close(); }
        finally {
            if (installed) InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                try { instanceField.set(null, previous); } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            });
            if (server != null) server.shutdown();
        }
    }

    @Test public void googleButtonIsVisibleOnLoginAndSignupWithoutRequiringAName() {
        scenario.onActivity(activity -> {
            assertFalse(hasCopy(activity.getWindow().getDecorView(), "ACCOUNT"));
            assertFalse(hasCopy(activity.getWindow().getDecorView(), "로그인하면 계정에 저장한 기록을 불러옵니다."));
            assertTrue(button(activity, "Google로 계속하기").isShown());
            button(activity, "처음이에요 · 계정 만들기").performClick();
            assertTrue(button(activity, "Google로 계속하기").isShown());
            assertEquals("", field(activity, "name").value());
            assertFalse(field(activity, "password").input.isSaveEnabled());
        });
    }

    @Test public void allAccountInputsDisableWhileGoogleIsBusyAndDoubleClicksDoNotReplay() {
        server.enqueue(challenge().setBodyDelay(150, TimeUnit.MILLISECONDS));
        scenario.onActivity(activity -> {
            button(activity, "Google로 계속하기").performClick();
            assertFalse(button(activity, "Google로 계속하기").isEnabled());
            assertFalse(button(activity, "로그인").isEnabled());
            assertFalse(field(activity, "email").input.isEnabled());
            assertFalse(field(activity, "password").input.isEnabled());
            button(activity, "Google로 계속하기").performClick();
        });
        await(activity -> state(activity).googleStep == AuthActivity.AuthState.GoogleStep.CREDENTIAL);
        assertEquals(1, server.getRequestCount()); assertEquals(1, credentials.requests);
    }

    @Test public void connectingAnExistingAccountShowsOnlyPasswordAndExplicitConsent() {
        server.enqueue(challenge()); server.enqueue(error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED"));
        server.enqueue(error(422, "GOOGLE_LINK_PASSWORD_INVALID"));
        scenario.onActivity(activity -> {
            button(activity, "처음이에요 · 계정 만들기").performClick(); button(activity, "Google로 계속하기").performClick();
        });
        await(activity -> state(activity).googleStep == AuthActivity.AuthState.GoogleStep.CREDENTIAL);
        scenario.onActivity(activity -> credentials.callback.onToken(TOKEN));
        await(activity -> state(activity).googleLinkRequired && !state(activity).busy);
        scenario.onActivity(activity -> {
            assertEquals(View.GONE, field(activity, "name").layout.getVisibility());
            assertEquals(View.GONE, field(activity, "email").layout.getVisibility());
            assertTrue(button(activity, "비밀번호 확인 후 연결").isShown());
            assertEquals(2, server.getRequestCount());
            field(activity, "password").input.setText("synthetic-wrong-password");
            button(activity, "비밀번호 확인 후 연결").performClick();
        });
        await(activity -> state(activity).fieldErrors.containsKey("password"));
        scenario.onActivity(activity -> {
            assertNotNull(field(activity, "password").layout.getError());
            assertNull(field(activity, "email").layout.getError());
            assertEquals("", field(activity, "password").input.getText().toString());
            button(activity, "연결 취소").performClick();
            assertFalse(state(activity).googleActive()); assertNull(state(activity).googleIdToken);
        });
    }

    @Test public void rotatingDuringSelectionDiscardsCredentialsAndRejectsTheOldCallback() {
        server.enqueue(challenge());
        scenario.onActivity(activity -> {
            field(activity, "email").input.setText("synthetic@example.invalid"); button(activity, "Google로 계속하기").performClick();
        });
        await(activity -> state(activity).googleStep == AuthActivity.AuthState.GoogleStep.CREDENTIAL);
        GoogleCredentialClient.Callback oldCallback = credentials.callback;
        scenario.recreate();
        scenario.onActivity(activity -> {
            oldCallback.onToken(TOKEN);
            assertFalse(state(activity).googleActive()); assertNull(state(activity).googleChallengeId); assertNull(state(activity).googleIdToken);
            assertEquals("synthetic@example.invalid", field(activity, "email").value()); assertEquals(0, state(activity).route);
        });
        assertTrue(credentials.cancelled); assertEquals(1, server.getRequestCount());
    }

    @Test public void normalEmailRotationIsRetainedButPasswordsAreNeverSavedInABundle() {
        scenario.onActivity(activity -> {
            field(activity, "email").input.setText("synthetic@example.invalid");
            field(activity, "password").input.setText("synthetic-email-password");
            Bundle saved = new Bundle(); activity.onSaveInstanceState(saved);
            assertFalse(saved.containsKey("password")); assertFalse(saved.containsKey("googleIdToken")); assertFalse(saved.containsKey("googleChallengeId"));
        });
        scenario.recreate();
        scenario.onActivity(activity -> {
            assertEquals("synthetic@example.invalid", field(activity, "email").value());
            assertEquals("synthetic-email-password", field(activity, "password").input.getText().toString());
        });
        assertEquals(0, server.getRequestCount()); assertEquals(0, credentials.requests);
    }

    private static AuthActivity.AuthState state(AuthActivity activity) { return new ViewModelProvider(activity).get(AuthActivity.AuthState.class); }
    private static DesignUi.Field field(AuthActivity activity, String name) { return (DesignUi.Field) get(activity, name); }
    private static Object get(Object owner, String name) {
        try { Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void set(Object owner, String name, Object value) {
        try { Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); field.set(owner, value); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static TextView button(AuthActivity activity, String label) {
        TextView result = find(activity.getWindow().getDecorView(), label); assertNotNull("Missing account action: " + label, result); return result;
    }
    private static TextView find(View root, String label) {
        if (root instanceof TextView && root.isClickable() && label.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            TextView found = find(((ViewGroup) root).getChildAt(index), label); if (found != null) return found;
        }
        return null;
    }
    private static boolean hasCopy(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return true;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++)
            if (hasCopy(((ViewGroup) root).getChildAt(index), label)) return true;
        return false;
    }
    private void await(Predicate<AuthActivity> ready) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] satisfied = {false}; scenario.onActivity(activity -> satisfied[0] = ready.test(activity));
            if (satisfied[0]) return; SystemClock.sleep(10);
        }
        fail("Synthetic Google UI did not reach the expected state");
    }
    private static MockResponse challenge() {
        JsonObject body = new JsonObject(); body.addProperty("challengeId", "3f8c9f1b-6c21-4ac8-8ed6-f085b94fb83b");
        body.addProperty("nonce", "synthetic-loopback-nonce-000000000001"); body.addProperty("expiresAt", Instant.now().plusSeconds(240).toString());
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString());
    }
    private static MockResponse error(int status, String code) {
        return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json")
                .setBody("{\"code\":\"" + code + "\",\"message\":\"합성 테스트 응답\"}");
    }
    private static final class FakeProvider implements GoogleCredentialClient.Provider {
        volatile GoogleCredentialClient.Callback callback;
        int requests; boolean cancelled;
        @Override public boolean isConfigured() { return true; }
        @Override public GoogleCredentialClient.Pending signIn(Activity ignored, String nonce, GoogleCredentialClient.Callback callback) {
            this.callback = callback; requests++; return () -> cancelled = true;
        }
    }
}
